package io.premiumspread.application.job

import io.premiumspread.application.common.JobExecutor
import io.premiumspread.application.common.JobResult
import io.premiumspread.application.job.OwnerMarketAlertIntegrationTest.AlwaysLock
import io.premiumspread.application.job.OwnerMarketAlertIntegrationTest.NoopAlert
import io.premiumspread.application.job.OwnerMarketAlertIntegrationTest.NoopRecorder
import io.premiumspread.application.job.aggregation.AggregationWindowPolicy
import io.premiumspread.application.job.premium.BackfillBoxTarget
import io.premiumspread.application.job.premium.PremiumBackfillGate
import io.premiumspread.application.job.premium.PremiumBackfillJob
import io.premiumspread.domain.aggregation.PremiumAggregatePort
import io.premiumspread.domain.aggregation.PremiumAggregationReadPort
import io.premiumspread.domain.batch.BatchMarket
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.ownermarket.BoxLevel
import io.premiumspread.domain.ownermarket.PremiumBox
import io.premiumspread.domain.ownermarket.PremiumBoxCalculator
import io.premiumspread.domain.ownermarket.PremiumBoxSettings
import io.premiumspread.domain.ownermarket.PremiumBoxStore
import io.premiumspread.domain.premium.backfill.PremiumBackfillWritePort
import io.premiumspread.domain.ticker.Currency
import io.premiumspread.domain.ticker.Quote
import io.premiumspread.domain.ticker.Symbol
import io.premiumspread.infrastructure.batch.backfill.PremiumBackfillSourceProperties
import io.premiumspread.infrastructure.batch.backfill.PremiumSourceHistoryAdapter
import io.premiumspread.infrastructure.batch.exchange.ExchangeRateClientProperties
import io.premiumspread.redis.AggregationTimeUnit
import io.premiumspread.redis.RedisKeyGenerator
import io.premiumspread.support.BatchIntegrationTestBase
import io.premiumspread.support.FixedClockTestConfig
import io.premiumspread.testing.MutableClock
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Import
import java.math.BigDecimal
import java.net.URI
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/**
 * #195 AC8 — 2일에 걸친 정지 구간을 실제 MySQL·Redis 와 MockWebServer 원천으로 한 번에 백필한다.
 *
 * Redis 시계열 쓰기는 컨텍스트 Clock 기준으로 보존 기간 밖 score 를 지우므로, 컨텍스트 Clock 을
 * [FixedClockTestConfig.FIXED_INSTANT](2026-05-12T00:00:10Z) 로 고정하고 Job 시각을 그 바로 뒤에 둔다.
 *
 * 시나리오(KST):
 * - 실시간 분봉(count=60): 05-06 00:00 ~ 05-09 22:30, 05-11 22:30 ~ 05-12 08:59
 * - 정지 구간: [05-09 22:30, 05-11 22:30) = 2880분, 한 묶음
 * - 05-10 박스는 미리 있다. 05-09·05-11 박스는 없다(박스 창 3일).
 */
@Import(FixedClockTestConfig::class)
class PremiumBackfillJobIntegrationTest : BatchIntegrationTestBase() {

    @Autowired private lateinit var aggregations: PremiumAggregationReadPort

    @Autowired private lateinit var aggregates: PremiumAggregatePort

    @Autowired private lateinit var writes: PremiumBackfillWritePort

    @Autowired private lateinit var boxes: PremiumBoxStore

    @Autowired private lateinit var windows: AggregationWindowPolicy

    private val exchanges = FakeExchanges()
    private val server = MockWebServer()
    private val clock = MutableClock(JOB_CREATED_AT)
    private val executors = mutableListOf<JobExecutor>()

    @BeforeEach
    fun startServer() {
        server.dispatcher = exchanges
        server.start()
    }

    @AfterEach
    fun tearDown() {
        executors.forEach { it.close() }
        server.shutdown()
    }

