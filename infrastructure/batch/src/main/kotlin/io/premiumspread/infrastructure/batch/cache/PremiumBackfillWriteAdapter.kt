package io.premiumspread.infrastructure.batch.cache

import io.premiumspread.domain.premium.PremiumAggregationSnapshot
import io.premiumspread.domain.premium.backfill.PremiumBackfillWritePort
import io.premiumspread.infrastructure.common.persistence.jdbc.premium.PremiumAggregation
import io.premiumspread.infrastructure.common.persistence.jdbc.premium.PremiumAggregationRepository
import io.premiumspread.redis.AggregationTimeUnit
import java.time.Instant

/**
 * 백필 분봉을 `premium_minute`에 없는 분만 넣고(DB 먼저), Redis 분봉 캐시에는 받은 봉을 그대로 쓴다.
 * 캐시 쓰기는 DB 정본을 바꾸지 않으므로 Job이 DB 쓰기 뒤에만 부른다.
 */
class PremiumBackfillWriteAdapter(
    private val repository: PremiumAggregationRepository,
    private val cache: PremiumCacheService,
) : PremiumBackfillWritePort {
    override fun insertMinutesIfAbsent(bars: List<PremiumAggregationSnapshot>): List<Instant> =
        bars.groupBy { it.pair }.flatMap { (pair, pairBars) ->
            repository.insertMinutesIfAbsent(pair, pairBars.map { it.observedAt to it.toInfrastructure() })
        }

    override fun cacheMinutes(bars: List<PremiumAggregationSnapshot>) {
        bars.forEach { cache.saveAggregation(AggregationTimeUnit.MINUTES, it.pair, it.observedAt, it.toInfrastructure()) }
    }

    private fun PremiumAggregationSnapshot.toInfrastructure() = PremiumAggregation(
        symbol = pair.symbol.code,
        high = high,
        low = low,
        open = open,
        close = close,
        avg = avg,
        count = count,
        fxRate = fxRate,
    )
}
