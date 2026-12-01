package io.premiumspread.config

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.premiumspread.application.common.DefaultJobConfigProvider
import io.premiumspread.application.common.JobConfig
import io.premiumspread.application.common.JobConfigProvider
import io.premiumspread.application.common.JobExecutor
import io.premiumspread.application.common.JobResult
import io.premiumspread.application.job.ownermarket.PremiumBoxBaselineJob
import io.premiumspread.domain.accountpnl.OwnerAlertOutbox
import io.premiumspread.domain.aggregation.AggregationUnit
import io.premiumspread.domain.aggregation.AggregationWindow
import io.premiumspread.domain.aggregation.PremiumAggregationReadPort
import io.premiumspread.domain.batch.BatchMarket
import io.premiumspread.domain.batch.BatchMarketProvider
import io.premiumspread.domain.job.JobId
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.owneralert.OwnerAlertChannels
import io.premiumspread.domain.owneralert.OwnerAlertRouting
import io.premiumspread.domain.ownermarket.BoxSignalSettings
import io.premiumspread.domain.ownermarket.PremiumBoxSettings
import io.premiumspread.domain.ownermarket.PremiumBoxStore
import io.premiumspread.domain.ticker.Currency
import io.premiumspread.domain.ticker.Quote
import io.premiumspread.domain.ticker.Symbol
import io.premiumspread.interfaces.scheduling.BatchSchedulingProperties
import io.premiumspread.interfaces.scheduling.PremiumBoxBaselineScheduler
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.context.properties.bind.Bindable
import org.springframework.boot.context.properties.bind.Binder
import org.springframework.boot.context.properties.bind.PropertySourcesPlaceholdersResolver
import org.springframework.boot.context.properties.source.ConfigurationPropertySources
import org.springframework.boot.env.YamlPropertySourceLoader
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.io.ClassPathResource
import org.springframework.core.env.MutablePropertySources
import org.springframework.scheduling.annotation.Scheduled
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneOffset

/** `owner-alert.market.box.*` 바인딩·검증과 박스 Job·Scheduler 기동 조건 (#159 dod AC8, design B8·B11·B12). */
class OwnerMarketBoxPropertiesTest {

    private fun baseRunner(): ApplicationContextRunner = ApplicationContextRunner()
        .withUserConfiguration(Stubs::class.java, OwnerMarketBoxConfiguration::class.java, PremiumBoxBaselineScheduler::class.java)

    private fun runner(vararg extra: String): ApplicationContextRunner = baseRunner().withPropertyValues(
        "owner-alert.discord.enabled=true",
        "owner-alert.discord.webhook.ops=https://discord.example.test/api/webhooks/1/x",
        "owner-alert.email.enabled=false",
        *extra,
    )

    private fun causes(t: Throwable?): List<String> = generateSequence(t) { it.cause }.mapNotNull { it.message }.toList()

    @Test
    fun `defaults bind to design values and start job and scheduler`() {
        runner().run { ctx ->
            assertThat(ctx).hasNotFailed()
            assertThat(ctx.getBean(OwnerMarketBoxProperties::class.java).toSettings()).isEqualTo(PremiumBoxSettings())
            assertThat(ctx).hasSingleBean(PremiumBoxBaselineJob::class.java)
            assertThat(ctx).hasSingleBean(PremiumBoxBaselineScheduler::class.java)
        }
    }

    @Test
    fun `all keys bind`() {
        runner(
            "owner-alert.market.box.window-days=20",
            "owner-alert.market.box.entry-percentile=0.25",
            "owner-alert.market.box.mid-percentile=0.5",
            "owner-alert.market.box.exit-percentile=0.75",
            "owner-alert.market.box.min-evidence=0.9",
            "owner-alert.market.box.compute-at=00:10",
            "owner-alert.market.box.compute-deadline=02:00",
        ).run { ctx ->
            assertThat(ctx).hasNotFailed()
            assertThat(ctx.getBean(OwnerMarketBoxProperties::class.java).toSettings()).isEqualTo(
                PremiumBoxSettings(
                    windowDays = 20,
                    entryPercentile = BigDecimal("0.25"),
                    midPercentile = BigDecimal("0.5"),
                    exitPercentile = BigDecimal("0.75"),
                    minEvidence = BigDecimal("0.9"),
                    computeAt = LocalTime.of(0, 10),
                    computeDeadline = LocalTime.of(2, 0),
                ),
            )
        }
    }

