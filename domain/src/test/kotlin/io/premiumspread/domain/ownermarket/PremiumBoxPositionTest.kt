package io.premiumspread.domain.ownermarket

import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.ticker.Symbol
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/** 박스 low 0.0 · P30 1.0 · P50 1.5 · P80 2.0 · high 3.0 (dod AC3). */
class PremiumBoxPositionTest {
    private val pair = MarketPair.default(Symbol("BTC"))

    private fun box(low: String, entry: String, mid: String, exit: String, high: String) = PremiumBox(
        pair = pair,
        boxDate = LocalDate.parse("2026-12-02"),
        windowFrom = Instant.parse("2026-11-01T15:00:00Z"),
        windowTo = Instant.parse("2026-12-01T15:00:00Z"),
        entry = BoxLevel(BigDecimal("0.30"), BigDecimal(entry)),
        mid = BoxLevel(BigDecimal("0.50"), BigDecimal(mid)),
        exit = BoxLevel(BigDecimal("0.80"), BigDecimal(exit)),
        high = BigDecimal(high),
        low = BigDecimal(low),
        sampleCount = 40000,
        expectedCount = 43200,
        computedAt = Instant.parse("2026-12-01T15:05:00Z"),
    )

    private val box = box("0.0", "1.0", "1.5", "2.0", "3.0")

    @ParameterizedTest
    @CsvSource("1.0,30", "1.25,40", "1.75,65", "2.5,90", "0.5,15", "3.0,100", "0.0,0", "1.26,40", "1.5,50", "2.0,80")
    fun `박스 안 값은 5점 선형 보간 백분위를 정수 HALF_UP 으로 낸다`(rate: String, expected: Int) {
        assertThat(PremiumBoxPosition.of(box, BigDecimal(rate))).isEqualTo(BoxPosition.Within(expected))
    }

    @Test
    fun `최고 초과와 최저 미만은 박스 밖이다`() {
        assertThat(PremiumBoxPosition.of(box, BigDecimal("3.01"))).isEqualTo(BoxPosition.AboveHigh)
        assertThat(PremiumBoxPosition.of(box, BigDecimal("-0.01"))).isEqualTo(BoxPosition.BelowLow)
    }

    @Test
    fun `같은 값의 점이 여럿이면 가장 큰 백분위다`() {
        val flat = box("1.0", "1.0", "1.5", "2.0", "2.0")

        assertThat(PremiumBoxPosition.of(flat, BigDecimal("1.0"))).isEqualTo(BoxPosition.Within(30))
        assertThat(PremiumBoxPosition.of(flat, BigDecimal("2.0"))).isEqualTo(BoxPosition.Within(100))
    }
}
