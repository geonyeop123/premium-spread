package io.premiumspread.infrastructure.batch.cache

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.premiumspread.domain.market.MarketTick
import io.premiumspread.domain.ticker.Currency
import io.premiumspread.domain.ticker.Exchange
import io.premiumspread.domain.ticker.Quote
import io.premiumspread.domain.ticker.Symbol
import io.premiumspread.infrastructure.batch.exchange.TickerData
import io.premiumspread.infrastructure.common.cache.CacheReadMetrics
import io.premiumspread.infrastructure.common.cache.CacheReadOutcome
import io.premiumspread.infrastructure.common.cache.ticker.CachedTicker
import io.premiumspread.infrastructure.common.cache.ticker.TickerCacheReader
import io.premiumspread.infrastructure.common.cache.ticker.TickerCacheWriter
import io.premiumspread.infrastructure.common.persistence.jdbc.ticker.TickerAggregation
import io.premiumspread.redis.RedisTtl
import io.premiumspread.redis.TickerAggregationTimeUnit
import io.premiumspread.redis.support.TimeSeriesCacheSupport
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.dao.DataAccessResourceFailureException
import org.springframework.data.redis.core.ZSetOperations.TypedTuple
import java.math.BigDecimal
import java.time.Instant

class TickerCacheServiceBranchTest {
    private val now = Instant.parse("2026-07-15T00:05:00Z")
    private val from = now.minusSeconds(10)
    private val to = now

    @Test
    fun `current cache facade saves and reads snapshots through the cached ticker conversion`() {
        val reader = mockk<TickerCacheReader>()
        val writer = mockk<TickerCacheWriter>(relaxed = true)
        val service = service(reader = reader, writer = writer)
        val first = ticker("100", from)
        val cached = CachedTicker("BITHUMB", "BTC", "KRW", BigDecimal("120"), BigDecimal("2"), now)
        every { reader.get("BITHUMB", "BTC") } returns cached andThen null

        service.save(first)
        val snapshot = service.getSnapshot("BITHUMB", "BTC")
        val missing = service.getSnapshot("BITHUMB", "BTC")

        verify(exactly = 1) { writer.save(first.toDomainSnapshot()) }
        assertThat(snapshot).isEqualTo(cached.toDomain())
        assertThat(missing).isNull()
    }

    @Test
    fun `market tick current and second writes preserve domain fields and sampled score`() {
        val timeSeries = mockk<TimeSeriesCacheSupport>(relaxed = true)
        val writer = mockk<TickerCacheWriter>(relaxed = true)
        val service = service(timeSeries = timeSeries, writer = writer)
        val tick = MarketTick(
            exchange = Exchange.BITHUMB,
            quote = Quote.coin(Symbol("BTC"), Currency.KRW),
            price = BigDecimal("123.45"),
            observedAt = from,
        )

        service.saveCurrent(tick)
        service.saveSecond(tick, now)

        verify {
            writer.save(
                match { snapshot ->
                snapshot.exchange == "BITHUMB" &&
                    snapshot.symbol == "BTC" &&
                    snapshot.currency == "KRW" &&
                    snapshot.price.compareTo(BigDecimal("123.45")) == 0 &&
                    snapshot.observedAt == from
            },
            )
        }
        verify(exactly = 1) {
            timeSeries.add("ticker:seconds:bithumb:btc:krw", "${now.toEpochMilli()}:123.45", now, RedisTtl.SECONDS_DATA)
        }
    }

    @Test
    fun `seconds writes go through the atomic time-series add so a repeated score keeps one member`() {
        // 같은 score 교체·TTL·retention 은 TimeSeriesCacheSupport.add 의 Lua 한 번이 맡는다(실제 Redis 검증:
        // TimeSeriesCacheSupportIntegrationTest). 여기서는 seconds 쓰기가 그 경로만 타고 ZSet 을 직접 건드리지 않는지 본다.
        val timeSeries = mockk<TimeSeriesCacheSupport>(relaxed = true)
        val service = service(timeSeries = timeSeries)

        service.saveToSecondsWithScore(ticker("123.4500", from), now)
        service.saveToSecondsWithScore(ticker("124.0000", to), now)

        verify(exactly = 1) {
            timeSeries.add("ticker:seconds:bithumb:btc:krw", "${now.toEpochMilli()}:123.4500", now, RedisTtl.SECONDS_DATA)
        }
        verify(exactly = 1) {
            timeSeries.add("ticker:seconds:bithumb:btc:krw", "${now.toEpochMilli()}:124.0000", now, RedisTtl.SECONDS_DATA)
        }
    }

