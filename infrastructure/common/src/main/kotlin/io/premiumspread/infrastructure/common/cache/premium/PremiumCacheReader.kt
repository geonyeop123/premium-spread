package io.premiumspread.infrastructure.common.cache.premium

import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.premium.PremiumSnapshot
import io.premiumspread.domain.ticker.Exchange
import io.premiumspread.domain.ticker.Symbol
import io.premiumspread.infrastructure.common.cache.CacheReadMetrics
import io.premiumspread.infrastructure.common.cache.CacheReadOutcome
import io.premiumspread.infrastructure.common.cache.hasSupportedVersion
import io.premiumspread.infrastructure.common.cache.shortenTtl
import io.premiumspread.redis.RedisKeyGenerator
import io.premiumspread.redis.RedisTtl
import org.slf4j.LoggerFactory
import org.springframework.dao.DataAccessException
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.time.Instant

data class CachedPremium(
    val symbol: String,
    val premiumRate: BigDecimal,
    val koreaPrice: BigDecimal,
    val foreignPrice: BigDecimal,
    val foreignPriceInKrw: BigDecimal,
    val fxRate: BigDecimal,
    val observedAt: Instant,
    val pair: MarketPair,
    val fxSource: Exchange,
    val fxObservedAt: Instant,
) {
    fun toDomain(): PremiumSnapshot = PremiumSnapshot(
        pair = pair,
        premiumRate = premiumRate,
        koreaPrice = koreaPrice,
        foreignPrice = foreignPrice,
        foreignPriceInKrw = foreignPriceInKrw,
        fxRate = fxRate,
        observedAt = observedAt,
        fxSource = fxSource,
        fxObservedAt = fxObservedAt,
    )
}

private fun MarketPair.v2Key(): String = RedisKeyGenerator.premiumV2Key(
    koreaExchange.name,
    foreignExchange.name,
    symbol.code,
)