    @Test
    fun `two day outage is backfilled into minutes hours days and boxes in one run`() {
        insertRealtime(Instant.parse("2026-05-05T15:00:00Z"), GAP_FROM)
        insertRealtime(GAP_TO, SCAN_TO)
        exchanges.bithumb(GAP_FROM.minus(Duration.ofMinutes(10)), GAP_TO)
        exchanges.binance(GAP_FROM.minus(Duration.ofMinutes(10)), GAP_TO)
        exchanges.fx(GAP_FROM.minus(Duration.ofHours(2)), GAP_TO)
        boxes.saveIfAbsent(existingBox())
        val realtimeBefore = realtimeFingerprint()
        val existingBoxBefore = boxRow(EXISTING_BOX_DAY)

        val gate = PremiumBackfillGate(clock, Duration.ofMinutes(30), initiallyOpen = false)
        val job = job(gate)
        clock.set(RUN_AT)

        assertThat(job.run()).isEqualTo(JobResult.Success)
        assertThat(gate.isOpen()).isTrue()

        // (a) 공백 구간에만 count=4 분봉, 실시간 분봉은 그대로
        val backfilled = jdbcTemplate.queryForMap(
            "SELECT COUNT(*) AS n, DATE_FORMAT(MIN(minute_at), '%Y-%m-%d %H:%i') AS first_at, " +
                "DATE_FORMAT(MAX(minute_at), '%Y-%m-%d %H:%i') AS last_at FROM premium_minute WHERE count = 4",
        )
        assertThat(backfilled["n"]).isEqualTo(2880L)
        assertThat(backfilled["first_at"]).isEqualTo("2026-05-09 13:30")
        assertThat(backfilled["last_at"]).isEqualTo("2026-05-11 13:29")
        assertThat(realtimeFingerprint()).isEqualTo(realtimeBefore)

        // (b) Redis 분봉에는 25시간 이내 백필 분만, 키 TTL 이 걸려 있다
        val minuteKey = key(AggregationTimeUnit.MINUTES)
        val minutes = redisTemplate.opsForZSet().rangeWithScores(minuteKey, 0, -1)!!.toList()
        assertThat(minutes).hasSize(869)
        assertThat(minutes.first().score!!.toLong()).isEqualTo(Instant.parse("2026-05-10T23:01:00Z").toEpochMilli())
        assertThat(minutes.last().score!!.toLong()).isEqualTo(Instant.parse("2026-05-11T13:29:00Z").toEpochMilli())
        assertThat(minutes.map { it.value!!.split(":")[5] }.distinct()).containsExactly("4")
        assertThat(redisTemplate.getExpire(minuteKey, TimeUnit.SECONDS)).isBetween(1L, Duration.ofHours(25).seconds)

        // (c) 끝난 시간봉·일봉이 DB 와 Redis 에 있다 (일봉 score = KST 자정)
        assertThat(hourCount("2026-05-09 13:00:00")).isEqualTo(1920)
        assertThat(hourCount("2026-05-10 00:00:00")).isEqualTo(240)
        assertThat(hourCount("2026-05-11 13:00:00")).isEqualTo(1920)
        assertThat(rowCount("premium_hour")).isEqualTo(49)
        val hours = redisTemplate.opsForZSet().rangeWithScores(key(AggregationTimeUnit.HOURS), 0, -1)!!.toList()
        assertThat(hours).hasSize(49)
        assertThat(hours.first().score!!.toLong()).isEqualTo(Instant.parse("2026-05-09T13:00:00Z").toEpochMilli())
        assertThat(hours.last().score!!.toLong()).isEqualTo(Instant.parse("2026-05-11T13:00:00Z").toEpochMilli())

        assertThat(jdbcTemplate.queryForList("SELECT DATE_FORMAT(day_at, '%Y-%m-%d') FROM premium_day ORDER BY day_at", String::class.java))
            .containsExactly("2026-05-09", "2026-05-10", "2026-05-11")
        assertThat(jdbcTemplate.queryForObject("SELECT count FROM premium_day WHERE day_at = '2026-05-10'", Int::class.java))
            .isEqualTo(5760)
        val days = redisTemplate.opsForZSet().rangeWithScores(key(AggregationTimeUnit.DAYS), 0, -1)!!.toList()
        assertThat(days.map { Instant.ofEpochMilli(it.score!!.toLong()) }).containsExactly(
            Instant.parse("2026-05-08T15:00:00Z"),
            Instant.parse("2026-05-09T15:00:00Z"),
            Instant.parse("2026-05-10T15:00:00Z"),
        )
        assertThat(days[1].value!!.split(":")[5]).isEqualTo("5760")

        // (d) 행이 없던 지난 날짜 박스가 생기고 이미 있던 박스는 그대로
        assertThat(jdbcTemplate.queryForList("SELECT DATE_FORMAT(box_date, '%Y-%m-%d') FROM premium_box_baseline ORDER BY box_date", String::class.java))
            .containsExactly("2026-05-09", "2026-05-10", "2026-05-11")
        assertThat(boxRow(LocalDate.parse("2026-05-09"))["sample_count"]).isEqualTo(4320)
        assertThat(boxRow(LocalDate.parse("2026-05-11"))["sample_count"]).isEqualTo(4320)
        assertThat(boxRow(EXISTING_BOX_DAY)).isEqualTo(existingBoxBefore)
    }