    @Test
    fun `seconds read parses epoch members and records one hit`() {
        val timeSeries = mockk<TimeSeriesCacheSupport>()
        val metrics = mockk<CacheReadMetrics>(relaxed = true)
        val first = tuple("${from.toEpochMilli()}:123.45", from)
        val second = tuple("${to.toEpochMilli()}:125.00", to)
        every { timeSeries.rangeByTime("ticker:seconds:bithumb:btc:krw", from, to) } returns listOf(first, second)
        every { timeSeries.extractTimestamp(first) } returns from
        every { timeSeries.extractTimestamp(second) } returns to

        val result = service(timeSeries = timeSeries, metrics = metrics)
            .getSecondsData("BITHUMB", "BTC", "KRW", from, to)

        assertThat(result).containsExactly(from to BigDecimal("123.45"), to to BigDecimal("125.00"))
        verify(exactly = 1) { metrics.record("ticker_seconds", CacheReadOutcome.HIT) }
    }

    @Test
    fun `seconds read treats a price-only or mismatched member as corrupt for the whole range`() {
        val valid = tuple("${from.toEpochMilli()}:123.45", from)
        val malformed = listOf(
            "125.00",
            "abc:125.00",
            "${to.toEpochMilli() + 1}:125.00",
            "${to.toEpochMilli()}:not-a-price",
            "${to.toEpochMilli()}:125.00:extra",
        )

        malformed.forEach { member ->
            val timeSeries = mockk<TimeSeriesCacheSupport>()
            val metrics = mockk<CacheReadMetrics>(relaxed = true)
            val bad = tuple(member, to)
            every { timeSeries.rangeByTime(any(), from, to) } returns listOf(valid, bad)
            every { timeSeries.extractTimestamp(valid) } returns from
            every { timeSeries.extractTimestamp(bad) } returns to

            val result = service(timeSeries = timeSeries, metrics = metrics)
                .getSecondsData("BITHUMB", "BTC", "KRW", from, to)

            assertThat(result).describedAs(member).isEmpty()
            verify(exactly = 1) { metrics.record("ticker_seconds", CacheReadOutcome.CORRUPT) }
            verify(exactly = 0) { metrics.record("ticker_seconds", CacheReadOutcome.HIT) }
        }
    }

    @Test
    fun `ticker time-series keys keep quotes apart for the same exchange and symbol`() {
        val timeSeries = mockk<TimeSeriesCacheSupport>(relaxed = true)
        every { timeSeries.rangeByTime(any(), any(), any()) } returns emptyList()
        val service = service(timeSeries = timeSeries)

        service.getSecondsData("BINANCE", "BTC", "USDT", from, to)
        service.getAggregationData(TickerAggregationTimeUnit.MINUTES, "BINANCE", "BTC", "USDC", from, to)
        service.saveAggregation(TickerAggregationTimeUnit.MINUTES, "BINANCE", "BTC", "USDT", now, aggregation("2", 1))

        verify { timeSeries.rangeByTime("ticker:seconds:binance:btc:usdt", from, to) }
        verify { timeSeries.rangeByTime("ticker:minutes:binance:btc:usdc", from, to) }
        verify { timeSeries.add("ticker:minutes:binance:btc:usdt", any(), now, RedisTtl.MINUTES_DATA) }
        verify(exactly = 0) { timeSeries.rangeByTime("ticker:minutes:binance:btc:usdt", any(), any()) }
    }