    @Test
    fun `invalid values fail startup`() {
        mapOf(
            "owner-alert.market.box.entry-percentile=0.5" to "0 < entry < mid < exit < 1",
            "owner-alert.market.box.entry-percentile=0.6" to "0 < entry < mid < exit < 1",
            "owner-alert.market.box.min-evidence=0" to "minEvidence must be in (0, 1]",
            "owner-alert.market.box.min-evidence=1.1" to "minEvidence must be in (0, 1]",
            "owner-alert.market.box.compute-deadline=00:05" to "computeAt must be before computeDeadline",
            "owner-alert.market.box.compute-deadline=00:04" to "computeAt must be before computeDeadline",
            "owner-alert.market.box.window-days=0" to "windowDays must be at least 1",
        ).forEach { (prop, message) ->
            runner(prop).run { ctx ->
                assertThat(ctx).describedAs(prop).hasFailed()
                assertThat(causes(ctx.startupFailure)).describedAs(prop).anyMatch { message in it }
            }
        }
    }

    @Test
    fun `box enabled false or market disabled or no channel means no job and no scheduler`() {
        listOf(
            runner("owner-alert.market.box.enabled=false"),
            runner("owner-alert.market.enabled=false"),
            runner("batch.scheduling.enabled=false"),
            baseRunner(),
        ).forEach { r ->
            r.run { ctx ->
                assertThat(ctx).hasNotFailed()
                assertThat(ctx).doesNotHaveBean(PremiumBoxBaselineJob::class.java)
                assertThat(ctx).doesNotHaveBean(PremiumBoxBaselineScheduler::class.java)
            }
        }
    }

    @Test
    fun `signal settings default to 3 leverage and design values`() {
        runner().run { ctx ->
            assertThat(ctx).hasNotFailed()
            assertThat(ctx.getBean(OwnerMarketBoxProperties::class.java).toSignalSettings()).isEqualTo(BoxSignalSettings())
            assertThat(ctx.getBean(OwnerMarketBoxProperties::class.java).toSignalSettings().leverage).isEqualByComparingTo("3")
        }
    }

    @Test
    fun `signal settings keys bind`() {
        runner(
            "owner-alert.market.box.leverage=5",
            "owner-alert.market.box.approach-margin=0.2",
            "owner-alert.market.box.position-max-age=7m",
            "owner-alert.market.box.transfer-fee-usdt=1.5",
        ).run { ctx ->
            assertThat(ctx).hasNotFailed()
            assertThat(ctx.getBean(OwnerMarketBoxProperties::class.java).toSignalSettings()).isEqualTo(
                BoxSignalSettings(BigDecimal("5"), BigDecimal("0.2"), Duration.ofMinutes(7), BigDecimal("1.5")),
            )
        }
    }

    @Test
    fun `invalid signal settings fail startup`() {
        listOf(
            "owner-alert.market.box.leverage=0",
            "owner-alert.market.box.leverage=-1",
            "owner-alert.market.box.approach-margin=0",
            "owner-alert.market.box.approach-margin=-0.1",
            "owner-alert.market.box.position-max-age=0s",
            "owner-alert.market.box.position-max-age=-1m",
            "owner-alert.market.box.transfer-fee-usdt=-0.01",
        ).forEach { prop ->
            runner(prop).run { ctx -> assertThat(ctx).describedAs(prop).hasFailed() }
        }
        runner("owner-alert.market.box.transfer-fee-usdt=0").run { ctx -> assertThat(ctx).hasNotFailed() }
    }

