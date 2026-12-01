package io.premiumspread.domain.accountpnl

import java.math.BigDecimal

/**
 * 실계정 현금 잔고 관측. 값 하나를 못 읽었으면 그 값만 null 이다.
 * 금액은 실계정 값이므로 toString 에 넣지 않는다.
 */
data class AccountCash(
    val bithumbKrwBalance: BigDecimal?,
    val binanceAvailableUsdt: BigDecimal?,
    val bithumbUsdtPriceKrw: BigDecimal?,
) {
    override fun toString(): String = "AccountCash"

    companion object {
        val NONE = AccountCash(null, null, null)

        /** 수동(MANUAL_ENV) 모드의 Binance 잔고는 거래소 값이 아니므로 null 로 둔다. */
        fun of(korea: KoreaSpotAccountSnapshot, foreign: ForeignPerpAccountSnapshot): AccountCash = AccountCash(
            bithumbKrwBalance = korea.krwBalance,
            binanceAvailableUsdt =
            if (foreign.positionSource == ForeignPerpPositionSource.MANUAL_ENV) {
                null
            } else {
                foreign.balance?.availableBalanceUsdt
            },
            bithumbUsdtPriceKrw = korea.usdtLastPriceKrw,
        )
    }
}
