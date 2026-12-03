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
import io.premiumspread.domain.accountpnl.AccountPnlLatest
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
 * #161 AC3·AC4 - 박스 신호를 실제 MySQL(premium_minute·premium_box_baseline·account_pnl_latest·
 * owner_market_alert_state·account_pnl_mail)로 돌린다. 현재 김프·환율만 fake 다.
 * 공용 상태 초기화는 [BatchIntegrationTestBase] 가 한다(위 테이블 모두 BATCH_TABLES 포함).
 */
class OwnerMarketBoxSignalIntegrationTest : BatchIntegrationTestBase() {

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
    fun `AC3 포지션을 모르면 박스 알림과 상태 변화가 없고 최신 관측이 생기면 같은 분봉에서 진입 행이 생긴다`() {
        saveBox(TODAY)
        insertLastHour("1.00")

        run()

        assertThat(entryRows()).isZero()
        assertThat(boxStateRows()).isZero()

        pnlLatest.record(AccountPnlLatest(false, null, null, NOW.minusSeconds(10)))
        clock.advance(Duration.ofSeconds(10)) // 같은 분(00:10) 안

        run()

        assertThat(entryRows()).isEqualTo(1)
        assertThat(boxStateRows()).isEqualTo(2) // 진입 해제 + 근접 해제
    }

    @Test
    fun `AC3 모름 회차는 박스 상태 version 을 바꾸지 않고 5분 1초는 모름 5분 0초는 알려짐이다`() {
        saveBox(TODAY)
        insertLastHour("1.00")
        pnlLatest.record(AccountPnlLatest(false, null, null, NOW.minusSeconds(10)))
        run()
        assertThat(entryRows()).isEqualTo(1)
        val before = boxStateVersions()
        assertThat(before.values).containsOnly(1L)

        // 6분 뒤 - 00:10Z 부터 close 가 P50 이상이라 알려지면 재무장한다
        clock.advance(Duration.ofMinutes(6))
        val now = clock.instant()
        insertMinutes(Instant.parse("2026-10-29T00:10:00Z"), 6, "2.60")

        pnlLatest.record(AccountPnlLatest(false, null, null, now.minusSeconds(301)))
        run()
        assertThat(boxStateVersions()).isEqualTo(before)
        assertThat(entryRows()).isEqualTo(1)

        pnlLatest.record(AccountPnlLatest(false, null, null, now.minusSeconds(300)))
        run()
        assertThat(boxStateVersions().values).containsOnly(2L)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM owner_market_alert_state WHERE signal_key LIKE '%.box-%' AND signal_key NOT LIKE '%.box-hourly' AND last_notified_at IS NOT NULL",
                Int::class.java,
            ),
        ).isZero()
    }

    @Test
    fun `AC4 그날 박스가 없으면 전날 박스가 있어도 0건이고 그날 박스를 저장한 직후 진입 행이 채널당 1개이며 다음 회차에도 늘지 않는다`() {
        saveBox(TODAY.minusDays(1))
        insertLastHour("1.00")
        pnlLatest.record(AccountPnlLatest(false, null, null, NOW.minusSeconds(10)))

        run()

        assertThat(entryRows()).isZero()
        assertThat(boxStateRows()).isZero()

        saveBox(TODAY)
        run()

        assertThat(entryRows()).isEqualTo(1)
        // BOX_ENTRY 기본 경로는 email=false·Discord 라 켜진 채널은 Discord 하나다
        assertThat(
            jdbcTemplate.queryForList(
                "SELECT channel FROM account_pnl_mail WHERE event_key LIKE '%.box-entry.%'",
                String::class.java,
            ),
        ).containsExactly("DISCORD")

        clock.advance(Duration.ofSeconds(10))
        run()
        assertThat(entryRows()).isEqualTo(1)
    }

    @Test
    fun `AC4 직전 완성 분봉이 없고 그 전 분봉만 진입 구역이면 0건이고 상태 행도 없다`() {
        saveBox(TODAY)
        // 마지막 분봉이 00:08Z - 직전 분봉(00:09Z) 결손
        insertMinutes(Instant.parse("2026-10-28T23:09:00Z"), 60, "1.00")
        pnlLatest.record(AccountPnlLatest(false, null, null, NOW.minusSeconds(10)))

        run()

        assertThat(entryRows()).isZero()
        assertThat(boxStateRows()).isZero()
    }

    // ---- 도우미 ----

    private fun entryRows(): Int = jdbcTemplate.queryForObject(
        "SELECT COUNT(*) FROM account_pnl_mail WHERE event_key LIKE '%.box-entry.%'",
        Int::class.java,
    )!!

    private fun boxStateRows(): Int = jdbcTemplate.queryForObject(
        "SELECT COUNT(*) FROM owner_market_alert_state WHERE signal_key LIKE '%.box-%' AND signal_key NOT LIKE '%.box-hourly'",
        Int::class.java,
    )!!

    private fun boxStateVersions(): Map<String, Long> = jdbcTemplate
        .queryForList("SELECT signal_key, version FROM owner_market_alert_state WHERE signal_key LIKE '%.box-%' AND signal_key NOT LIKE '%.box-hourly'")
        .associate { it["signal_key"] as String to (it["version"] as Number).toLong() }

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