    private fun job(gate: PremiumBackfillGate) = PremiumBackfillJob(
        aggregations = aggregations,
        aggregates = aggregates,
        sources = PremiumSourceHistoryAdapter(sourceProperties(), ExchangeRateClientProperties(endpoint = baseUrl(), apiKey = "test-key")),
        writes = writes,
        market = { MARKET },
        gate = gate,
        executor = JobExecutor(AlwaysLock, NoopRecorder, NoopAlert, clock).also { executors += it },
        clock = clock,
        windows = windows,
        box = BackfillBoxTarget(boxes, BOX_SETTINGS, KST),
    )

    private fun baseUrl(): URI = URI.create(server.url("/").toString().removeSuffix("/"))

    private fun sourceProperties() = PremiumBackfillSourceProperties(
        bithumbBaseUrl = baseUrl(),
        binanceBaseUrl = baseUrl(),
        connectTimeout = Duration.ofSeconds(2),
        readTimeout = Duration.ofSeconds(5),
        maxRetries = 0,
        initialBackoff = Duration.ofMillis(1),
        maxBackoff = Duration.ofMillis(5),
        requestPause = Duration.ZERO,
    )

    private fun existingBox(): PremiumBox {
        val window = PremiumBoxCalculator.window(EXISTING_BOX_DAY, BOX_SETTINGS, KST)
        return PremiumBox(
            pair = PAIR,
            boxDate = EXISTING_BOX_DAY,
            windowFrom = window.from,
            windowTo = window.to,
            entry = BoxLevel(BigDecimal("0.30"), BigDecimal("7.1111")),
            mid = BoxLevel(BigDecimal("0.50"), BigDecimal("7.2222")),
            exit = BoxLevel(BigDecimal("0.80"), BigDecimal("7.3333")),
            high = BigDecimal("7.9999"),
            low = BigDecimal("7.0001"),
            sampleCount = 1234,
            expectedCount = BOX_SETTINGS.expectedCount,
            computedAt = Instant.parse("2026-05-10T00:00:00Z"),
        )
    }

    private fun key(unit: AggregationTimeUnit) = RedisKeyGenerator.premiumV2AggregationKey("BITHUMB", "BINANCE", "BTC", unit.name)

    private fun rowCount(table: String): Int = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM `$table`", Int::class.java)!!

    private fun hourCount(hourAt: String): Int? =
        jdbcTemplate.queryForObject("SELECT count FROM premium_hour WHERE hour_at = ?", Int::class.java, hourAt)

