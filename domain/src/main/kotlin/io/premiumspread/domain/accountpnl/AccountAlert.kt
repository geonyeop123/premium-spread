package io.premiumspread.domain.accountpnl

import io.premiumspread.domain.owneralert.OwnerAlertKind
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant

enum class SwingDirection { UP, DOWN }

/** 리마인더 항목 — 이 순서로 표시한다. */
enum class ReminderItem { KOREA_ENTRY_FEE, FOREIGN_ENTRY_FEE, FUNDING, MANUAL_FUNDING_STALE }

data class ManualFundingStaleness(val fundingUsdt: BigDecimal, val changedAt: Instant, val days: Long)

/** 계정 알림 판정 결과. Job·렌더러는 이 sealed 타입으로만 분기한다(OwnerAlertKind 전체 when 금지). */
sealed interface AccountAlert {
    val kind: OwnerAlertKind

    data class PositionChanged(
        val before: PositionLegs,
        val after: PositionLegs,
        val hedgeMismatchWarning: Boolean,
        val source: ForeignPerpPositionSource,
        val detectedAt: Instant,
    ) : AccountAlert {
        override val kind: OwnerAlertKind get() = OwnerAlertKind.POSITION_CHANGED
        val koreaChanged: Boolean get() = !before.korea.samePosition(after.korea)
        val foreignChanged: Boolean get() = !before.foreign.samePosition(after.foreign)

        init {
            require(koreaChanged || foreignChanged) { "position change requires a changed leg." }
            require(
                !hedgeMismatchWarning ||
                    (koreaChanged && !foreignChanged && source == ForeignPerpPositionSource.MANUAL_ENV),
            ) {
                "hedge mismatch warning applies only to a Bithumb-only change with a manual Binance leg."
            }
        }
    }

    data class NetPercentSwing(
        val direction: SwingDirection,
        val bucketStart: Instant,
        val baselinePercent: BigDecimal,
        val threshold: BigDecimal,
        val pnl: AccountNetPnl,
    ) : AccountAlert {
        override val kind: OwnerAlertKind get() = OwnerAlertKind.NET_PERCENT_SWING
        val delta: BigDecimal get() = pnl.netPercent.subtract(baselinePercent)
    }

    data class UnrecoveredReminder(
        val dayStart: Instant,
        val items: List<ReminderItem>,
        val source: ForeignPerpPositionSource,
        val manualFunding: ManualFundingStaleness?,
        val reminderHour: Int,
        val detectedAt: Instant,
    ) : AccountAlert {
        override val kind: OwnerAlertKind get() = OwnerAlertKind.UNRECOVERED_REMINDER

        init {
            require(items.isNotEmpty()) { "reminder requires at least one item." }
            require((ReminderItem.MANUAL_FUNDING_STALE in items) == (manualFunding != null)) {
                "manual funding staleness must match its item."
            }
        }
    }

    /**
     * 기준 포지션 대비 김프 차이가 단계 경계를 넘었다 (#131). [level] 은 새 단계 번호, 경계 = level × [stepWidth].
     * toString 의 observation 은 kind·observedAt 만 찍는다.
     */
    data class ReferenceStep(
        val direction: SwingDirection,
        val level: Int,
        val stepWidth: BigDecimal,
        val phase: ReferencePhase,
        val observation: PositionObservation,
    ) : AccountAlert {
        override val kind: OwnerAlertKind get() = OwnerAlertKind.REFERENCE_STEP
        val boundary: BigDecimal get() = stepWidth.multiply(BigDecimal(level))
    }

    /**
     * 바이낸스 선물 진입가→청산가 진행률이 경계 [level](50·60·70·80·90·95)을 위로 넘었다 (#141 design D3, #158).
     * [config] == null 은 심볼 설정을 못 읽은 회차. 실계정 가격이므로 toString 은 level·side·observedAt 만.
     */
    data class LiquidationProximity(
        val level: Int,
        val progressPercent: BigDecimal,
        val side: PerpSide,
        val entryPrice: BigDecimal,
        val markPrice: BigDecimal,
        val liquidationPrice: BigDecimal,
        val config: ForeignPerpSymbolConfig?,
        val observedAt: Instant,
    ) : AccountAlert {
        override val kind: OwnerAlertKind get() = OwnerAlertKind.LIQUIDATION_PROXIMITY

        init {
            require(level in LiquidationProximityPolicy.BOUNDARIES) { "level must be a liquidation boundary." }
        }

        override fun toString(): String = "LiquidationProximity(level=$level, side=$side, observedAt=$observedAt)"
    }

    /**
     * 알린 경계 [previousLevel] 이 재무장될 만큼 진행률이 내려갔다 (#141 design D4). [armedLevel] = 재무장 뒤 단계(0 = 없음).
     * 실계정 가격이므로 toString 은 단계·side·observedAt 만.
     */
    data class LiquidationEased(
        val previousLevel: Int,
        val armedLevel: Int,
        val progressPercent: BigDecimal,
        val side: PerpSide,
        val entryPrice: BigDecimal,
        val markPrice: BigDecimal,
        val liquidationPrice: BigDecimal,
        val config: ForeignPerpSymbolConfig?,
        val observedAt: Instant,
    ) : AccountAlert {
        override val kind: OwnerAlertKind get() = OwnerAlertKind.LIQUIDATION_EASED

        init {
            require(previousLevel in LiquidationProximityPolicy.BOUNDARIES) { "previousLevel must be a liquidation boundary." }
            require(armedLevel == 0 || armedLevel in LiquidationProximityPolicy.BOUNDARIES) {
                "armedLevel must be 0 or a liquidation boundary."
            }
            require(armedLevel < previousLevel) { "armedLevel must be below previousLevel." }
        }

        override fun toString(): String =
            "LiquidationEased(previousLevel=$previousLevel, armedLevel=$armedLevel, side=$side, observedAt=$observedAt)"
    }

    /**
     * 열린 포지션이 [unhedgedRounds] 회 연속 한쪽 레그만 남았다 (#163 design L3). [legs] 는 정규화된(롱=flat) 값.
     * 실계정 수량·가격이므로 toString 은 남은 레그·회차·observedAt 만.
     */
    data class HedgeBroken(
        val legs: PositionLegs,
        val unhedgedRounds: Int,
        val episodeId: Long?,
        val observedAt: Instant,
    ) : AccountAlert {
        override val kind: OwnerAlertKind get() = OwnerAlertKind.HEDGE_BROKEN
        val remaining: RemainingLeg get() = if (!legs.korea.isEmpty) RemainingLeg.KOREA_ONLY else RemainingLeg.FOREIGN_ONLY

        init {
            require(legs.korea.isEmpty != legs.foreign.isFlat) { "hedge broken requires exactly one remaining leg." }
            require(unhedgedRounds >= 1) { "unhedgedRounds must be positive." }
        }

        override fun toString(): String =
            "HedgeBroken(remaining=$remaining, unhedgedRounds=$unhedgedRounds, observedAt=$observedAt)"
    }

    /** 보유 기한 [maxHold] 경과 (#163 design L3·L12). [deadlineStart] = 기한 시작 시각. */
    data class BoxTimeout(
        val episodeId: Long,
        val deadlineStart: Instant,
        val maxHold: Duration,
        val observedAt: Instant,
    ) : AccountAlert {
        override val kind: OwnerAlertKind get() = OwnerAlertKind.BOX_TIMEOUT
        val heldDays: Long get() = Duration.between(deadlineStart, observedAt).toDays()
    }
}
