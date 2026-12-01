package io.premiumspread.domain.ownermarket

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/** 현재 김프의 박스 내 위치(#162 design C8). */
sealed interface BoxPosition {
    /** 박스 저장값 5점 사이 선형 보간한 근사 백분위(0~100). */
    data class Within(val percentile: Int) : BoxPosition

    /** 30일 최고 초과. */
    data object AboveHigh : BoxPosition

    /** 30일 최저 미만. */
    data object BelowLow : BoxPosition
}

/**
 * 박스 행에는 분포 전체가 아니라 (low, 0)·(P30)·(P50)·(P80)·(high, 100) 5점만 있으므로 그 사이를 선형 보간한 근사다.
 * 같은 값의 점이 여럿이면(구간 폭 0) 가장 큰 백분위를 쓴다 — '이 값 이하 비율'에 가깝다.
 */
object PremiumBoxPosition {
    private val HUNDRED = BigDecimal(100)

    fun of(box: PremiumBox, rate: BigDecimal): BoxPosition {
        if (rate > box.high) return BoxPosition.AboveHigh
        if (rate < box.low) return BoxPosition.BelowLow
        val points = listOf(
            box.low to BigDecimal.ZERO,
            box.entry.value to box.entry.percentile.multiply(HUNDRED),
            box.mid.value to box.mid.percentile.multiply(HUNDRED),
            box.exit.value to box.exit.percentile.multiply(HUNDRED),
            box.high to HUNDRED,
        )
        points.lastOrNull { it.first.compareTo(rate) == 0 }?.let { return within(it.second) }
        val upper = points.indexOfFirst { it.first > rate }
        val (v0, p0) = points[upper - 1]
        val (v1, p1) = points[upper]
        val ratio = (rate - v0).divide(v1 - v0, MathContext.DECIMAL64)
        return within(p0 + ratio.multiply(p1 - p0, MathContext.DECIMAL64))
    }

    private fun within(percentile: BigDecimal): BoxPosition =
        BoxPosition.Within(percentile.setScale(0, RoundingMode.HALF_UP).intValueExact())
}
