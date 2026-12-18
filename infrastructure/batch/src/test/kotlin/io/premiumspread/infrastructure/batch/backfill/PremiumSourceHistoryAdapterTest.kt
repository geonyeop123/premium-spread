package io.premiumspread.infrastructure.batch.backfill

import io.premiumspread.domain.batch.BatchMarket
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.ticker.Currency
import io.premiumspread.domain.ticker.Exchange
import io.premiumspread.domain.ticker.Quote
import io.premiumspread.domain.ticker.Symbol
import io.premiumspread.infrastructure.batch.exchange.ExchangeRateClientProperties
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.net.URI
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

class PremiumSourceHistoryAdapterTest {
    private lateinit var server: MockWebServer
    private lateinit var exchange: FakeExchanges

    @BeforeEach
    fun setUp() {
        exchange = FakeExchanges()
        server = MockWebServer()
        server.dispatcher = exchange
        server.start()
    }

    @AfterEach
    fun tearDown() = server.shutdown()

    @Test
    fun `빗썸·바이낸스 1분봉은 페이지를 넘겨 구간 안의 봉만 받는다`() {
        val to = T0.plus(Duration.ofMinutes(1600))
        exchange.bithumb(T0.minus(Duration.ofMinutes(10)), to.plus(Duration.ofMinutes(10)))
        exchange.binance(T0.minus(Duration.ofMinutes(10)), to.plus(Duration.ofMinutes(10)))
        exchange.fx(T0.minus(Duration.ofHours(1)), to)

        val history = adapter().load(btc(), T0, to)

        val expected = minutes(T0, to)
        assertThat(history.korea.map { it.minuteAt }).containsExactlyElementsOf(expected)
        assertThat(history.foreign.map { it.minuteAt }).containsExactlyElementsOf(expected)
        val first = history.korea.first()
        assertThat(first.open).isEqualByComparingTo(koreaPrice(T0, 0))
        assertThat(first.high).isEqualByComparingTo(koreaPrice(T0, 1))
        assertThat(first.low).isEqualByComparingTo(koreaPrice(T0, 2))
        assertThat(first.close).isEqualByComparingTo(koreaPrice(T0, 3))
        assertThat(history.foreign.last().close).isEqualByComparingTo(foreignPrice(to.minus(Duration.ofMinutes(1)), 3))

        val bithumb = exchange.requests(BITHUMB_PATH)
        assertThat(bithumb).hasSize(8)
        assertThat(bithumb.map { it.requestUrl!!.queryParameter("market") }.toSet()).containsExactly("KRW-BTC")
        assertThat(bithumb.first().requestUrl!!.queryParameter("to")).isEqualTo(kst(to))
        assertThat(bithumb[1].requestUrl!!.queryParameter("to")).isEqualTo(kst(to.minus(Duration.ofMinutes(200))))

        val binance = exchange.requests(BINANCE_PATH)
        assertThat(binance).hasSize(2)
        assertThat(binance.first().requestUrl!!.queryParameter("symbol")).isEqualTo("BTCUSDT")
        assertThat(binance.first().requestUrl!!.queryParameter("startTime")).isEqualTo(T0.toEpochMilli().toString())
        assertThat(binance.first().requestUrl!!.queryParameter("endTime")).isEqualTo((to.toEpochMilli() - 1).toString())
        assertThat(binance[1].requestUrl!!.queryParameter("startTime"))
            .isEqualTo(T0.plus(Duration.ofMinutes(1500)).toEpochMilli().toString())
    }

