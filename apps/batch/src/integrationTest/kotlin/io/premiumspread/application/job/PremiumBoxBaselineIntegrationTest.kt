package io.premiumspread.application.job

import io.premiumspread.application.common.JobExecutor
import io.premiumspread.application.common.JobResult
import io.premiumspread.application.job.OwnerMarketAlertIntegrationTest.AlwaysLock
import io.premiumspread.application.job.OwnerMarketAlertIntegrationTest.MutableClock
import io.premiumspread.application.job.OwnerMarketAlertIntegrationTest.NoopAlert
import io.premiumspread.application.job.OwnerMarketAlertIntegrationTest.NoopRecorder
import io.premiumspread.application.job.ownermarket.PremiumBoxBaselineJob
import io.premiumspread.domain.accountpnl.OwnerAlertOutbox
import io.premiumspread.domain.aggregation.PremiumAggregationReadPort
import io.premiumspread.domain.batch.BatchMarket
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.owneralert.OwnerAlertChannels
import io.premiumspread.domain.owneralert.OwnerAlertRouting
import io.premiumspread.domain.ownermarket.PremiumBoxStore
import io.premiumspread.domain.ticker.Currency
import io.premiumspread.domain.ticker.Quote
import io.premiumspread.domain.ticker.Symbol
import io.premiumspread.support.BatchIntegrationTestBase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * #159 AC3·AC4·AC5 — 박스 기준선 Job 을 실제 MySQL(premium_minute·premium_box_baseline·account_pnl_mail)로 돌린다.
 * cron 이 아니라 조정 가능한 Clock 으로 회차 시각을 옮기며 `job.run()` 을 직접 부른다(design B8).
 * 테이블 초기화는 [BatchIntegrationTestBase] 가 매 테스트 전에 한다(premium_box_baseline 포함).
 */
class PremiumBoxBaselineIntegrationTest : BatchIntegrationTestBase() {

    @Autowired private lateinit var aggregations: PremiumAggregationReadPort

    @Autowired private lateinit var boxes: PremiumBoxStore

    @Autowired private lateinit var outbox: OwnerAlertOutbox

    private val clock = MutableClock(kst("00:05:30"))
    private val executors = mutableListOf<JobExecutor>()

    @AfterEach
    fun closeExecutors() {
        executors.forEach { it.close() }
    }

    private fun job() = PremiumBoxBaselineJob(
        aggregations,
        { MARKET },
        boxes,
        outbox,
        ROUTING,
        JobExecutor(AlwaysLock, NoopRecorder, NoopAlert, clock).also { executors += it },
        clock,
        zone = KST,
    )

    private fun runAt(time: String): JobResult {
        val target = kst(time)
        clock.advance(Duration.between(clock.instant(), target))
        return job().run()
    }

    @Test
    fun `midnight race saves on the run after the last minute appears`() {
        insertMinutes(WINDOW_FROM, MINUTES_30D - 1)

        assertThat(runAt("00:05:30")).isEqualTo(JobResult.Skipped("box-not-ready"))
        assertThat(boxRows()).isZero()

        insertMinutes(LAST_MINUTE, 1)
        assertThat(runAt("00:06:30")).isEqualTo(JobResult.Success)
        assertThat(boxRows()).isEqualTo(1)
    }

    @Test
    fun `late last minute after deadline still saves`() {
        insertMinutes(WINDOW_FROM, MINUTES_30D - 1)
        assertThat(runAt("01:09:30")).isEqualTo(JobResult.Skipped("box-not-ready"))
        assertThat(boxRows()).isZero()

        insertMinutes(LAST_MINUTE, 1)
        assertThat(runAt("01:10:30")).isEqualTo(JobResult.Success)
        assertThat(boxRows()).isEqualTo(1)
    }

    @Test
    fun `saved row keeps window and is not changed by rerun`() {
        insertMinutes(WINDOW_FROM, MINUTES_30D)

        assertThat(runAt("00:05:30")).isEqualTo(JobResult.Success)
        val saved = boxRow()
        assertThat(saved["window_from"]).isEqualTo("2026-10-15 15:00:00")
        assertThat(saved["window_to"]).isEqualTo("2026-11-14 15:00:00")
        assertThat(saved["sample_count"]).isEqualTo(MINUTES_30D)
        assertThat(saved["expected_count"]).isEqualTo(MINUTES_30D)
        val box = boxes.find(PAIR, DAY)!!
        assertThat(box.windowFrom).isEqualTo(LocalDate.of(2026, 10, 16).atStartOfDay(KST).toInstant())
        assertThat(box.windowTo).isEqualTo(DAY.atStartOfDay(KST).toInstant())
        assertThat(box.computedAt).isEqualTo(kst("00:05:30"))

        // 같은 날 다시 돌린다 — 분봉 값이 바뀌어도 저장된 행은 그대로다
        jdbcTemplate.update("UPDATE premium_minute SET high = 9, low = 9, open = 9, close = 9, avg = 9")
        assertThat(runAt("00:30:30")).isEqualTo(JobResult.Skipped("already-computed"))
        assertThat(boxRows()).isEqualTo(1)
        assertThat(boxRow()).isEqualTo(saved)
    }

