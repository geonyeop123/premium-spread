package io.premiumspread.domain.ownermarket

import io.premiumspread.domain.accountpnl.LiquidationProximityPolicy
import java.math.BigDecimal
import java.time.Duration

/**
 * 박스 신호 설정(#161 design B12, `owner-alert.market.box.*`).
 * [approachMargin] 단위는 김프 %p, [transferFeeUsdt] 는 Bithumb↔Binance 송금 수수료(USDT).
 * [extremeCooldown] 은 박스 밖 극단(#162)의 같은 방향 재알림 간격.
 */
data class BoxSignalSettings(
    val leverage: BigDecimal = BigDecimal(3),
    val approachMargin: BigDecimal = BigDecimal("0.10"),
    val positionMaxAge: Duration = Duration.ofMinutes(5),
    val transferFeeUsdt: BigDecimal = BigDecimal.ZERO,
    val extremeCooldown: Duration = Duration.ofDays(1),
) {
    init {
        require(leverage.signum() > 0) { "box leverage must be positive." }
        require(approachMargin.signum() > 0) { "box approachMargin must be positive." }
        require(positionMaxAge > Duration.ZERO) { "box positionMaxAge must be positive." }
        require(transferFeeUsdt.signum() >= 0) { "box transferFeeUsdt must not be negative." }
        require(extremeCooldown > Duration.ZERO) { "box extremeCooldown must be positive." }
    }

    companion object {
        /** 이동액이 이동 뒤 진입 금액의 이 비율 미만이면 송금을 권하지 않는다(design B8). */
        val MIN_TRANSFER_RATIO: BigDecimal = BigDecimal("0.005")

        /** 예약 손절 = 진입가 대비 손실 95%. [LiquidationProximityPolicy.RESERVED_STOP_LEVEL] / 100 과 같은 값. */
        val RESERVED_STOP_RATIO: BigDecimal =
            BigDecimal(LiquidationProximityPolicy.RESERVED_STOP_LEVEL).movePointLeft(2)
    }
}