    @Test
    fun `yml placeholders resolve leverage default 3 and OWNER_ALERT_BOX_LEVERAGE override`() {
        fun bind(env: Map<String, String>): OwnerMarketBoxProperties {
            val sources = MutablePropertySources()
            if (env.isNotEmpty()) sources.addFirst(org.springframework.core.env.MapPropertySource("env", env))
            YamlPropertySourceLoader().load("application", ClassPathResource("application.yml")).forEach(sources::addLast)
            val binder = Binder(ConfigurationPropertySources.from(sources), PropertySourcesPlaceholdersResolver(sources))
            return binder.bind("owner-alert.market.box", Bindable.of(OwnerMarketBoxProperties::class.java)).get()
        }
        assertThat(bind(emptyMap()).toSignalSettings()).isEqualTo(BoxSignalSettings())
        assertThat(bind(mapOf("OWNER_ALERT_BOX_LEVERAGE" to "5")).toSignalSettings().leverage).isEqualByComparingTo("5")
        assertThatThrownBy { bind(mapOf("OWNER_ALERT_BOX_LEVERAGE" to "0")) }.isInstanceOf(Exception::class.java)
        assertThatThrownBy { bind(mapOf("OWNER_ALERT_BOX_LEVERAGE" to "-2")) }.isInstanceOf(Exception::class.java)
    }

    @Test
    fun `extreme cooldown defaults to 1 day, OWNER_ALERT_BOX_EXTREME_COOLDOWN overrides, zero fails startup`() {
        fun bind(env: Map<String, String>): OwnerMarketBoxProperties {
            val sources = MutablePropertySources()
            if (env.isNotEmpty()) sources.addFirst(org.springframework.core.env.MapPropertySource("env", env))
            YamlPropertySourceLoader().load("application", ClassPathResource("application.yml")).forEach(sources::addLast)
            val binder = Binder(ConfigurationPropertySources.from(sources), PropertySourcesPlaceholdersResolver(sources))
            return binder.bind("owner-alert.market.box", Bindable.of(OwnerMarketBoxProperties::class.java)).get()
        }
        assertThat(bind(emptyMap()).toSignalSettings().extremeCooldown).isEqualTo(Duration.ofDays(1))
        assertThat(bind(mapOf("OWNER_ALERT_BOX_EXTREME_COOLDOWN" to "12h")).toSignalSettings().extremeCooldown)
            .isEqualTo(Duration.ofHours(12))
        assertThatThrownBy { bind(mapOf("OWNER_ALERT_BOX_EXTREME_COOLDOWN" to "0s")) }.isInstanceOf(Exception::class.java)

        runner("owner-alert.market.box.extreme-cooldown=0s").run { ctx -> assertThat(ctx).hasFailed() }
        runner("owner-alert.market.box.extreme-cooldown=-1h").run { ctx -> assertThat(ctx).hasFailed() }
        runner("owner-alert.market.box.extreme-cooldown=6h").run { ctx ->
            assertThat(ctx).hasNotFailed()
            assertThat(ctx.getBean(OwnerMarketBoxProperties::class.java).toSignalSettings().extremeCooldown)
                .isEqualTo(Duration.ofHours(6))
        }
    }

    @Test
    fun `invalid premium box cron fails startup`() {
        runner("batch.scheduling.premium-box.cron=not-a-cron").run { ctx ->
            assertThat(ctx).hasFailed()
            assertThat(causes(ctx.startupFailure)).anyMatch { "premiumBox.cron must be a valid cron expression." in it }
        }
    }

    @Test
    fun `scheduler runs every minute at 30 seconds in batch zone`() {
        val scheduled = PremiumBoxBaselineScheduler::class.java.getDeclaredMethod("compute").getAnnotation(Scheduled::class.java)
        assertThat(scheduled.cron).isEqualTo("\${batch.scheduling.premium-box.cron:30 * * * * *}")
        assertThat(scheduled.zone).isEqualTo("\${batch.scheduling.zone:Asia/Seoul}")
    }