    @Test
    fun `환율은 3일 조각으로 받고 공백 앞 30분부터 담으며 키는 헤더로만 보낸다`() {
        val to = T0.plus(Duration.ofDays(7))
        exchange.fx(T0.minus(Duration.ofHours(2)), to.plus(Duration.ofHours(1)), stepMinutes = 15)
        // 빗썸 이력이 구간 시작까지 이어져야 원천 예외가 나지 않는다(구간 첫 분 하나면 첫 페이지에서 끝난다)
        exchange.bithumb(T0, T0.plus(Duration.ofMinutes(1)))

        val history = adapter().load(btc(), T0, to)

        val fxRequests = exchange.requests(TD_PATH)
        assertThat(fxRequests).hasSize(3)
        assertThat(fxRequests.map { it.requestUrl!!.queryParameter("start_date") }).containsExactly(
            utc(T0.minus(Duration.ofMinutes(30))),
            utc(T0.plus(Duration.ofDays(3))),
            utc(T0.plus(Duration.ofDays(6))),
        )
        assertThat(fxRequests.map { it.requestUrl!!.queryParameter("end_date") }).containsExactly(
            utc(T0.plus(Duration.ofDays(3))),
            utc(T0.plus(Duration.ofDays(6))),
            utc(to),
        )
        assertThat(fxRequests).allSatisfy {
            assertThat(it.requestUrl!!.queryParameter("symbol")).isEqualTo("USD/KRW")
            assertThat(it.requestUrl!!.queryParameter("interval")).isEqualTo("1min")
            assertThat(it.requestUrl!!.queryParameter("timezone")).isEqualTo("UTC")
            assertThat(it.getHeader("Authorization")).isEqualTo("apikey test-key")
            assertThat(it.requestUrl.toString()).doesNotContain("test-key")
        }
        val points = history.fx.map { it.at }
        assertThat(points).isSorted.doesNotHaveDuplicates()
        assertThat(points.first()).isEqualTo(T0.minus(Duration.ofMinutes(30)))
        assertThat(points).allSatisfy { assertThat(it).isBefore(to) }
        assertThat(points).hasSize((7 * 24 * 4) + 2)
    }

    @Test
    fun `일시 장애 503은 재시도해서 받는다`() {
        exchange.bithumb(T0, T0.plus(Duration.ofMinutes(10)))
        exchange.binance(T0, T0.plus(Duration.ofMinutes(10)))
        exchange.fx(T0.minus(Duration.ofHours(1)), T0.plus(Duration.ofMinutes(10)))
        exchange.failNext(BITHUMB_PATH, 503, 503)

        val history = adapter(maxRetries = 3).load(btc(), T0, T0.plus(Duration.ofMinutes(10)))

        assertThat(history.korea).hasSize(10)
        assertThat(exchange.requests(BITHUMB_PATH)).hasSize(3)
    }

    @Test
    fun `503이 재시도 한도를 넘으면 원천 예외를 던진다`() {
        exchange.bithumb(T0, T0.plus(Duration.ofMinutes(10)))
        exchange.fx(T0.minus(Duration.ofHours(1)), T0.plus(Duration.ofMinutes(10)))
        exchange.failNext(BINANCE_PATH, 503, 503, 503, 503, 503)

        assertThatThrownBy { adapter(maxRetries = 2).load(btc(), T0, T0.plus(Duration.ofMinutes(10))) }
            .isInstanceOf(PremiumSourceHistoryException::class.java)
        assertThat(exchange.requests(BINANCE_PATH)).hasSize(3)
    }

    @Test
    fun `400은 재시도하지 않고 원천 예외를 던진다`() {
        exchange.bithumb(T0, T0.plus(Duration.ofMinutes(10)))
        exchange.fx(T0.minus(Duration.ofHours(1)), T0.plus(Duration.ofMinutes(10)))
        exchange.failNext(BINANCE_PATH, 400)

        assertThatThrownBy { adapter(maxRetries = 3).load(btc(), T0, T0.plus(Duration.ofMinutes(10))) }
            .isInstanceOf(PremiumSourceHistoryException::class.java)
        assertThat(exchange.requests(BINANCE_PATH)).hasSize(1)
    }

    @Test
    fun `빗썸 페이지가 구간 시작에 닿기 전에 비면 받은 만큼 쓰지 않고 원천 예외를 던진다`() {
        // 빗썸은 to 이전에 있는 봉을 최신순으로 주므로, 구간 시작 전에 빈 페이지가 오면 끝까지 받지 못한 것이다(D2-A)
        exchange.bithumb(T0.plus(Duration.ofMinutes(5)), T0.plus(Duration.ofMinutes(10)))
        exchange.binance(T0, T0.plus(Duration.ofMinutes(10)))
        exchange.fx(T0.minus(Duration.ofHours(1)), T0.plus(Duration.ofMinutes(10)))

        assertThatThrownBy { adapter().load(btc(), T0, T0.plus(Duration.ofMinutes(10))) }
            .isInstanceOf(PremiumSourceHistoryException::class.java)
            .hasMessageContaining("bithumb")
    }