    /** 실시간(count=60) 분봉의 개수·값 합계 — 백필이 실시간 행을 건드리면 달라진다. */
    private fun realtimeFingerprint(): Map<String, Any?> = jdbcTemplate.queryForMap(
        "SELECT COUNT(*) AS n, SUM(close) AS close_sum, SUM(avg) AS avg_sum, " +
            "DATE_FORMAT(MIN(minute_at), '%Y-%m-%d %H:%i') AS first_at, DATE_FORMAT(MAX(minute_at), '%Y-%m-%d %H:%i') AS last_at " +
            "FROM premium_minute WHERE count = 60",
    )

    /** 시각은 세션 시간대(UTC) 그대로 문자열로 읽는다 — JVM 시간대 변환이 끼지 않게. */
    private fun boxRow(day: LocalDate): Map<String, Any?> = jdbcTemplate.queryForMap(
        "SELECT DATE_FORMAT(window_from, '%Y-%m-%d %H:%i:%s') AS window_from, " +
            "DATE_FORMAT(window_to, '%Y-%m-%d %H:%i:%s') AS window_to, " +
            "entry_value, mid_value, exit_value, high, low, sample_count, expected_count, " +
            "DATE_FORMAT(computed_at, '%Y-%m-%d %H:%i:%s.%f') AS computed_at " +
            "FROM premium_box_baseline WHERE box_date = ?",
        day.toString(),
    )

    /** [from, to) 1분 간격 실시간 분봉(count=60)을 서버에서 한 문장으로 만든다. close 는 0.00~1.99 를 돈다. */
    private fun insertRealtime(from: Instant, to: Instant) {
        val count = Duration.between(from, to).toMinutes()
        val digits = "(SELECT 0 d UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4 " +
            "UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL SELECT 9)"
        jdbcTemplate.update(
            "INSERT INTO premium_minute (symbol, korea_exchange, foreign_exchange, minute_at, high, low, open, close, avg, " +
                "count, created_at, fx_rate) " +
                "SELECT 'BTC', 'BITHUMB', 'BINANCE', DATE_ADD(?, INTERVAL s.n MINUTE), v, v, v, v, v, 60, ?, 1400.0000 FROM (" +
                "SELECT a.d + 10 * b.d + 100 * c.d + 1000 * e.d AS n, " +
                "((a.d + 10 * b.d + 100 * c.d + 1000 * e.d) MOD 200) / 100 AS v " +
                "FROM $digits a, $digits b, $digits c, $digits e) s WHERE s.n < ?",
            UTC_FORMAT.format(from),
            UTC_FORMAT.format(from),
            count,
        )
    }

    /** 빗썸 분봉·바이낸스 klines·Twelve Data time_series 를 흉내 낸다. 응답 형식은 PremiumSourceHistoryAdapterTest 와 같다. */
    private class FakeExchanges : Dispatcher() {
        private val bithumb = sortedSetOf<Instant>()
        private val binance = sortedSetOf<Instant>()
        private val fx = sortedMapOf<Instant, BigDecimal>()

        fun bithumb(from: Instant, to: Instant) = bithumb.addAll(minutes(from, to))

        fun binance(from: Instant, to: Instant) = binance.addAll(minutes(from, to))

        fun fx(from: Instant, to: Instant) = minutes(from, to).forEach { fx[it] = BigDecimal("1400.00") }

        override fun dispatch(request: RecordedRequest): MockResponse {
            val url = request.requestUrl!!
            return when (url.encodedPath) {
                "/v1/candles/minutes/1" -> bithumbPage(url.queryParameter("to")!!, url.queryParameter("count")!!.toInt())

                "/fapi/v1/klines" -> binancePage(
                    Instant.ofEpochMilli(url.queryParameter("startTime")!!.toLong()),
                    Instant.ofEpochMilli(url.queryParameter("endTime")!!.toLong()),
                    url.queryParameter("limit")!!.toInt(),
                )

                "/time_series" -> timeSeries(url.queryParameter("start_date"), url.queryParameter("end_date")!!, url.queryParameter("outputsize")!!.toInt())

                else -> MockResponse().setResponseCode(404)
            }
        }