    @Test
    fun `yml defaults match design`() {
        val sources = MutablePropertySources()
        YamlPropertySourceLoader().load("application", ClassPathResource("application.yml")).forEach(sources::addLast)
        val binder = Binder(ConfigurationPropertySources.from(sources), PropertySourcesPlaceholdersResolver(sources))

        val box = binder.bind("owner-alert.market.box", Bindable.of(OwnerMarketBoxProperties::class.java)).get()
        val scheduling = binder.bind("batch.scheduling", Bindable.of(BatchSchedulingProperties::class.java)).get()
        val jobs = binder.bind("batch.jobs", Bindable.of(BatchJobProperties::class.java)).get()

        assertThat(box.toSettings()).isEqualTo(PremiumBoxSettings())
        assertThat(binder.bind("owner-alert.market.box.enabled", Boolean::class.java).get()).isTrue()
        assertThat(scheduling.premiumBox.cron).isEqualTo("30 * * * * *")
        assertThat(jobs.get(JobId.PREMIUM_BOX_BASELINE)).isEqualTo(BOX_LOCK)
        assertThat(BatchJobProperties().get(JobId.PREMIUM_BOX_BASELINE)).isEqualTo(BOX_LOCK)
        assertThat(DefaultJobConfigProvider.get(JobId.PREMIUM_BOX_BASELINE)).isEqualTo(BOX_LOCK)
    }

    @Test
    fun `box job uses KST boundaries even when aggregation zone is UTC`() {
        runner("aggregation.zone=UTC").run { ctx ->
            assertThat(ctx).hasNotFailed()
            // 고정 Clock 2026-12-01T03:00Z = 12:00 KST(UTC 로도 compute-at 뒤) → 박스 날짜 2026-12-01, window_to = 2026-12-01 00:00 KST
            ctx.getBean(PremiumBoxBaselineJob::class.java).run()

            val windows = mutableListOf<AggregationWindow>()
            val aggregations = ctx.getBean(PremiumAggregationReadPort::class.java)
            verify { aggregations.read(PAIR, capture(windows), AggregationUnit.MINUTE) }
            assertThat(windows.first().to).isEqualTo(Instant.parse("2026-11-30T15:00:00Z"))
            assertThat(windows.first().from).isEqualTo(Instant.parse("2026-11-30T14:59:00Z"))
        }
    }

    private companion object {
        val BTC = Symbol("BTC")
        val PAIR: MarketPair = MarketPair.default(BTC)
        val BOX_LOCK = JobConfig(
            JobId.PREMIUM_BOX_BASELINE,
            "lock:owner-market:box-baseline",
            Duration.ofSeconds(50),
            Duration.ofSeconds(40),
        )
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(BatchSchedulingProperties::class)
    class Stubs {
        @Bean fun clock(): Clock = Clock.fixed(Instant.parse("2026-12-01T03:00:00Z"), ZoneOffset.UTC)

        /** action 을 그대로 실행한다 — zone 회귀 테스트가 실제 Configuration 이 만든 Job 을 돌린다. */
        @Bean fun jobExecutor(): JobExecutor = mockk<JobExecutor>().also { executor ->
            every { executor.execute(any(), any()) } answers { secondArg<() -> JobResult>().invoke() }
        }

        @Bean fun jobConfigProvider(): JobConfigProvider = DefaultJobConfigProvider

        @Bean fun aggregationReadPort(): PremiumAggregationReadPort = mockk(relaxed = true)

        @Bean fun market(): BatchMarketProvider = BatchMarketProvider {
            BatchMarket(PAIR, Quote.coin(BTC, Currency.KRW), Quote.coin(BTC, Currency.USD), Currency.USD, Currency.KRW)
        }

        @Bean fun boxStore(): PremiumBoxStore = mockk<PremiumBoxStore>(relaxed = true).also { store ->
            every { store.find(any(), any()) } returns null
        }

        @Bean fun outbox(): OwnerAlertOutbox = mockk(relaxed = true)

        @Bean fun routing(): OwnerAlertRouting = OwnerAlertRouting(OwnerAlertChannels(email = false, discord = true))
    }
}
