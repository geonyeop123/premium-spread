package io.premiumspread.domain.accountpnl

import java.math.BigDecimal

/** RED 용 골격 — T1 에서 구현한다. */
@Suppress("LongParameterList")
data class PositionObservationBreakdown(
    val koreaQuantity: BigDecimal,
    val koreaAveragePrice: BigDecimal,
    val foreignQuantity: BigDecimal,
    val foreignEntryPrice: BigDecimal,
    val koreaPnlKrw: BigDecimal,
    val foreignPnlUsdt: BigDecimal,
    val koreaEntryFeeKrw: BigDecimal?,
    val foreignEntryFeeUsdt: BigDecimal?,
    val koreaExitFeeKrw: BigDecimal,
    val foreignExitFeeUsdt: BigDecimal,
    val fundingUsdt: BigDecimal?,
) {
    companion object {
        fun of(pnl: AccountNetPnl): PositionObservationBreakdown {
            val z = BigDecimal.ZERO
            return PositionObservationBreakdown(z, z, z, z, z, z, z, z, z, z, z)
        }
    }
}
