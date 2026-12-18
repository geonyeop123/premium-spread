package io.premiumspread.domain.premium.backfill

import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.premium.PremiumAggregationSnapshot
import java.math.RoundingMode
import java.time.Instant

/** 하위 봉을 상위 봉 하나로 합친다. 공식은 실시간 집계와 같다. */
object PremiumRollup {
    private const val AVG_SCALE = 4

    fun of(pair: MarketPair, bars: List<PremiumAggregationSnapshot>, observedAt: Instant): PremiumAggregationSnapshot? {
        if (bars.isEmpty()) return null
        require(bars.all { it.pair == pair }) { "bars must belong to $pair" }
        val ordered = bars.sortedBy { it.observedAt }
        val totalCount = ordered.sumOf { it.count }
        require(totalCount > 0) { "bars must have a positive total count" }
        return PremiumAggregationSnapshot(
            pair = pair,
            high = ordered.maxOf { it.high },
            low = ordered.minOf { it.low },
            open = ordered.first().open,
            close = ordered.last().close,
            avg = ordered.sumOf { it.avg * it.count.toBigDecimal() }
                .divide(totalCount.toBigDecimal(), AVG_SCALE, RoundingMode.HALF_UP),
            count = totalCount,
            observedAt = observedAt,
            fxRate = ordered.last().fxRate,
        )
    }
}
