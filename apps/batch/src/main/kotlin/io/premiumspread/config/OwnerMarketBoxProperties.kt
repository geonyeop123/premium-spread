package io.premiumspread.config

import io.premiumspread.domain.ownermarket.BoxSignalSettings
import io.premiumspread.domain.ownermarket.PremiumBoxSettings
import org.springframework.boot.context.properties.ConfigurationProperties
import java.math.BigDecimal
import java.time.Duration
import java.time.LocalTime

/**
 * 30일 김프 박스 설정 (`owner-alert.market.box.*`, #159 design B11). `enabled` 는 조건만 읽는다.
 * 필드는 [PremiumBoxSettings] 와 같은 이름·기본값이다. 시각은 `HH:mm`(aggregation.zone 기준).
 */
@ConfigurationProperties(prefix = "owner-alert.market.box")
data class OwnerMarketBoxProperties(
    val windowDays: Int = 30,
    val entryPercentile: BigDecimal = BigDecimal("0.30"),
    val midPercentile: BigDecimal = BigDecimal("0.50"),
    val exitPercentile: BigDecimal = BigDecimal("0.80"),
    val minEvidence: BigDecimal = BigDecimal("0.8"),
    val computeAt: LocalTime = LocalTime.of(0, 5),
    val computeDeadline: LocalTime = LocalTime.of(1, 0),
    val leverage: BigDecimal = BigDecimal(3),
    val approachMargin: BigDecimal = BigDecimal("0.10"),
    val positionMaxAge: Duration = Duration.ofMinutes(5),
    val transferFeeUsdt: BigDecimal = BigDecimal.ZERO,
    val extremeCooldown: Duration = Duration.ofDays(1),
) {
    init {
        // 잘못된 값은 바인딩 시점에 PremiumBoxSettings init 메시지로 기동 실패한다 — 매일 BOX_UNAVAILABLE 만 내는 설정을 막는다
        toSettings()
        toSignalSettings()
    }

    fun toSettings(): PremiumBoxSettings = PremiumBoxSettings(
        windowDays,
        entryPercentile,
        midPercentile,
        exitPercentile,
        minEvidence,
        computeAt,
        computeDeadline,
    )

    /** 박스 신호 설정(#161 design B12, 극단 쿨다운은 #162 design C4). 잘못된 값은 [BoxSignalSettings] init 으로 기동 실패한다. */
    fun toSignalSettings(): BoxSignalSettings = BoxSignalSettings(
        leverage,
        approachMargin,
        positionMaxAge,
        transferFeeUsdt,
        extremeCooldown,
    )
}