    @Test
    fun `seconds miss corrupt and redis error report distinct metrics`() {
        val timeSeries = mockk<TimeSeriesCacheSupport>()
        val metrics = mockk<CacheReadMetrics>(relaxed = true)
        val corrupt = tuple("bad-price", from)
        every { timeSeries.rangeByTime(any(), from, to) } returns emptyList() andThen listOf(corrupt) andThenThrows
            DataAccessResourceFailureException("redis down")
        val service = service(timeSeries = timeSeries, metrics = metrics)

        assertThat(service.getSecondsData("BITHUMB", "BTC", "KRW", from, to)).isEmpty()
        assertThat(service.getSecondsData("BITHUMB", "BTC", "KRW", from, to)).isEmpty()
        assertThat(service.getSecondsData("BITHUMB", "BTC", "KRW", from, to)).isEmpty()

        verify { metrics.record("ticker_seconds", CacheReadOutcome.MISS) }
        verify { metrics.record("ticker_seconds", CacheReadOutcome.CORRUPT) }
        verify { metrics.record("ticker_seconds", CacheReadOutcome.ERROR) }
        verify(exactly = 0) { metrics.record("ticker_seconds", CacheReadOutcome.HIT) }
    }

    @Test
    fun `ticker seconds parser rejects missing member and timestamp atomically`() {
        val missingMember = mockk<TypedTuple<String>>()
        val missingTimestamp = tuple("${from.toEpochMilli()}:123", from)
        every { missingMember.value } returns null

        assertThat(parseTickerSeconds(listOf(missingMember)) { from })
            .isEqualTo(TickerSecondsParseResult.Corrupt)
        assertThat(parseTickerSeconds(listOf(missingTimestamp)) { null })
            .isEqualTo(TickerSecondsParseResult.Corrupt)
    }

    @Test
    fun `aggregation save serializes exact payload key timestamp and ttl`() {
        val timeSeries = mockk<TimeSeriesCacheSupport>(relaxed = true)
        val service = service(timeSeries = timeSeries)
        val aggregation = aggregation("2", 3)

        service.saveAggregation(TickerAggregationTimeUnit.HOURS, "BITHUMB", "BTC", "KRW", now, aggregation)

        verify {
            timeSeries.add(
                "ticker:hours:bithumb:btc:krw",
                "2:2:2:2:2:3",
                now,
                RedisTtl.HOURS_DATA,
            )
        }
    }

    @Test
    fun `aggregation read parses payload and records hit`() {
        val timeSeries = mockk<TimeSeriesCacheSupport>()
        val metrics = mockk<CacheReadMetrics>(relaxed = true)
        val entry = tuple("5:1:2:4:3:7", from)
        every { timeSeries.rangeByTime("ticker:minutes:bithumb:btc:krw", from, to) } returns listOf(entry)
        every { timeSeries.extractTimestamp(entry) } returns from

        val result = service(timeSeries = timeSeries, metrics = metrics).getAggregationData(
            TickerAggregationTimeUnit.MINUTES,
            "BITHUMB",
            "BTC",
            "KRW",
            from,
            to,
        )

        assertThat(result.single().first).isEqualTo(from)
        assertThat(result.single().second).isEqualTo(
            TickerAggregation(
                "BITHUMB",
                "BTC",
                "KRW",
                BigDecimal("5"),
                BigDecimal("1"),
                BigDecimal("2"),
                BigDecimal("4"),
                BigDecimal("3"),
                7,
            ),
        )
        verify { metrics.record("ticker_aggregation", CacheReadOutcome.HIT) }
    }

    @Test
    fun `aggregation miss corrupt and redis error report distinct metrics`() {
        val timeSeries = mockk<TimeSeriesCacheSupport>()
        val metrics = mockk<CacheReadMetrics>(relaxed = true)
        val corrupt = tuple("5:1:broken:4:3:7", from)
        every { timeSeries.rangeByTime(any(), from, to) } returns emptyList() andThen listOf(corrupt) andThenThrows
            DataAccessResourceFailureException("redis down")
        every { timeSeries.extractTimestamp(corrupt) } returns from
        val service = service(timeSeries = timeSeries, metrics = metrics)

        repeat(3) {
            assertThat(
                service.getAggregationData(
                    TickerAggregationTimeUnit.MINUTES,
                    "BITHUMB",
                    "BTC",
                    "KRW",
                    from,
                    to,
                ),
            ).isEmpty()
        }

        verify { metrics.record("ticker_aggregation", CacheReadOutcome.MISS) }
        verify { metrics.record("ticker_aggregation", CacheReadOutcome.CORRUPT) }
        verify { metrics.record("ticker_aggregation", CacheReadOutcome.ERROR) }
        verify(exactly = 0) { metrics.record("ticker_aggregation", CacheReadOutcome.HIT) }
    }

