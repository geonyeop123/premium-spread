package io.premiumspread.application.job

import io.premiumspread.application.common.JobExecutor
import io.premiumspread.application.common.JobResult
import io.premiumspread.application.job.OwnerMarketAlertIntegrationTest.AlwaysLock
import io.premiumspread.application.job.OwnerMarketAlertIntegrationTest.FakeCurrent
import io.premiumspread.application.job.OwnerMarketAlertIntegrationTest.FakeFx
import io.premiumspread.application.job.OwnerMarketAlertIntegrationTest.MutableClock
import io.premiumspread.application.job.OwnerMarketAlertIntegrationTest.NoopAlert
import io.premiumspread.application.job.OwnerMarketAlertIntegrationTest.NoopRecorder
import io.premiumspread.application.job.ownermarket.BoxSignalSource
import io.premiumspread.application.job.ownermarket.OwnerMarketSignalJob
import io.premiumspread.domain.accountpnl.AccountPnlLatestStore
import io.premiumspread.domain.aggregation.PremiumAggregationReadPort
import io.premiumspread.domain.batch.BatchMarket
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.owneralert.OwnerAlertChannels
import io.premiumspread.domain.owneralert.OwnerAlertRouting
import io.premiumspread.domain.ownermarket.BoxLevel
import io.premiumspread.domain.ownermarket.BoxSignalSettings
import io.premiumspread.domain.ownermarket.MarketAlertSettings
import io.premiumspread.domain.ownermarket.OwnerMarketAlertStore
import io.premiumspread.domain.ownermarket.PremiumBox
import io.premiumspread.domain.ownermarket.PremiumBoxStore
import io.premiumspread.domain.premium.PremiumReadPort
import io.premiumspread.domain.ticker.Currency
import io.premiumspread.domain.ticker.Quote
import io.premiumspread.domain.ticker.Symbol
import io.premiumspread.support.BatchIntegrationTestBase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * #185 AC4 - 박스 시간당 보고를 실제 MySQL(premium_minute·premium_box_baseline·owner_market_alert_state·account_pnl_mail)로 돌린다.
 * 기본 라우팅(Discord 켬)에서 BOX_HOURLY 는 DISCORD·MARKET·SILENT 한 행이고 EMAIL 행은 없다.
 */
class OwnerMarketBoxHourlyIntegrationTest : BatchIntegrationTestBase() {

    @Autowired private lateinit var marketStore: OwnerMarketAlertStore

    @Autowired private lateinit var pnlLatest: AccountPnlLatestStore

    @Autowired private lateinit var aggregations: PremiumAggregationReadPort

    @Autowired private lateinit var boxes: PremiumBoxStore

    private val clock = MutableClock(AT_1400_30)
    private val executors = mutableListOf<JobExecutor>()

    @AfterEach
    fun closeExecutors() {
        executors.forEach { it.close() }
    }

    private fun run(current: PremiumReadPort = FakeCurrent(clock)) {
        val job = OwnerMarketSignalJob(
            current,
            aggregations,
            FakeFx(clock),
            pnlLatest,
            { MARKET },
            marketStore,
            OwnerAlertRouting(OwnerAlertChannels(email = true, discord = true)),
            JobExecutor(AlwaysLock, NoopRecorder, NoopAlert, clock).also { executors += it },
            clock,
            MarketAlertSettings(summaryHour = 23),
            KST,
            boxSignal = BoxSignalSource(boxes, BoxSignalSettings()),
        )
        assertThat(job.run()).isEqualTo(JobResult.Success)
    }

    @Test
    fun `AC4 14시 30초 회차에 정시 보고 한 행이 Discord MARKET SILENT 로 생기고 14시 30분은 늘지 않으며 15시 30초에 두 번째가 생긴다`() {
        saveBox(TODAY)
        insertMinutes(Instant.parse("2026-10-29T04:00:00Z"), 60) // 13:00~13:59 KST

        run() // 14:00:30 KST

        assertThat(hourlyRows()).isEqualTo(1)
        assertThat(hourlyEmailRows()).isZero()
        val row = jdbcTemplate.queryForMap(
            "SELECT channel, discord_target, discord_push FROM account_pnl_mail WHERE event_key LIKE '%.box-hourly.%'",
        )
        assertThat(row["channel"]).isEqualTo("DISCORD")
        assertThat(row["discord_target"]).isEqualTo("MARKET")
        assertThat(row["discord_push"]).isEqualTo("SILENT")

        clock.advance(Duration.ofSeconds(1770)) // 14:30:00 KST
        insertMinutes(Instant.parse("2026-10-29T05:00:00Z"), 60) // 14:00~14:59 KST
        run()

        assertThat(hourlyRows()).isEqualTo(1)
        assertThat(hourlyEmailRows()).isZero()

        clock.advance(Duration.ofSeconds(1830)) // 15:00:30 KST
        run()

        assertThat(hourlyRows()).isEqualTo(2)
        assertThat(hourlyEmailRows()).isZero()
        assertThat(
            jdbcTemplate.queryForList(
                "SELECT event_key FROM account_pnl_mail WHERE event_key LIKE '%.box-hourly.%' ORDER BY event_key",
                String::class.java,
            ).map { it.substringAfterLast('.') },
        ).containsExactly("1793250000", "1793253600") // 14:00, 15:00 KST epoch seconds
    }