        private fun bithumbPage(to: String, count: Int): MockResponse {
            val cursor = LocalDateTime.parse(to, UTC_FORMAT).atZone(KST).toInstant()
            val page = bithumb.headSet(cursor).reversed().take(count)
            return json(
                page.joinToString(",", "[", "]") { minute ->
                    """{"market":"KRW-BTC","candle_date_time_utc":"${LocalDateTime.ofInstant(minute, ZoneOffset.UTC)}",""" +
                        """"opening_price":${koreaPrice(minute, 0)},"high_price":${koreaPrice(minute, 1)},""" +
                        """"low_price":${koreaPrice(minute, 2)},"trade_price":${koreaPrice(minute, 3)}}"""
                },
            )
        }

        private fun binancePage(start: Instant, end: Instant, limit: Int): MockResponse {
            val page = binance.filter { it >= start && it <= end }.take(limit)
            return json(
                page.joinToString(",", "[", "]") { minute ->
                    val openTime = minute.toEpochMilli()
                    """[$openTime,"100000.00","100000.10","99999.90","100000.05","10.0",${openTime + 59_999},"0",1,"0","0","0"]"""
                },
            )
        }

        private fun timeSeries(start: String?, end: String, outputSize: Int): MockResponse {
            val endAt = LocalDateTime.parse(end, UTC_FORMAT).toInstant(ZoneOffset.UTC)
            val startAt = start?.let { LocalDateTime.parse(it, UTC_FORMAT).toInstant(ZoneOffset.UTC) } ?: Instant.MIN
            val values = fx.filterKeys { it >= startAt && it <= endAt }.entries.reversed().take(outputSize)
            if (values.isEmpty()) {
                return json("""{"code":400,"message":"No data is available on the specified dates.","status":"error"}""")
            }
            val body = values.joinToString(",") { (at, rate) ->
                """{"datetime":"${UTC_FORMAT.format(at.atOffset(ZoneOffset.UTC))}","open":"$rate","high":"$rate","low":"$rate","close":"$rate"}"""
            }
            return json("""{"meta":{"symbol":"USD/KRW","interval":"1min"},"values":[$body],"status":"ok"}""")
        }

        private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

        private fun minutes(from: Instant, to: Instant): List<Instant> =
            generateSequence(from) { it.plus(Duration.ofMinutes(1)) }.takeWhile { it < to }.toList()

        /** Redis 분봉 ZSet 은 같은 직렬화 값을 한 member 로 합치므로, 공백(2880분) 안에서 분마다 김프가 다르게 만든다. */
        private fun koreaPrice(minute: Instant, offset: Int): BigDecimal =
            BigDecimal.valueOf(130_000_000L + (minute.epochSecond / 60 % 3000) * 10_000 + offset * 100)
    }

    private companion object {
        val KST: ZoneId = ZoneId.of("Asia/Seoul")
        val UTC_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC)

        /** Job 은 실행보다 앞서 만들어진다 — 기동 뒤 첫 실시간 분봉(23:58Z)이 있어야 공백의 뒤가 막힌다. */
        val JOB_CREATED_AT: Instant = Instant.parse("2026-05-11T23:58:30Z")
        val RUN_AT: Instant = Instant.parse("2026-05-12T00:00:30Z")
        val SCAN_TO: Instant = Instant.parse("2026-05-12T00:00:00Z")
        val GAP_FROM: Instant = Instant.parse("2026-05-09T13:30:00Z")
        val GAP_TO: Instant = Instant.parse("2026-05-11T13:30:00Z")
        val EXISTING_BOX_DAY: LocalDate = LocalDate.parse("2026-05-10")
        val BOX_SETTINGS = PremiumBoxSettings(windowDays = 3)

        val BTC = Symbol("BTC")
        val PAIR = MarketPair.default(BTC)
        val MARKET = BatchMarket(PAIR, Quote.coin(BTC, Currency.KRW), Quote.coin(BTC, Currency.USD), Currency.USD, Currency.KRW)
    }
}
