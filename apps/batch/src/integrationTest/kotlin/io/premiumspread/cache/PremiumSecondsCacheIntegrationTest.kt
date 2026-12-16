package io.premiumspread.cache

import io.micrometer.core.instrument.MeterRegistry
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.premium.PremiumSnapshot
import io.premiumspread.domain.ticker.Symbol
import io.premiumspread.infrastructure.batch.cache.PremiumCacheService
import io.premiumspread.redis.RedisKeyGenerator
import io.premiumspread.support.BatchIntegrationTestBase
import io.premiumspread.support.FixedClockTestConfig
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Import
import java.math.BigDecimal
import java.time.Instant

/** 이슈 #214: premium seconds member 가 관측 epoch 를 담아 같은 값의 재관측을 따로 남기는지 실제 Redis 로 확인한다. */
@Import(FixedClockTestConfig::class)
class PremiumSecondsCacheIntegrationTest : BatchIntegrationTestBase() {

    @Autowired
    lateinit var service: PremiumCacheService

    @Autowired
    lateinit var meterRegistry: MeterRegistry

    private val pair = MarketPair.default(Symbol("BTC"))
    private val key = RedisKeyGenerator.premiumV2SecondsKey("BITHUMB", "BINANCE", "BTC")
    private val t0 = Instant.parse("2026-05-12T00:00:00Z")
    private val t1 = t0.plusSeconds(1)
    private val t2 = t0.plusSeconds(2)

    @Test
    fun `same rate observed again at a later time keeps every second and minute bar counts it`() {
        service.saveSecond(snapshot("1.25", t0))
        service.saveSecond(snapshot("1.30", t1))
        service.saveSecond(snapshot("1.25", t2))

        val seconds = service.getSecondsDataFull(pair, t0, t2.plusSeconds(1))
        assertThat(seconds.map { it.timestamp }).containsExactly(t0, t1, t2)
        assertThat(seconds.map { it.rate }).containsExactly(BigDecimal("1.25"), BigDecimal("1.30"), BigDecimal("1.25"))

        val bar = service.aggregateSecondsData(pair, t0, t2.plusSeconds(1))
        assertThat(bar?.open).isEqualByComparingTo("1.25")
        assertThat(bar?.close).isEqualByComparingTo("1.25")
        assertThat(bar?.count).isEqualTo(3)
        assertThat(bar?.avg).isEqualByComparingTo("1.2667")
    }

    @Test
    fun `an old four segment member in range makes the whole read corrupt`() {
        redisTemplate.opsForZSet().add(key, "1.10:100:90:1400", t0.toEpochMilli().toDouble())
        redisTemplate.opsForZSet().add(key, "${t1.toEpochMilli()}:1.25:100:90:1410", t1.toEpochMilli().toDouble())
        val corruptBefore = secondsReads("corrupt")
        val hitBefore = secondsReads("hit")

        val seconds = service.getSecondsDataFull(pair, t0, t2)

        assertThat(seconds).isEmpty()
        assertThat(secondsReads("corrupt") - corruptBefore).isEqualTo(1.0)
        assertThat(secondsReads("hit") - hitBefore).isZero()
    }

    @Test
    fun `second snapshot with the same observed time replaces the first`() {
        service.saveSecond(snapshot("1.25", t0))
        service.saveSecond(snapshot("1.30", t0))

        val seconds = service.getSecondsDataFull(pair, t0, t1)
        assertThat(seconds.map { it.rate }).containsExactly(BigDecimal("1.30"))

        val bar = service.aggregateSecondsData(pair, t0, t1)
        assertThat(bar?.open).isEqualByComparingTo("1.30")
        assertThat(bar?.close).isEqualByComparingTo("1.30")
        assertThat(bar?.count).isEqualTo(1)
    }

    private fun secondsReads(outcome: String): Double =
        meterRegistry.find("cache.read.total").tags("cache", "premium_seconds", "outcome", outcome).counter()?.count() ?: 0.0

    private fun snapshot(rate: String, observedAt: Instant) = PremiumSnapshot(
        pair = pair,
        premiumRate = BigDecimal(rate),
        koreaPrice = BigDecimal("100"),
        foreignPrice = BigDecimal("90"),
        foreignPriceInKrw = BigDecimal("126000"),
        fxRate = BigDecimal("1400"),
        observedAt = observedAt,
    )
}