    @Test
    fun `unavailable alert is one row per channel after deadline`() {
        insertMinutes(WINDOW_FROM, MINUTES_30D - 1)

        assertThat(runAt("00:59:30")).isEqualTo(JobResult.Skipped("box-not-ready"))
        assertThat(alertRows()).isEmpty()

        assertThat(runAt("01:00:00")).isEqualTo(JobResult.Skipped("box-not-ready"))
        assertThat(runAt("01:01:00")).isEqualTo(JobResult.Skipped("box-not-ready"))

        assertThat(alertRows()).containsExactly("DISCORD")
        assertThat(allOutboxRows()).isEqualTo(1)
        assertThat(boxRows()).isZero()
    }

    @Test
    fun `insufficient evidence takes the same path`() {
        // 34,559 / 43,200 = 79.99% — 마지막 분(23:59)은 있다
        insertMinutes(LAST_MINUTE.minus(Duration.ofMinutes(INSUFFICIENT - 1L)), INSUFFICIENT)

        assertThat(runAt("00:59:30")).isEqualTo(JobResult.Skipped("box-not-ready"))
        assertThat(alertRows()).isEmpty()

        assertThat(runAt("01:00:00")).isEqualTo(JobResult.Skipped("box-not-ready"))
        assertThat(runAt("01:01:00")).isEqualTo(JobResult.Skipped("box-not-ready"))

        assertThat(alertRows()).containsExactly("DISCORD")
        assertThat(allOutboxRows()).isEqualTo(1)
        assertThat(boxRows()).isZero()
        val body = jdbcTemplate.queryForObject("SELECT body FROM account_pnl_mail", String::class.java)!!
        assertThat(body).contains("34559").contains("43200")
    }

    // ---- 도우미 ----

    private fun boxRows(): Int = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM premium_box_baseline", Int::class.java)!!

    /** 시각은 세션 시간대(UTC) 그대로 문자열로 읽는다 — JVM 시간대 변환이 끼지 않게. */
    private fun boxRow(): Map<String, Any?> = jdbcTemplate.queryForMap(
        "SELECT korea_exchange, foreign_exchange, symbol, DATE_FORMAT(box_date, '%Y-%m-%d') AS box_date, " +
            "DATE_FORMAT(window_from, '%Y-%m-%d %H:%i:%s') AS window_from, " +
            "DATE_FORMAT(window_to, '%Y-%m-%d %H:%i:%s') AS window_to, " +
            "entry_percentile, entry_value, mid_percentile, mid_value, exit_percentile, exit_value, high, low, " +
            "sample_count, expected_count, DATE_FORMAT(computed_at, '%Y-%m-%d %H:%i:%s.%f') AS computed_at " +
            "FROM premium_box_baseline",
    )

    /** 이 날짜 BOX_UNAVAILABLE 행의 채널 목록. */
    private fun alertRows(): List<String> = jdbcTemplate.queryForList(
        "SELECT channel FROM account_pnl_mail WHERE event_key = ? ORDER BY id",
        String::class.java,
        "box-unavailable.btc-bithumb-binance.2026-11-15",
    )

    private fun allOutboxRows(): Int = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM account_pnl_mail", Int::class.java)!!

    /**
     * [from] 부터 1분 간격 [count] 행을 서버에서 한 문장으로 만든다(행별 왕복 없이 30일 4만 행).
     * close 는 0.00~1.99 를 돌아 백분위가 서로 다르다.
     */
    private fun insertMinutes(from: Instant, count: Int) {
        val digits = "(SELECT 0 d UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4 " +
            "UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL SELECT 9)"
        jdbcTemplate.update(
            "INSERT INTO premium_minute (symbol, korea_exchange, foreign_exchange, minute_at, high, low, open, close, avg, " +
                "count, created_at, fx_rate) " +
                "SELECT 'BTC', 'BITHUMB', 'BINANCE', DATE_ADD(?, INTERVAL s.n MINUTE), v, v, v, v, v, 60, ?, 1400.0000 FROM (" +
                "SELECT a.d + 10 * b.d + 100 * c.d + 1000 * e.d + 10000 * f.d AS n, " +
                "((a.d + 10 * b.d + 100 * c.d + 1000 * e.d + 10000 * f.d) MOD 200) / 100 AS v " +
                "FROM $digits a, $digits b, $digits c, $digits e, $digits f) s WHERE s.n < ?",
            UTC_FORMAT.format(from),
            UTC_FORMAT.format(from),
            count,
        )
    }

    private companion object {
        val KST: ZoneId = ZoneId.of("Asia/Seoul")
        val DAY: LocalDate = LocalDate.of(2026, 11, 15)

        /** [D−30일 00:00, D 00:00) KST = [2026-10-15T15:00Z, 2026-11-14T15:00Z). */
        val WINDOW_FROM: Instant = Instant.parse("2026-10-15T15:00:00Z")
        val LAST_MINUTE: Instant = Instant.parse("2026-11-14T14:59:00Z")
        const val MINUTES_30D = 43_200
        const val INSUFFICIENT = 34_559
        val UTC_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC)

        val BTC = Symbol("BTC")
        val PAIR = MarketPair.default(BTC)
        val MARKET = BatchMarket(PAIR, Quote.coin(BTC, Currency.KRW), Quote.coin(BTC, Currency.USD), Currency.USD, Currency.KRW)
        val ROUTING = OwnerAlertRouting(OwnerAlertChannels(email = true, discord = true))

        fun kst(time: String): Instant = DAY.atTime(LocalTime.parse(time)).atZone(KST).toInstant()
    }
}