    @Test
    fun `바이낸스 페이지가 startTime 보다 진행하지 않으면 받은 만큼 쓰지 않고 원천 예외를 던진다`() {
        exchange.bithumb(T0, T0.plus(Duration.ofMinutes(10)))
        exchange.binance(T0, T0.plus(Duration.ofMinutes(10)))
        exchange.fx(T0.minus(Duration.ofHours(1)), T0.plus(Duration.ofMinutes(10)))
        exchange.binanceStale = true

        assertThatThrownBy { adapter().load(btc(), T0.plus(Duration.ofMinutes(5)), T0.plus(Duration.ofMinutes(10))) }
            .isInstanceOf(PremiumSourceHistoryException::class.java)
            .hasMessageContaining("binance")
    }

    @Test
    fun `환율 API가 오류 상태를 주면 키 없이 원천 예외를 던진다`() {
        exchange.bithumb(T0, T0.plus(Duration.ofMinutes(10)))
        exchange.binance(T0, T0.plus(Duration.ofMinutes(10)))
        exchange.tdError = true

        assertThatThrownBy { adapter().load(btc(), T0, T0.plus(Duration.ofMinutes(10))) }
            .isInstanceOf(PremiumSourceHistoryException::class.java)
            .satisfies({ assertThat(it.toString()).doesNotContain("test-key").doesNotContain("invalid api") })
    }

