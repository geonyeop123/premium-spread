package io.premiumspread.domain.accountpnl

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/** 김프·VWAP 공유 계산. HOLDING 과 FLAT 관측이 같은 식을 쓰도록 입력만 받는 순수 함수로 둔다. */
object HedgeQuote {
    private val HUNDRED = BigDecimal(100)
    private const val PERCENT_SCALE = 2

    /** (korea − foreign × fx) / korea × 100, 소수 둘째 자리 HALF_UP. */
    fun premiumPercent(korea: BigDecimal, foreign: BigDecimal, fx: BigDecimal): BigDecimal =
        korea.subtract(foreign.multiply(fx))
            .divide(korea, MathContext.DECIMAL128)
            .multiply(HUNDRED)
            .setScale(PERCENT_SCALE, RoundingMode.HALF_UP)

    /**
     * 매수김프: (진입 국내 평단 − 진입 해외가 × fx) / **현재 국내 정리가** × 100, 소수 둘째 자리 HALF_UP.
     * 현김프와 같은 분모를 써서 차이(현김프 − 매수김프)가 gross 손익과 반대 부호를 내지 않게 한다(#192).
     * 평단 0 은 계산 불가이므로 [ArithmeticException] — 호출부의 "계산 불가 → 관측 null" 계약을 유지한다.
     */
    fun entryPremiumPercent(
        entryKorea: BigDecimal,
        entryForeign: BigDecimal,
        fx: BigDecimal,
        currentKorea: BigDecimal,
    ): BigDecimal {
        if (entryKorea.signum() == 0) throw ArithmeticException("entry korea average price must not be zero.")
        return entryKorea.subtract(entryForeign.multiply(fx))
            .divide(currentKorea, MathContext.DECIMAL128)
            .multiply(HUNDRED)
            .setScale(PERCENT_SCALE, RoundingMode.HALF_UP)
    }

    /**
     * 앞 레벨부터 [quantity] 만큼 소화한 수량가중 평균가.
     * 깊이가 모자라면 [AccountReadFailureCategory.INSUFFICIENT_DEPTH].
     */
    fun vwap(levels: List<PriceLevel>, quantity: BigDecimal, side: String): BigDecimal {
        var remaining = quantity
        var notional = BigDecimal.ZERO
        for (level in levels) {
            if (remaining.signum() <= 0) break
            val take = remaining.min(level.quantity)
            notional = notional.add(level.price.multiply(take))
            remaining = remaining.subtract(take)
        }
        if (remaining.signum() > 0) {
            throw AccountReadException(
                AccountReadFailureCategory.INSUFFICIENT_DEPTH,
                "$side depth is insufficient for the position quantity",
            )
        }
        return notional.divide(quantity, MathContext.DECIMAL128)
    }
}
