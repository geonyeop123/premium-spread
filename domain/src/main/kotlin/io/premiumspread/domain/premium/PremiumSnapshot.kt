package io.premiumspread.domain.premium

import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.ticker.Exchange
import java.math.BigDecimal
import java.time.Instant

data class PremiumSnapshot(
    val pair: MarketPair,
    val premiumRate: BigDecimal,
    val koreaPrice: BigDecimal,
    val foreignPrice: BigDecimal,
    val foreignPriceInKrw: BigDecimal,
    val fxRate: BigDecimal,
    val observedAt: Instant,
    val fxSource: Exchange = Exchange.FX_PROVIDER,
    val fxObservedAt: Instant = observedAt,
) {
    val symbol: String
        get() = pair.symbol.code

    val apiDisplayPremiumRate: BigDecimal
        get() = PremiumPolicy.normalizeDisplay(premiumRate)
}
