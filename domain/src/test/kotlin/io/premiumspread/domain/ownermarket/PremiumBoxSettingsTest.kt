package io.premiumspread.domain.ownermarket

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalTime

class PremiumBoxSettingsTest {
    private fun bd(value: String) = BigDecimal(value)

    @Test
    fun `defaults follow D17`() {
        val settings = PremiumBoxSettings()

        assertThat(settings.windowDays).isEqualTo(30)
        assertThat(settings.entryPercentile).isEqualTo(bd("0.30"))
        assertThat(settings.midPercentile).isEqualTo(bd("0.50"))
        assertThat(settings.exitPercentile).isEqualTo(bd("0.80"))
        assertThat(settings.minEvidence).isEqualTo(bd("0.8"))
        assertThat(settings.computeAt).isEqualTo(LocalTime.of(0, 5))
        assertThat(settings.computeDeadline).isEqualTo(LocalTime.of(1, 0))
        assertThat(settings.expectedCount).isEqualTo(43_200)
    }

    @Test
    fun `accepts boundary values`() {
        assertThat(PremiumBoxSettings(windowDays = 1, minEvidence = bd("1")).expectedCount).isEqualTo(1440)
        PremiumBoxSettings(entryPercentile = bd("0.001"), midPercentile = bd("0.5"), exitPercentile = bd("0.999"))
    }

    @Test
    fun `rejects each invalid value`() {
        val invalid = listOf<() -> PremiumBoxSettings>(
            { PremiumBoxSettings(entryPercentile = bd("0.50")) },
            { PremiumBoxSettings(entryPercentile = bd("0.60")) },
            { PremiumBoxSettings(exitPercentile = bd("0.50")) },
            { PremiumBoxSettings(entryPercentile = bd("0")) },
            { PremiumBoxSettings(exitPercentile = bd("1")) },
            { PremiumBoxSettings(entryPercentile = bd("0.3005")) },
            { PremiumBoxSettings(windowDays = 0) },
            { PremiumBoxSettings(minEvidence = bd("0")) },
            { PremiumBoxSettings(minEvidence = bd("1.1")) },
            { PremiumBoxSettings(computeAt = LocalTime.of(1, 0)) },
            { PremiumBoxSettings(computeAt = LocalTime.of(1, 30)) },
        )
        invalid.forEachIndexed { index, build ->
            assertThatThrownBy { build() }.`as`("case $index").isInstanceOf(IllegalArgumentException::class.java)
        }
    }
}