    @Test
    fun `seconds aggregation returns ohlc average count and null for empty data`() {
        val timeSeries = mockk<TimeSeriesCacheSupport>()
        val entries = listOf(
            tuple("${from.toEpochMilli()}:3", from),
            tuple("${from.plusSeconds(1).toEpochMilli()}:1", from.plusSeconds(1)),
            tuple("${to.toEpochMilli()}:2", to),
        )
        every { timeSeries.rangeByTime(any(), from, to) } returns entries andThen emptyList()
        entries.forEach { entry -> every { timeSeries.extractTimestamp(entry) } returns scoreInstant(entry) }
        val service = service(timeSeries = timeSeries)

        val result = service.aggregateSecondsData("BITHUMB", "BTC", "KRW", from, to)

        assertThat(result?.high).isEqualByComparingTo("3")
        assertThat(result?.low).isEqualByComparingTo("1")
        assertThat(result?.open).isEqualByComparingTo("3")
        assertThat(result?.close).isEqualByComparingTo("2")
        assertThat(result?.avg).isEqualByComparingTo("2.0000")
        assertThat(result?.count).isEqualTo(3)
        assertThat(service.aggregateSecondsData("BITHUMB", "BTC", "KRW", from, to)).isNull()
    }

    @Test
    fun `aggregation of aggregations uses weighted average and returns null for empty data`() {
        val timeSeries = mockk<TimeSeriesCacheSupport>()
        val first = tuple("5:1:2:4:1:2", from)
        val second = tuple("6:0:4:3:4:1", to)
        every { timeSeries.rangeByTime(any(), from, to) } returns listOf(first, second) andThen emptyList()
        every { timeSeries.extractTimestamp(first) } returns from
        every { timeSeries.extractTimestamp(second) } returns to
        val service = service(timeSeries = timeSeries)

        val result = service.aggregateData(TickerAggregationTimeUnit.HOURS, "BITHUMB", "BTC", "KRW", from, to)

        assertThat(result?.high).isEqualByComparingTo("6")
        assertThat(result?.low).isEqualByComparingTo("0")
        assertThat(result?.open).isEqualByComparingTo("2")
        assertThat(result?.close).isEqualByComparingTo("3")
        assertThat(result?.avg).isEqualByComparingTo("2.0000")
        assertThat(result?.count).isEqualTo(3)
        assertThat(service.aggregateData(TickerAggregationTimeUnit.HOURS, "BITHUMB", "BTC", "KRW", from, to)).isNull()
    }

    private fun service(
        timeSeries: TimeSeriesCacheSupport = mockk(relaxed = true),
        reader: TickerCacheReader = mockk(relaxed = true),
        writer: TickerCacheWriter = mockk(relaxed = true),
        metrics: CacheReadMetrics = mockk(relaxed = true),
    ) = TickerCacheService(timeSeries, reader, writer, metrics)

    private fun ticker(price: String, timestamp: Instant) = TickerData(
        exchange = "BITHUMB",
        symbol = "BTC",
        currency = "KRW",
        price = BigDecimal(price),
        volume = BigDecimal("2"),
        timestamp = timestamp,
    )

    private fun aggregation(avg: String, count: Int) = TickerAggregation(
        exchange = "BITHUMB",
        symbol = "BTC",
        currency = "KRW",
        high = BigDecimal(avg),
        low = BigDecimal(avg),
        open = BigDecimal(avg),
        close = BigDecimal(avg),
        avg = BigDecimal(avg),
        count = count,
    )

    private fun tuple(value: String, timestamp: Instant): TypedTuple<String> = mockk<TypedTuple<String>>().also { tuple ->
        every { tuple.value } returns value
        every { tuple.score } returns timestamp.toEpochMilli().toDouble()
    }

    private fun scoreInstant(entry: TypedTuple<String>) = Instant.ofEpochMilli(entry.score!!.toLong())
}
