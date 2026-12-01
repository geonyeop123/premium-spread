package io.premiumspread.domain.accountpnl

import java.time.Duration
import java.time.Instant

/** 열린 에피소드 참조 — id 와 열린 시각. */
data class OpenEpisodeRef(val id: Long, val openedAt: Instant)

/** 헤지가 풀린 뒤 남은 레그. */
enum class RemainingLeg { KOREA_ONLY, FOREIGN_ONLY }

/**
 * 헤지 풀림·보유 기한 상태 (#163 design L2). 가격·수량 없는 상태값만 담는다.
 * [closedObservedAt] = guard 가 직접 본 마지막 닫힘 회차 시각(L12).
 */
data class PositionGuardState(
    val episodeId: Long?,
    val unhedgedRounds: Int,
    val hedgeBrokenSent: Boolean,
    val boxTimeoutSent: Boolean,
    val closedObservedAt: Instant?,
) {
    init {
        require(unhedgedRounds >= 0) { "unhedgedRounds must not be negative." }
    }

    companion object {
        val INITIAL = PositionGuardState(null, 0, false, false, null)
    }
}

data class PositionGuardDecision(val next: PositionGuardState, val alerts: List<AccountAlert>)

/** 헤지 풀림(연속 미헤지 회차)·보유 기한 판정 (#163 design L3·L4·L12). 순수 함수. */
object PositionGuardPolicy {
    const val HEDGE_BROKEN_ROUNDS = 2

    fun decide(
        state: PositionGuardState,
        round: AccountRound?,
        episode: OpenEpisodeRef?,
        maxHold: Duration,
    ): PositionGuardDecision {
        // 실패 회차·수동 모드는 판정하지 않는다 — 상태도 그대로 둔다
        if (round == null || round.source == ForeignPerpPositionSource.MANUAL_ENV) {
            return PositionGuardDecision(state, emptyList())
        }
        val observedAt = round.observedAt
        val legs = PositionEpisodePolicy.normalize(round.legs)
        val isOpen = !legs.korea.isEmpty || !legs.foreign.isFlat
        if (!isOpen) {
            return PositionGuardDecision(PositionGuardState.INITIAL.copy(closedObservedAt = observedAt), emptyList())
        }
        val hedged = !legs.korea.isEmpty && !legs.foreign.isFlat

        // 둘 다 id 가 있는데 다르면 닫힘을 놓친 것 — 처음부터 다시 시작. null→id 는 변경이 아니다(L4)
        val base = if (episode != null && state.episodeId != null && episode.id != state.episodeId) {
            PositionGuardState.INITIAL
        } else {
            state
        }

        val alerts = mutableListOf<AccountAlert>()
        var rounds = 0
        var hedgeBrokenSent = false
        if (!hedged) {
            rounds = base.unhedgedRounds + 1
            hedgeBrokenSent = base.hedgeBrokenSent
            if (rounds >= HEDGE_BROKEN_ROUNDS && !hedgeBrokenSent) {
                alerts += AccountAlert.HedgeBroken(legs, rounds, episode?.id ?: base.episodeId, observedAt)
                hedgeBrokenSent = true
            }
        }

        var boxTimeoutSent = base.boxTimeoutSent
        if (episode != null && !boxTimeoutSent) {
            val deadlineStart = deadlineStart(episode, base.closedObservedAt)
            if (!observedAt.isBefore(deadlineStart.plus(maxHold))) {
                alerts += AccountAlert.BoxTimeout(episode.id, deadlineStart, maxHold, observedAt)
                boxTimeoutSent = true
            }
        }

        val episodeId = episode?.id ?: base.episodeId
        val next = PositionGuardState(episodeId, rounds, hedgeBrokenSent, boxTimeoutSent, base.closedObservedAt)
        return PositionGuardDecision(next, alerts)
    }

    /** guard 가 닫힘을 본 뒤에도 OPEN 인 오래된 건이면 닫힘 관측 시각이 기한 시작이다(L12). */
    private fun deadlineStart(episode: OpenEpisodeRef, closedObservedAt: Instant?): Instant =
        if (closedObservedAt == null || episode.openedAt.isAfter(closedObservedAt)) episode.openedAt else closedObservedAt
}
