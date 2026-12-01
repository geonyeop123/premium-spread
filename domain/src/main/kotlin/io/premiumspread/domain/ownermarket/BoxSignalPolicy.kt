package io.premiumspread.domain.ownermarket

import io.premiumspread.domain.accountpnl.AccountPnlLatest
import io.premiumspread.domain.market.MarketPair
import java.math.BigDecimal
import java.time.Instant

/**
 * 한 회차의 박스 판정 입력. 포지션이 '모름'이면 정책을 부르지 않는다([latest] 는 알려진 관측만).
 * [close] 는 직전 완성 분봉 종가, [barAt] 은 그 분봉 시각이다.
 */
data class BoxSignalInput(
    val pair: MarketPair,
    val box: PremiumBox,
    val close: BigDecimal,
    val barAt: Instant,
    val latest: AccountPnlLatest,
)

/** 박스 신호 3개의 지속 상태. 무장 = `lastNotifiedAt == null`. */
data class BoxStates(
    val entry: MarketAlertState,
    val exit: MarketAlertState,
    val approach: MarketAlertState,
)

/**
 * 박스 진입·정리·근접 판정(#161 design B5·B6). 무장 = `lastNotifiedAt == null`, 알림을 보내면 해제(`now`),
 * 재무장 조건을 만나면 다시 무장(null). 바뀐 상태만 next 로 낸다.
 *
 * 재무장 조건(진입·근접 c ≥ P50, 정리 c ≤ P50)은 그 신호 자신의 구역 안에서는 성립하지 않는 것으로 본다.
 * 근접 구역이 P50 과 겹치는 좁은 박스나 P50 == P80 인 박스에서 같은 close 가 재무장과 발사를 번갈아 일으켜
 * 분마다 알리는 것을 막기 위해서다. 구역이 겹치지 않는 일반 박스에서는 B5 와 같다.
 */
object BoxSignalPolicy {
    fun decide(input: BoxSignalInput, states: BoxStates, settings: BoxSignalSettings, now: Instant): MarketDecision {
        val pairKey = MarketKeys.pairKey(input.pair)
        MarketKeys.requireKey(states.entry, MarketKeys.boxEntry(pairKey))
        MarketKeys.requireKey(states.exit, MarketKeys.boxExit(pairKey))
        MarketKeys.requireKey(states.approach, MarketKeys.boxApproach(pairKey))
        require(input.box.pair == input.pair) { "box pair must match the input pair." }

        val close = input.close
        val entryLine = input.box.entry.value
        val mid = input.box.mid.value
        val exitLine = input.box.exit.value
        val holding = input.latest.position

        val inEntryZone = close < entryLine
        val inApproachZone = close >= entryLine && close < entryLine.add(settings.approachMargin)
        val inExitZone = close >= exitLine

        val next = mutableListOf<MarketAlertState>()
        val notices = mutableListOf<MarketNotice>()

        val entryFires = states.entry.armed() && inEntryZone && !holding
        val exitFires = states.exit.armed() && inExitZone && holding
        val approachFires = states.approach.armed() && inApproachZone && !holding

        // 진입
        when {
            entryFires -> {
                next += states.entry.copy(lastNotifiedAt = now)
                notices += MarketNotice.BoxEntry(input.pair, now, input.box, close, input.barAt, settings.leverage)
            }

            !states.entry.armed() && !inEntryZone && close >= mid -> next += states.entry.copy(lastNotifiedAt = null)
        }
        // 정리
        when {
            exitFires -> {
                next += states.exit.copy(lastNotifiedAt = now)
                val pnl = input.latest
                notices += MarketNotice.BoxExit(input.pair, now, input.box, close, input.barAt, pnl)
            }

            !states.exit.armed() && !inExitZone && close <= mid -> next += states.exit.copy(lastNotifiedAt = null)
        }
        // 근접. 진입 알림이 나간 회차에는 근접도 해제한다(진입 뒤 근접 알림은 무의미).
        when {
            approachFires -> {
                next += states.approach.copy(lastNotifiedAt = now)
                notices += MarketNotice.BoxApproach(input.pair, now, input.box, close, input.barAt, settings.approachMargin)
            }

            entryFires && states.approach.armed() -> next += states.approach.copy(lastNotifiedAt = now)

            !states.approach.armed() && !inApproachZone && close >= mid ->
                next += states.approach.copy(lastNotifiedAt = null)
        }
        return if (next.isEmpty()) MarketDecision.NONE else MarketDecision(next, notices)
    }

    private fun MarketAlertState.armed(): Boolean = lastNotifiedAt == null
}
