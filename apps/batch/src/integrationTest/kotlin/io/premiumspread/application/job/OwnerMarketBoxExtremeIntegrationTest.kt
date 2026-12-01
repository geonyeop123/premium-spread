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
 * #162 AC2 - 30일 박스 밖 극단을 실제 MySQL(premium_minute·premium_box_baseline·owner_market_alert_state·
 * account_pnl_mail)로 돌린다. 현재 김프·환율만 fake 다. account_pnl_latest 는 비워 둔다(포지션 무관, design C5).
 * 공용 상태 초기화는 [BatchIntegrationTestBase] 가 한다.
 */
class OwnerMarketBoxExtremeIntegrationTest : BatchIntegrationTestBase() {

    @Autowired private lateinit var marketStore: OwnerMarketAlertStore

    @Autowired private lateinit var pnlLatest: AccountPnlLatestStore

    @Autowired private lateinit var aggregations: PremiumAggregationReadPort

    @Autowired private lateinit var boxes: PremiumBoxStore

    private val clock = MutableClock(NOW)
    private val executors = mutableListOf<JobExecutor>()

    @AfterEach
    fun closeExecutors() {
        executors.forEach { it.close() }
    }

    private fun job() = OwnerMarketSignalJob(
        FakeCurrent(clock),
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

    private fun run() = assertThat(job().run()).isEqualTo(JobResult.Success)

    /** 직전 60분 분봉(00:09Z 까지)을 [close] 로 채운다. */
    private fun insertLastHour(close: String) = insertMinutes(Instant.parse("2026-10-28T23:10:00Z"), 60, close)

    @Test
    fun `AC2 포지션 관측이 없어도 직전 분봉 close 가 30일 최고를 넘으면 채널당 1행이고 같은 분봉 다음 회차에 늘지 않는다`() {
        saveBox(TODAY)
        insertLastHour("4.10")
        assertThat(pnlLatest.find()).isNull()

        run()

        assertThat(
            jdbcTemplate.queryForList(
                "SELECT channel FROM account_pnl_mail WHERE event_key LIKE '%.box-extreme-high.%'",
                String::class.java,
            ),
        ).containsExactly("DISCORD")
        assertThat(extremeStateKeys()).containsExactly("market.btc-bithumb-binance.box-extreme-high")

        clock.advance(Duration.ofSeconds(10))
        run()

        assertThat(extremeRows()).isEqualTo(1)
    }

    @Test
    fun `AC2 그날 박스가 없고 전날 박스만 있으면 극단 행과 상태 행이 0이다`() {
        saveBox(TODAY.minusDays(1))
        insertLastHour("4.10")

        run()

        assertThat(extremeRows()).isZero()
        assertThat(extremeStateKeys()).isEmpty()
    }

    private fun extremeRows(): Int = jdbcTemplate.queryForObject(
        "SELECT COUNT(*) FROM account_pnl_mail WHERE event_key LIKE '%.box-extreme-%'",
        Int::class.java,
    )!!

    private fun extremeStateKeys(): List<String> = jdbcTemplate.queryForList(
        "SELECT signal_key FROM owner_market_alert_state WHERE signal_key LIKE '%.box-extreme-%'",
        String::class.java,
    )

    // ---- 도우미 ----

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
                NOW,
            ),
        )
        assertThat(saved).isTrue()
    }

    private fun insertMinutes(from: Instant, count: Int, close: String) {
        repeat(count) { index ->
            val at = UTC_FORMAT.format(from.plus(Duration.ofMinutes(index.toLong())))
            jdbcTemplate.update(
                "INSERT INTO premium_minute (symbol, korea_exchange, foreign_exchange, minute_at, high, low, open, close, " +
                    "avg, count, created_at, fx_rate) VALUES ('BTC', 'BITHUMB', 'BINANCE', ?, ?, ?, ?, ?, ?, 60, ?, 1400.0000)",
                at,
                BigDecimal(close),
                BigDecimal(close),
                BigDecimal(close),
                BigDecimal(close),
                BigDecimal(close),
                at,
            )
        }
    }

    private companion object {
        /** 2026-10-29 09:10:30 KST - 박스 날짜 2026-10-29, 직전 분봉 00:09Z. */
        val NOW: Instant = Instant.parse("2026-10-29T00:10:30Z")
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