@Component
class PremiumCacheReader(private val redisTemplate: StringRedisTemplate, private val metrics: CacheReadMetrics) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * v2를 우선 조회하며, default pair에 한해서만 symbol-only legacy key를 fallback한다.
     * 한 번의 읽기는 결과 하나만 기록한다: HIT·LEGACY_HIT·CORRUPT·MISS·ERROR 중 하나.
     */
    fun get(pair: MarketPair): CachedPremium? {
        val selected = selectPayload(pair) ?: return null
        val payload = parseSafely(selected.value, pair, selected.allowUnversionedLegacy, selected.key)
        metrics.record(CACHE_NAME, selected.outcomeFor(payload))
        return payload
    }

    private fun selectPayload(pair: MarketPair): CacheSelection<Map<String, String>>? {
        val v2Key = pair.v2Key()
        return when (val read = readHash(v2Key)) {
            is RedisRead.Found -> CacheSelection(v2Key, read.value, CacheReadOutcome.HIT)
            RedisRead.Failed -> null
            RedisRead.Missing -> selectLegacyPayload(pair)
        }
    }

    private fun selectLegacyPayload(pair: MarketPair): CacheSelection<Map<String, String>>? {
        if (pair != MarketPair.default(pair.symbol)) return miss()

        val legacyKey = RedisKeyGenerator.premiumKey(pair.symbol.code)
        return when (val read = readHash(legacyKey)) {
            is RedisRead.Found -> {
                redisTemplate.shortenTtl(legacyKey, RedisTtl.PREMIUM_LEGACY_READ_WINDOW)
                CacheSelection(legacyKey, read.value, CacheReadOutcome.LEGACY_HIT, allowUnversionedLegacy = true)
            }

            RedisRead.Failed -> null

            RedisRead.Missing -> miss()
        }
    }

    private fun miss(): CacheSelection<Map<String, String>>? {
        metrics.record(CACHE_NAME, CacheReadOutcome.MISS)
        return null
    }

    private fun readHash(key: String): RedisRead<Map<String, String>> = try {
        redisTemplate.opsForHash<String, String>().entries(key)
            .takeUnless(Map<String, String>::isEmpty)
            ?.let { hash -> RedisRead.Found(hash) }
            ?: RedisRead.Missing
    } catch (exception: DataAccessException) {
        recordReadError(CACHE_NAME, key, exception)
        RedisRead.Failed
    }

    private fun parseSafely(
        hash: Map<String, String>,
        requestedPair: MarketPair,
        allowUnversionedLegacy: Boolean,
        key: String,
    ): CachedPremium? = runCatching { parse(hash, requestedPair, allowUnversionedLegacy) }
        .onFailure { log.warn("Corrupt premium cache payload: {}", key, it) }
        .getOrNull()

    // Cache payload validation is intentionally fail-fast at every required field boundary.
    @Suppress("ReturnCount")
    private fun parse(
        hash: Map<String, String>,
        requestedPair: MarketPair,
        allowUnversionedLegacy: Boolean,
    ): CachedPremium? {
        if (!hash.hasSupportedVersion(allowUnversionedLegacy)) return null
        val symbol = hash["symbol"] ?: return null
        val observedAt = hash["observed_at"]?.toLongOrNull()?.let(Instant::ofEpochMilli) ?: return null
        // v2 payload 는 pair·FX 출처 metadata 4개를 모두 가져야 한다. default pair·FX_PROVIDER 합성은
        // schema_version 없는 legacy payload(legacy key `premium:{symbol}` = 정의상 default pair)에만 한다.
        val unversionedLegacy = hash["schema_version"] == null
        if (!unversionedLegacy && !METADATA_KEYS.all(hash::containsKey)) return null

        val pair = if (unversionedLegacy) {
            MarketPair.default(Symbol(symbol))
        } else {
            MarketPair(
                symbol = Symbol(symbol),
                koreaExchange = Exchange.valueOf(hash.getValue("korea_exchange")),
                foreignExchange = Exchange.valueOf(hash.getValue("foreign_exchange")),
            )
        }
        if (pair != requestedPair) return null

        return CachedPremium(
            symbol = symbol,
            premiumRate = hash["rate"]?.toBigDecimalOrNull() ?: return null,
            koreaPrice = hash["korea_price"]?.toBigDecimalOrNull() ?: return null,
            foreignPrice = hash["foreign_price"]?.toBigDecimalOrNull() ?: return null,
            foreignPriceInKrw = hash["foreign_price_krw"]?.toBigDecimalOrNull() ?: return null,
            fxRate = hash["fx_rate"]?.toBigDecimalOrNull() ?: return null,
            observedAt = observedAt,
            pair = pair,
            fxSource = if (unversionedLegacy) Exchange.FX_PROVIDER else Exchange.valueOf(hash.getValue("fx_source")),
            fxObservedAt = if (unversionedLegacy) {
                observedAt
            } else {
                hash.getValue("fx_observed_at").toLongOrNull()?.let(Instant::ofEpochMilli) ?: return null
            },
        )
    }

    private fun recordReadError(cacheName: String, key: String, exception: DataAccessException) {
        log.warn("Premium cache read failed: cache={}, key={}", cacheName, key, exception)
        metrics.record(cacheName, CacheReadOutcome.ERROR)
    }

    private data class CacheSelection<T>(
        val key: String,
        val value: T,
        val hitOutcome: CacheReadOutcome,
        val allowUnversionedLegacy: Boolean = false,
    ) {
        fun outcomeFor(payload: CachedPremium?): CacheReadOutcome =
            if (payload == null) CacheReadOutcome.CORRUPT else hitOutcome
    }

    private sealed interface RedisRead<out T> {
        data class Found<T>(val value: T) : RedisRead<T>

        data object Missing : RedisRead<Nothing>

        data object Failed : RedisRead<Nothing>
    }

    private companion object {
        const val CACHE_NAME = "premium"
        val METADATA_KEYS = setOf("korea_exchange", "foreign_exchange", "fx_source", "fx_observed_at")
    }
}
