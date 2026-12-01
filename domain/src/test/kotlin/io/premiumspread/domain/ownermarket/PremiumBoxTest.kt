package io.premiumspread.domain.ownermarket

import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.ticker.Symbol
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

class PremiumBoxTest {
    private fun bd(value: String) = BigDecimal(value)

    private val from = Instant.parse("2026-10-31T15:00:00Z")

    private fun box(
        windowTo: Instant = Instant.parse("2026-11-30T15:00:00Z"),
        entry: BoxLevel = BoxLevel(bd("0.30"), bd("1.000000")),
        mid: BoxLevel = BoxLevel(bd("0.50"), bd("1.500000")),
        exit: BoxLevel = BoxLevel(bd("0.80"), bd("2.000000")),
        high: BigDecimal = bd("2.5000"),
        low: BigDecimal = bd("0.5000"),
        sampleCount: Int = 43_000,
    ) = PremiumBox(
        pair = MarketPair.default(Symbol("BTC")),
        boxDate = LocalDate.parse("2026-12-01"),
        windowFrom = from,
        windowTo = windowTo,
        entry = entry,
        mid = mid,
        exit = exit,
        high = high,
        low = low,
        sampleCount = sampleCount,
        expectedCount = 43_200,
        computedAt = Instant.parse("2026-11-30T15:05:00Z"),
    )

    @Test
    fun `accepts a valid box including equal levels`() {
        assertThat(box().sampleCount).isEqualTo(43_000)
        val flat = box(
            entry = BoxLevel(bd("0.30"), bd("1.000000")),
            mid = BoxLevel(bd("0.50"), bd("1.000000")),
            exit = BoxLevel(bd("0.80"), bd("1.000000")),
            high = bd("1.0000"),
            low = bd("1.0000"),
            sampleCount = 1,
        )
        assertThat(flat.sampleCount).isEqualTo(1)
    }

    @Test
    fun `rejects invariant violations`() {
        val invalid = listOf<() -> PremiumBox>(
            { box(windowTo = from) },
            { box(low = bd("1.0001")) },
            { box(mid = BoxLevel(bd("0.50"), bd("0.999999"))) },
            { box(exit = BoxLevel(bd("0.80"), bd("1.499999"))) },
            { box(high = bd("1.9999")) },
            { box(entry = BoxLevel(bd("0.50"), bd("1.000000"))) },
            { box(exit = BoxLevel(bd("0.50"), bd("2.000000"))) },
            { box(entry = BoxLevel(bd("0"), bd("1.000000"))) },
            { box(exit = BoxLevel(bd("1"), bd("2.000000"))) },
            { box(sampleCount = 0) },
            { box(sampleCount = 43_201) },
        )
        invalid.forEachIndexed { index, build ->
            assertThatThrownBy { build() }.`as`("case $index").isInstanceOf(IllegalArgumentException::class.java)
        }
    }
}
