package io.premiumspread.domain.accountpnl

import java.math.BigDecimal

/**
 * HOLDING 관측 한 건의 손익 분해 (#198 design D3). `account_pnl_observation_breakdown` 한 행이다.
 *
 * 값은 [AccountNetPnl] 이 순손익 계산에 쓴 입력 그대로다 — 수량·평단은 같은 회차 스냅샷, 정리가는 호가 VWAP.
 * 그래서 `koreaPnlKrw + foreignPnlUsdt×fx − 진입 수수료 − 예상 정리 수수료 + 펀딩×fx` 가 반올림 전 `netKrw` 와 같다.
 * 미확보(null) 진입 수수료·펀딩은 0 으로 바꾸지 않는다(계산은 0, 표시는 미확보). [foreignQuantity] 는 숏 절댓값.
 * 실계정 값이므로 toString 은 타입명만.
 */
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
    override fun toString(): String = "PositionObservationBreakdown"

    companion object {
        /** leg 값은 [AccountPnlBreakdown.of] 와 같은 공식이다(알림 본문과 같은 숫자). */
        fun of(pnl: AccountNetPnl): PositionObservationBreakdown {
            val breakdown = AccountPnlBreakdown.of(pnl)
            val korea = breakdown.korea
            val foreign = breakdown.foreign
            return PositionObservationBreakdown(
                koreaQuantity = korea.quantity,
                koreaAveragePrice = korea.averagePrice,
                foreignQuantity = foreign.quantity,
                foreignEntryPrice = foreign.entryPrice,
                koreaPnlKrw = korea.pnlKrw,
                foreignPnlUsdt = foreign.pnlUsdt,
                koreaEntryFeeKrw = korea.entryFeeKrw,
                foreignEntryFeeUsdt = foreign.entryFeeUsdt,
                koreaExitFeeKrw = korea.exitFeeKrw,
                foreignExitFeeUsdt = foreign.exitFeeUsdt,
                fundingUsdt = breakdown.fundingUsdt,
            )
        }
    }
}
