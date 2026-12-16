package io.premiumspread.infrastructure.batch.cache

import io.premiumspread.infrastructure.batch.exchange.TickerData
import io.premiumspread.domain.ticker.TickerSnapshot
import io.premiumspread.domain.market.MarketTick
import io.premiumspread.domain.market.TickerTimeSeriesWritePort
import io.premiumspread.infrastructure.common.cache.ticker.TickerCacheReader
import io.premiumspread.infrastructure.common.cache.ticker.TickerCacheWriter
import io.premiumspread.infrastructure.common.cache.CacheReadMetrics
import io.premiumspread.infrastructure.common.cache.CacheReadOutcome
import io.premiumspread.redis.RedisTtl
import io.premiumspread.redis.TickerAggregationTimeUnit
import io.premiumspread.redis.support.TimeSeriesCacheSupport
import io.premiumspread.infrastructure.common.persistence.jdbc.ticker.TickerAggregation
import org.slf4j.LoggerFactory
import org.springframework.dao.DataAccessException
import org.springframework.data.redis.core.ZSetOperations.TypedTuple
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant

@Service
class TickerCacheService(
    private val timeSeriesCache: TimeSeriesCacheSupport,
    private val cacheReader: TickerCacheReader,
    private val cacheWriter: TickerCacheWriter,
    private val metrics: CacheReadMetrics,
) : TickerTimeSeriesWritePort {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 티커 데이터 저장
     */
    fun save(ticker: TickerData) {
        cacheWriter.save(ticker.toDomainSnapshot())
    }

    override fun saveCurrent(tick: MarketTick) {
        save(tick.toTickerData())
    }

    override fun saveSecond(tick: MarketTick, sampledAt: Instant) {
        saveToSecondsWithScore(tick.toTickerData(), sampledAt)
    }

    fun getSnapshot(exchange: String, symbol: String): TickerSnapshot? = cacheReader.get(exchange, symbol)?.toDomain()

    // ========== 초당 데이터 ZSet 저장 ==========

    /**
     * 초당 데이터 ZSet에 저장. 멤버 포맷은 `{epochMs}:{price}`이고 epochMs 는 score 와 같다.
     *
     * 같은 score 교체·TTL·retention 은 [TimeSeriesCacheSupport.add]가 원자적으로 맡는다(premium seconds·집계와 같은 경로).
     * Hash는 건드리지 않음 (Phase 3 freshness 5s TTL 의미 보존).
     */
    fun saveToSecondsWithScore(ticker: TickerData, scoreInstant: Instant) {
        val key = TickerAggregationTimeUnit.SECONDS.keyFor(ticker.exchange, ticker.symbol, ticker.currency)
        val member = "${scoreInstant.toEpochMilli()}:${ticker.price.toPlainString()}"

        timeSeriesCache.add(key, member, scoreInstant, RedisTtl.SECONDS_DATA)

        log.debug("Saved ticker to seconds ZSet (member={}): {}", member, key)
    }

    /**
     * 초당 데이터 조회 (시간 범위). member 가 하나라도 `{epochMs}:{price}`가 아니면 범위 전체를 corrupt 로 본다.
     */
    fun getSecondsData(
        exchange: String,
        symbol: String,
        currency: String,
        from: Instant,
        to: Instant,
    ): List<Pair<Instant, BigDecimal>> {
        val key = TickerAggregationTimeUnit.SECONDS.keyFor(exchange, symbol, currency)
        val entries = readTimeSeries(key, SECONDS_CACHE_NAME, from, to)
        return when {
            entries == null -> emptyList()

            entries.isEmpty() -> emptyList<Pair<Instant, BigDecimal>>().also {
                metrics.record(SECONDS_CACHE_NAME, CacheReadOutcome.MISS)
            }

            else -> when (val parsed = parseTickerSeconds(entries, timeSeriesCache::extractTimestamp)) {
                TickerSecondsParseResult.Corrupt -> corruptSeconds(key)

                is TickerSecondsParseResult.Valid -> parsed.entries.also {
                    metrics.record(SECONDS_CACHE_NAME, CacheReadOutcome.HIT)
                }
            }
        }
    }

    // ========== 집계 데이터 저장/조회 ==========

    /**
     * 집계 데이터 ZSet에 저장
     */
    fun saveAggregation(
        timeUnit: TickerAggregationTimeUnit,
        exchange: String,
        symbol: String,
        currency: String,
        timestamp: Instant,
        agg: TickerAggregation,
    ) {
        val key = timeUnit.keyFor(exchange, symbol, currency)
        val value = "${agg.high}:${agg.low}:${agg.open}:${agg.close}:${agg.avg}:${agg.count}"

        timeSeriesCache.add(key, value, timestamp, timeUnit.ttl)

        log.debug("Saved ticker aggregation to {}: {}:{}:{} at {}", timeUnit, exchange, symbol, currency, timestamp)
    }

    /**
     * 집계 데이터 조회
     */
    fun getAggregationData(
        timeUnit: TickerAggregationTimeUnit,
        exchange: String,
        symbol: String,
        currency: String,
        from: Instant,
        to: Instant,
    ): List<Pair<Instant, TickerAggregation>> {
        val key = timeUnit.keyFor(exchange, symbol, currency)
        val entries = readTimeSeries(key, AGGREGATION_CACHE_NAME, from, to) ?: return emptyList()
        if (entries.isEmpty()) {
            metrics.record(AGGREGATION_CACHE_NAME, CacheReadOutcome.MISS)
            return emptyList()
        }
        val parsed = entries.map { entry ->
            parseAggregation(exchange, symbol, currency, entry) ?: return corruptAggregation(key)
        }
        metrics.record(AGGREGATION_CACHE_NAME, CacheReadOutcome.HIT)
        return parsed
    }

    // Nullable parsing keeps malformed legacy cache payloads outside the domain model.
    @Suppress("ReturnCount")
    private fun parseAggregation(
        exchange: String,
        symbol: String,
        currency: String,
        entry: TypedTuple<String>,
    ): Pair<Instant, TickerAggregation>? {
        val parts = entry.value?.split(":") ?: return null
        if (parts.size < 6) return null
        val timestamp = timeSeriesCache.extractTimestamp(entry) ?: return null
        return timestamp to TickerAggregation(
            exchange = exchange,
            symbol = symbol,
            currency = currency,
            high = parts[0].toBigDecimalOrNull() ?: return null,
            low = parts[1].toBigDecimalOrNull() ?: return null,
            open = parts[2].toBigDecimalOrNull() ?: return null,
            close = parts[3].toBigDecimalOrNull() ?: return null,
            avg = parts[4].toBigDecimalOrNull() ?: return null,
            count = parts[5].toIntOrNull() ?: return null,
        )
    }

    private fun readTimeSeries(
        key: String,
        cacheName: String,
        from: Instant,
        to: Instant,
    ): List<TypedTuple<String>>? = try {
        timeSeriesCache.rangeByTime(key, from, to)
    } catch (exception: DataAccessException) {
        log.warn("Ticker time-series cache read failed: {}", key, exception)
        metrics.record(cacheName, CacheReadOutcome.ERROR)
        null
    }

    private fun corruptSeconds(key: String): List<Pair<Instant, BigDecimal>> {
        log.warn("Corrupt ticker seconds cache entry: {}", key)
        metrics.record(SECONDS_CACHE_NAME, CacheReadOutcome.CORRUPT)
        return emptyList()
    }

    private fun corruptAggregation(key: String): List<Pair<Instant, TickerAggregation>> {
        log.warn("Corrupt ticker aggregation cache entry: {}", key)
        metrics.record(AGGREGATION_CACHE_NAME, CacheReadOutcome.CORRUPT)
        return emptyList()
    }

    // ========== 집계 유틸리티 ==========

    /**
     * 초당 데이터를 집계
     */
    fun aggregateSecondsData(exchange: String, symbol: String, currency: String, from: Instant, to: Instant): TickerAggregation? {
        val data = getSecondsData(exchange, symbol, currency, from, to)
        if (data.isEmpty()) return null

        val prices = data.map { it.second }

        return TickerAggregation(
            exchange = exchange,
            symbol = symbol,
            currency = currency,
            high = prices.maxOf { it },
            low = prices.minOf { it },
            open = prices.first(),
            close = prices.last(),
            avg = prices.fold(BigDecimal.ZERO) { acc, v -> acc + v }
                .divide(prices.size.toBigDecimal(), 4, RoundingMode.HALF_UP),
            count = prices.size,
        )
    }

    /**
     * 집계 데이터를 재집계
     */
    fun aggregateData(
        timeUnit: TickerAggregationTimeUnit,
        exchange: String,
        symbol: String,
        currency: String,
        from: Instant,
        to: Instant,
    ): TickerAggregation? {
        val data = getAggregationData(timeUnit, exchange, symbol, currency, from, to)
        if (data.isEmpty()) return null

        val aggs = data.map { it.second }
        val totalCount = aggs.sumOf { it.count }

        return TickerAggregation(
            exchange = exchange,
            symbol = symbol,
            currency = currency,
            high = aggs.maxOf { it.high },
            low = aggs.minOf { it.low },
            open = aggs.first().open,
            close = aggs.last().close,
            avg = aggs.fold(BigDecimal.ZERO) { acc, a -> acc + a.avg * a.count.toBigDecimal() }
                .divide(totalCount.toBigDecimal(), 4, RoundingMode.HALF_UP),
            count = totalCount,
        )
    }

    private companion object {
        const val SECONDS_CACHE_NAME = "ticker_seconds"
        const val AGGREGATION_CACHE_NAME = "ticker_aggregation"
    }

    private fun MarketTick.toTickerData(): TickerData = TickerData(
        exchange = exchange.name,
        symbol = quote.baseSymbolOrNull()?.code
            ?: error("Ticker time-series requires a symbol quote: $quote"),
        currency = quote.currency.code,
        price = price,
        volume = null,
        timestamp = observedAt,
    )
}