    @Test
    fun `기본 거래소 쌍과 USD 대 KRW 환율만 지원한다`() {
        val adapter = adapter()
        val upbit = btc().copy(pair = MarketPair(Symbol("BTC"), Exchange.UPBIT, Exchange.BINANCE))
        val reversedFx = btc().copy(fxBase = Currency.KRW, fxQuote = Currency.USD)

        assertThat(adapter.supports(btc())).isTrue()
        assertThat(adapter.supports(upbit)).isFalse()
        assertThat(adapter.supports(reversedFx)).isFalse()
        assertThatThrownBy { adapter.load(upbit, T0, T0.plus(Duration.ofMinutes(1))) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThat(server.requestCount).isZero()
    }

    private fun adapter(maxRetries: Int = 0): PremiumSourceHistoryAdapter {
        val base = URI.create(server.url("/").toString().removeSuffix("/"))
        return PremiumSourceHistoryAdapter(
            PremiumBackfillSourceProperties(
                bithumbBaseUrl = base,
                binanceBaseUrl = base,
                connectTimeout = Duration.ofSeconds(2),
                readTimeout = Duration.ofSeconds(2),
                maxRetries = maxRetries,
                initialBackoff = Duration.ofMillis(1),
                maxBackoff = Duration.ofMillis(5),
                requestPause = Duration.ZERO,
            ),
            ExchangeRateClientProperties(endpoint = base, apiKey = "test-key"),
        )
    }

    private fun btc(): BatchMarket {
        val symbol = Symbol("BTC")
        return BatchMarket(
            MarketPair.default(symbol),
            Quote.coin(symbol, Currency.KRW),
            Quote.coin(symbol, Currency.USD),
            Currency.USD,
            Currency.KRW,
        )
    }

    /** 빗썸·바이낸스·Twelve Data를 한 서버로 흉내 낸다. */
    private class FakeExchanges : Dispatcher() {
        private val bithumb = sortedSetOf<Instant>()
        private val binance = sortedSetOf<Instant>()
        private val fx = sortedMapOf<Instant, BigDecimal>()
        private val failures = ConcurrentHashMap<String, ArrayDeque<Int>>()
        private val recorded = CopyOnWriteArrayList<RecordedRequest>()
        var tdError = false

        /** true 면 바이낸스가 startTime 이전의 오래된 봉만 준다(진행하지 않는 페이지). */
        var binanceStale = false

        fun bithumb(from: Instant, to: Instant) = bithumb.addAll(minutes(from, to))

        fun binance(from: Instant, to: Instant) = binance.addAll(minutes(from, to))

        fun fx(from: Instant, to: Instant, stepMinutes: Long = 1) {
            var at = from
            while (at < to) {
                fx[at] = BigDecimal("1400").add(BigDecimal.valueOf(at.epochSecond % 1000, 2))
                at = at.plus(Duration.ofMinutes(stepMinutes))
            }
        }

        fun failNext(path: String, vararg statuses: Int) {
            failures[path] = ArrayDeque(statuses.toList())
        }

        fun requests(path: String): List<RecordedRequest> = recorded.filter { it.requestUrl!!.encodedPath == path }

        override fun dispatch(request: RecordedRequest): MockResponse {
            recorded += request
            val url = request.requestUrl!!
            failures[url.encodedPath]?.removeFirstOrNull()?.let { return MockResponse().setResponseCode(it).setBody("""{"error":"boom"}""") }
            return when (url.encodedPath) {
                BITHUMB_PATH -> bithumbPage(url.queryParameter("to")!!, url.queryParameter("count")!!.toInt())

                BINANCE_PATH -> binancePage(
                    Instant.ofEpochMilli(url.queryParameter("startTime")!!.toLong()),
                    Instant.ofEpochMilli(url.queryParameter("endTime")!!.toLong()),
                    url.queryParameter("limit")!!.toInt(),
                )

                TD_PATH -> timeSeries(url.queryParameter("start_date"), url.queryParameter("end_date")!!, url.queryParameter("outputsize")!!.toInt())

                else -> MockResponse().setResponseCode(404)
            }
        }

        private fun bithumbPage(to: String, count: Int): MockResponse {
            val cursor = LocalDateTime.parse(to, KST_FORMAT).atZone(KST).toInstant()
            val page = bithumb.headSet(cursor).reversed().take(count)
            val body = page.joinToString(",", "[", "]") { minute ->
                """{"market":"KRW-BTC","candle_date_time_utc":"${LocalDateTime.ofInstant(minute, ZoneOffset.UTC)}",""" +
                    """"opening_price":${koreaPrice(minute, 0)},"high_price":${koreaPrice(minute, 1)},""" +
                    """"low_price":${koreaPrice(minute, 2)},"trade_price":${koreaPrice(minute, 3)}}"""
            }
            return json(body)
        }

        private fun binancePage(start: Instant, end: Instant, limit: Int): MockResponse {
            val page = binance.filter { if (binanceStale) it < start else it >= start && it <= end }.take(limit)
            val body = page.joinToString(",", "[", "]") { minute ->
                val openTime = minute.toEpochMilli()
                """[$openTime,"${foreignPrice(minute, 0)}","${foreignPrice(minute, 1)}","${foreignPrice(minute, 2)}",""" +
                    """"${foreignPrice(minute, 3)}","10.0",${openTime + 59_999},"0",1,"0","0","0"]"""
            }
            return json(body)
        }

        private fun timeSeries(start: String?, end: String, outputSize: Int): MockResponse {
            if (tdError) return json("""{"code":401,"message":"invalid api key test-key","status":"error"}""")
            val endAt = LocalDateTime.parse(end, UTC_FORMAT).toInstant(ZoneOffset.UTC)
            val startAt = start?.let { LocalDateTime.parse(it, UTC_FORMAT).toInstant(ZoneOffset.UTC) } ?: Instant.MIN
            val values = fx.filterKeys { it >= startAt && it <= endAt }.entries.reversed().take(outputSize)
            if (values.isEmpty()) {
                return json("""{"code":400,"message":"No data is available on the specified dates. Try setting different start/end dates.","status":"error"}""")
            }
            val body = values.joinToString(",") { (at, rate) ->
                """{"datetime":"${UTC_FORMAT.format(at.atOffset(ZoneOffset.UTC))}","open":"$rate","high":"$rate","low":"$rate","close":"$rate"}"""
            }
            return json("""{"meta":{"symbol":"USD/KRW","interval":"1min"},"values":[$body],"status":"ok"}""")
        }

        private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)
    }

    companion object {
        private val T0: Instant = Instant.parse("2026-12-10T00:00:00Z")
        private const val BITHUMB_PATH = "/v1/candles/minutes/1"
        private const val BINANCE_PATH = "/fapi/v1/klines"
        private const val TD_PATH = "/time_series"
        private val KST: ZoneId = ZoneId.of("Asia/Seoul")
        private val KST_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        private val UTC_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

        private fun minutes(from: Instant, to: Instant): List<Instant> =
            generateSequence(from) { it.plus(Duration.ofMinutes(1)) }.takeWhile { it < to }.toList()

        private fun koreaPrice(minute: Instant, offset: Int): BigDecimal =
            BigDecimal.valueOf(140_000_000L + (minute.epochSecond / 60 % 1000) * 1000 + offset * 100)

        private fun foreignPrice(minute: Instant, offset: Int): BigDecimal =
            BigDecimal("100000.00").add(BigDecimal.valueOf((minute.epochSecond / 60 % 1000) + offset, 1))

        private fun kst(at: Instant): String = KST_FORMAT.format(at.atZone(KST))

        private fun utc(at: Instant): String = UTC_FORMAT.format(at.atOffset(ZoneOffset.UTC))
    }
}
