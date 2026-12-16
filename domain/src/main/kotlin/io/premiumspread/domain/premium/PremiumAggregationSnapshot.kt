package io.premiumspread.domain.premium

import io.premiumspread.domain.market.MarketPair
import java.math.BigDecimal
import java.time.Instant

data class PremiumAggregationSnapshot(
    val pair: MarketPair,
    val high: BigDecimal,
    val low: BigDecimal,
    val open: BigDecimal,
    val close: BigDecimal,
    val avg: BigDecimal,
    val count: Int,
    val observedAt: Instant,
    val fxRate: BigDecimal? = null,
    val updatedAt: Instant = observedAt,
) {
    val symbol: String
        get() = pair.symbol.code
}
