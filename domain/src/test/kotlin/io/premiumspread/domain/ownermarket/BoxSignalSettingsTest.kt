package io.premiumspread.domain.ownermarket

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration

class BoxSignalSettingsTest {
    @Test
    fun `기본값은 설계와 같다`() {
        val settings = BoxSignalSettings()

        assertThat(settings.leverage).isEqualByComparingTo("3")
        assertThat(settings.approachMargin).isEqualByComparingTo("0.10")
        assertThat(settings.positionMaxAge).isEqualTo(Duration.ofMinutes(5))
        assertThat(settings.transferFeeUsdt).isEqualByComparingTo("0")
        assertThat(BoxSignalSettings.MIN_TRANSFER_RATIO).isEqualByComparingTo("0.005")
        assertThat(BoxSignalSettings.RESERVED_STOP_RATIO).isEqualByComparingTo("0.95")
    }

    @Test
    fun `범위를 벗어난 값은 거부한다`() {
        val rejected = IllegalArgumentException::class.java
        assertThatThrownBy { BoxSignalSettings(leverage = BigDecimal.ZERO) }.isInstanceOf(rejected)
        assertThatThrownBy { BoxSignalSettings(leverage = BigDecimal("-1")) }.isInstanceOf(rejected)
        assertThatThrownBy { BoxSignalSettings(approachMargin = BigDecimal.ZERO) }.isInstanceOf(rejected)
        assertThatThrownBy { BoxSignalSettings(positionMaxAge = Duration.ZERO) }.isInstanceOf(rejected)
        assertThatThrownBy { BoxSignalSettings(transferFeeUsdt = BigDecimal("-0.01")) }.isInstanceOf(rejected)
        assertThat(BoxSignalSettings(transferFeeUsdt = BigDecimal.ZERO).transferFeeUsdt.signum()).isZero()
    }
}