    @Test
    fun `current 가 없는 14시 0분 30초는 행이 없고 14시 1분에 확인 불가 없는 1행 14시 1분 30초에도 1행`() {
        saveBox(TODAY)
        insertMinutes(Instant.parse("2026-10-29T04:00:00Z"), 60) // 13:00~13:59 KST

        run(PremiumReadPort { null }) // 14:00:30 KST

        assertThat(hourlyRows()).isZero()

        clock.advance(Duration.ofSeconds(30)) // 14:01:00 KST
        run()

        assertThat(hourlyRows()).isEqualTo(1)
        val body = jdbcTemplate.queryForList(
            "SELECT body FROM account_pnl_mail WHERE event_key LIKE '%.box-hourly.%'",
            String::class.java,
        ).single()
        assertThat(body).doesNotContainPattern("현재 김프\\s*:?\\s*확인 불가")
        assertThat(body).containsPattern("현재 김프\\s*:?\\s*[+-]?\\d+\\.\\d+%")

        clock.advance(Duration.ofSeconds(30)) // 14:01:30 KST
        run()

        assertThat(hourlyRows()).isEqualTo(1)
    }

    // ---- 도우미 ----

    private fun hourlyRows(): Int = jdbcTemplate.queryForObject(
        "SELECT COUNT(*) FROM account_pnl_mail WHERE event_key LIKE '%.box-hourly.%'",
        Int::class.java,
    )!!

    private fun hourlyEmailRows(): Int = jdbcTemplate.queryForObject(
        "SELECT COUNT(*) FROM account_pnl_mail WHERE event_key LIKE '%.box-hourly.%' AND channel = 'EMAIL'",
        Int::class.java,
    )!!

    private fun saveBox(day: LocalDate) {
        val saved = boxes.saveIfAbsent(
            PremiumBox(
                MarketPair.default(BTC),
                day,
                day.minusDays(30).atStartOfDay(KST).toInstant(),
                day.atStartOfDay(KST).toInstant(),
                BoxLevel(BigDecimal("0.300"), BigDecimal("2.0")),
                BoxLevel(BigDecimal("0.500"), BigDecimal("2.5")),
                BoxLevel(BigDecimal("0.800"), BigDecimal("3.0")),
                BigDecimal("4.0"),
                BigDecimal("0.5"),
                40_000,
                43_200,
                AT_1400_30,
            ),
        )
        assertThat(saved).isTrue()
    }

    private fun insertMinutes(from: Instant, count: Int) {
        repeat(count) { index ->
            val at = UTC_FORMAT.format(from.plus(Duration.ofMinutes(index.toLong())))
            val close = BigDecimal("1.00")
            jdbcTemplate.update(
                "INSERT INTO premium_minute (symbol, korea_exchange, foreign_exchange, minute_at, high, low, open, close, " +
                    "avg, count, created_at, fx_rate) VALUES ('BTC', 'BITHUMB', 'BINANCE', ?, ?, ?, ?, ?, ?, 60, ?, 1400.0000)",
                at,
                close,
                close,
                close,
                close,
                close,
                at,
            )
        }
    }

    private companion object {
        /** 2026-10-29 14:00:30 KST. */
        val AT_1400_30: Instant = Instant.parse("2026-10-29T05:00:30Z")
        val KST: ZoneId = ZoneId.of("Asia/Seoul")
        val TODAY: LocalDate = LocalDate.of(2026, 10, 29)
        val UTC_FORMAT: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC)
        val BTC = Symbol("BTC")
        val MARKET = BatchMarket(
            MarketPair.default(BTC),
            Quote.coin(BTC, Currency.KRW),
            Quote.coin(BTC, Currency.USD),
            Currency.USD,
            Currency.KRW,
        )
    }
}
