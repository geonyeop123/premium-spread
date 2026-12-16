package io.premiumspread.domain.accountpnl

import io.premiumspread.domain.common.time.HourBucket
import java.time.ZoneId

data class AccountAlertDecision(val next: AccountAlertState, val alerts: List<AccountAlert>)

/** 계정 알림 정책(포지션 변경·순수익률 급변·미반영 리마인더·기준 포지션 단계·청산 근접)을 한 회차에 조합한다 (design §3.5). */
object AccountAlertPolicy {
    /**
     * design §3.5. [round] == null(실패 회차)이면 (state, []).
     * 순서: 포지션 → 급변(positionChanged = 포지션 알림 있음, bucket = HourBucket.start(round.observedAt, zone))
     *       → 리마인더 → 기준 포지션 단계([gap] 이 null 이면 판정 안 함, 상태 유지)
     *       → 청산 근접(#141, [LiquidationProximityPolicy])
     *       → 헤지 풀림·보유 기한(#163, [PositionGuardPolicy], [episode] = 열린 에피소드). alerts 도 이 순서.
     */
    fun decide(
        state: AccountAlertState,
        round: AccountRound?,
        settings: AccountAlertSettings,
        zone: ZoneId,
        gap: ReferenceGap?,
        episode: OpenEpisodeRef?,
    ): AccountAlertDecision {
        if (round == null) return AccountAlertDecision(state, emptyList())

        val position = PositionChangePolicy.decide(state.position, round.legs, round.source, round.observedAt)
        val bucket = HourBucket.start(round.observedAt, zone)
        val swing = NetPercentSwingPolicy.decide(state.swing, bucket, round.pnl, position.alert != null, settings.swingThreshold)
        val reminder = UnrecoveredReminderPolicy.decide(state.reminder, round, settings, zone)

        val step = ReferenceStepPolicy.decide(state.step, gap, settings.referenceStepWidth)
        val liquidation = LiquidationProximityPolicy.decide(state.liquidation, round)

        val guard = PositionGuardPolicy.decide(state.guard, round, episode, settings.maxHoldDays)

        val alerts = listOfNotNull(position.alert, swing.alert, reminder.alert, step.alert, liquidation.alert) + guard.alerts
        val next = AccountAlertState(position.next, swing.next, reminder.next, step.next, liquidation.next, guard.next)
        return AccountAlertDecision(next, alerts)
    }
}