internal sealed interface TickerSecondsParseResult {
    data object Corrupt : TickerSecondsParseResult

    data class Valid(val entries: List<Pair<Instant, BigDecimal>>) : TickerSecondsParseResult
}

internal fun parseTickerSeconds(
    entries: List<TypedTuple<String>>,
    extractTimestamp: (TypedTuple<String>) -> Instant?,
): TickerSecondsParseResult {
    val parsed = entries.map { entry ->
        parseTickerSecondsEntry(entry, extractTimestamp) ?: return TickerSecondsParseResult.Corrupt
    }
    return TickerSecondsParseResult.Valid(parsed)
}

/** member 하나를 `(관측 시각, 가격)`으로 읽는다. 형식이 틀리거나 epoch 가 score 와 다르면 null. */
private fun parseTickerSecondsEntry(
    entry: TypedTuple<String>,
    extractTimestamp: (TypedTuple<String>) -> Instant?,
): Pair<Instant, BigDecimal>? {
    val parts = entry.value?.split(":")?.takeIf { it.size == TICKER_SECONDS_MEMBER_SEGMENTS } ?: return null
    val memberEpochMs = parts[0].toLongOrNull()
    val price = parts[1].toBigDecimalOrNull()
    val timestamp = extractTimestamp(entry)
    // timestamp 는 score 를 정수로 자른 값이라 소수 score 를 놓친다. 원래 score 와 비교한다.
    val epochMatchesScore = memberEpochMs != null && memberEpochMs.toDouble() == entry.score
    return if (price != null && timestamp != null && epochMatchesScore) timestamp to price else null
}

/** `{epochMs}:{price}` — 옛 `{price}` 단독 member 는 #221 에서 읽기 분기를 지웠다. */
private const val TICKER_SECONDS_MEMBER_SEGMENTS = 2
