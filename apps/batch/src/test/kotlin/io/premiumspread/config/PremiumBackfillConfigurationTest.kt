package io.premiumspread.config

import io.mockk.mockk
import io.premiumspread.application.common.DefaultJobConfigProvider
import io.premiumspread.application.common.JobConfigProvider
import io.premiumspread.application.common.JobExecutor
import io.premiumspread.application.job.aggregation.AggregationWindowPolicy
import io.premiumspread.application.job.premium.PremiumBackfillGate
import io.premiumspread.application.job.premium.PremiumBackfillJob
import io.premiumspread.application.job.premium.PremiumBackfillSettings
import io.premiumspread.domain.aggregation.PremiumAggregatePort
import io.premiumspread.domain.aggregation.PremiumAggregationReadPort
import io.premiumspread.domain.batch.BatchMarketProvider
import io.premiumspread.domain.premium.backfill.PremiumBackfillWritePort
import io.premiumspread.domain.premium.backfill.PremiumSourceHistoryPort
import io.premiumspread.interfaces.scheduling.BatchSchedulingProperties
import io.premiumspread.interfaces.scheduling.PremiumBackfillScheduler
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.Scheduled
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

/** `premium-backfill.*` 바인딩·검증과 백필 Job·Scheduler·게이트 기동 조건 (#195 design D1-A·D3-A, plan T5). */
class PremiumBackfillConfigurationTest {

    private fun runner(vararg props: String): ApplicationContextRunner = ApplicationContextRunner()
        .withUserConfiguration(Stubs::class.java, PremiumBackfillConfiguration::class.java, PremiumBackfillScheduler::class.java)
        .withPropertyValues(*props)

    private fun causes(t: Throwable?): List<String> = generateSequence(t) { it.cause }.mapNotNull { it.message }.toList()

    @Test
    fun `defaults bind to design values and start job scheduler and a closed gate`() {
        runner().run { ctx ->
            assertThat(ctx).hasNotFailed()
            assertThat(ctx.getBean(PremiumBackfillProperties::class.java).toSettings()).isEqualTo(PremiumBackfillSettings())
            assertThat(ctx.getBean(PremiumBackfillProperties::class.java).gateMaxWait).isEqualTo(Duration.ofMinutes(30))
            assertThat(ctx).hasSingleBean(PremiumBackfillJob::class.java)
            assertThat(ctx).hasSingleBean(PremiumBackfillScheduler::class.java)
            assertThat(ctx.getBean(PremiumBackfillGate::class.java).isOpen()).isFalse()
        }
    }

    @Test
    fun `all keys bind`() {
        runner(
            "premium-backfill.lookback=3d",
            "premium-backfill.scan-interval=5m",
            "premium-backfill.rollup-settle=1m",
            "premium-backfill.flat-fill-max-minutes=2",
            "premium-backfill.max-batches-per-scan=1",
            "premium-backfill.gate-max-wait=10m",
        ).run { ctx ->
            assertThat(ctx).hasNotFailed()
            val properties = ctx.getBean(PremiumBackfillProperties::class.java)
            assertThat(properties.toSettings()).isEqualTo(
                PremiumBackfillSettings(
                    lookback = Duration.ofDays(3),
                    scanInterval = Duration.ofMinutes(5),
                    rollupSettle = Duration.ofMinutes(1),
                    flatFillMaxMinutes = 2,
                    maxBatchesPerScan = 1,
                ),
            )
            assertThat(properties.gateMaxWait).isEqualTo(Duration.ofMinutes(10))
        }
    }

    @Test
    fun `invalid values fail startup`() {
        mapOf(
            "premium-backfill.lookback=12h" to "premium-backfill.lookback must be at least 1d",
            "premium-backfill.scan-interval=0s" to "premium-backfill.scan-interval must be positive",
            "premium-backfill.rollup-settle=-1s" to "premium-backfill.rollup-settle must not be negative",
            "premium-backfill.flat-fill-max-minutes=-1" to "premium-backfill.flat-fill-max-minutes must not be negative",
            "premium-backfill.max-batches-per-scan=0" to "premium-backfill.max-batches-per-scan must be at least 1",
            "premium-backfill.gate-max-wait=-1s" to "premium-backfill.gate-max-wait must not be negative",
        ).forEach { (prop, message) ->
            runner(prop).run { ctx ->
                assertThat(ctx).describedAs(prop).hasFailed()
                assertThat(causes(ctx.startupFailure)).describedAs(prop).anyMatch { message in it }
            }
        }
    }

    @Test
    fun `enabled false means no job and no scheduler and an open gate`() {
        runner("premium-backfill.enabled=false").run { ctx ->
            assertThat(ctx).hasNotFailed()
            assertThat(ctx).doesNotHaveBean(PremiumBackfillJob::class.java)
            assertThat(ctx).doesNotHaveBean(PremiumBackfillScheduler::class.java)
            assertThat(ctx.getBean(PremiumBackfillGate::class.java).isOpen()).isTrue()
        }
    }

    @Test
    fun `scheduling disabled means no gate job or scheduler`() {
        runner("batch.scheduling.enabled=false").run { ctx ->
            assertThat(ctx).hasNotFailed()
            assertThat(ctx).doesNotHaveBean(PremiumBackfillGate::class.java)
            assertThat(ctx).doesNotHaveBean(PremiumBackfillJob::class.java)
            assertThat(ctx).doesNotHaveBean(PremiumBackfillScheduler::class.java)
        }
    }

    @Test
    fun `scheduler runs at second 40 every minute and the cron is validated`() {
        val scheduled = PremiumBackfillScheduler::class.java.getDeclaredMethod("backfill").getAnnotation(Scheduled::class.java)
        assertThat(scheduled.cron).isEqualTo("\${batch.scheduling.premium-backfill.cron:40 * * * * *}")
        assertThat(BatchSchedulingProperties().premiumBackfill.cron).isEqualTo("40 * * * * *")
        runner("batch.scheduling.premium-backfill.cron=not-a-cron").run { ctx ->
            assertThat(ctx).hasFailed()
            assertThat(causes(ctx.startupFailure)).anyMatch { "premiumBackfill.cron must be a valid cron expression." in it }
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(BatchSchedulingProperties::class, AggregationProperties::class)
    class Stubs {
        @Bean fun clock(): Clock = Clock.fixed(Instant.parse("2026-12-01T03:00:00Z"), ZoneOffset.UTC)

        @Bean fun jobExecutor(): JobExecutor = mockk(relaxed = true)

        @Bean fun jobConfigProvider(): JobConfigProvider = DefaultJobConfigProvider

        @Bean fun aggregationReadPort(): PremiumAggregationReadPort = mockk(relaxed = true)

        @Bean fun aggregatePort(): PremiumAggregatePort = mockk(relaxed = true)

        @Bean fun sources(): PremiumSourceHistoryPort = mockk(relaxed = true)

        @Bean fun writes(): PremiumBackfillWritePort = mockk(relaxed = true)

        @Bean fun market(): BatchMarketProvider = mockk(relaxed = true)

        @Bean fun windows(properties: AggregationProperties): AggregationWindowPolicy = AggregationWindowPolicy(properties)
    }
}
