package io.premiumspread.domain.ownermarket

import io.premiumspread.domain.market.MarketPair
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant

/** 한 회차의 박스 밖 극단 판정 입력. [close] = 직전 완성 분봉 종가, [barAt] = 그 분봉 시각. */
data class BoxExtremeInput(val pair: MarketPair, val box: PremiumBox, val close: BigDecimal, val barAt: Instant)

/** 방향별 극단 상태. 마지막 알림 시각만 쓴다. */
data class BoxExtremeStates(val high: MarketAlertState, val low: MarketAlertState)

/**
 * 30일 박스 밖 극단 판정(#162 design C2~C5). 기준은 그날 저장된 박스의 high·low 고정(C3) — 그날 갱신된 값은 반영하지 않는다.
 * 방향별 독립 쿨다운. 포지션과 무관하다.
 */
object BoxExtremePolicy {
    fun decide(input: BoxExtremeInput, states: BoxExtremeStates, cooldown: Duration, now: Instant): MarketDecision {
        val pairKey = MarketKeys.pairKey(input.pair)
        MarketKeys.requireKey(states.high, MarketKeys.boxExtreme(pairKey, MarketDirection.UP))
        MarketKeys.requireKey(states.low, MarketKeys.boxExtreme(pairKey, MarketDirection.DOWN))
        require(input.box.pair == input.pair) { "box pair must match the input pair." }

        val next = mutableListOf<MarketAlertState>()
        val notices = mutableListOf<MarketNotice>()
        for (direction in MarketDirection.entries) {
            val up = direction == MarketDirection.UP
            val state = if (up) states.high else states.low
            val broken = if (up) input.close > input.box.high else input.close < input.box.low
            if (broken && cooledDown(state, cooldown, now)) {
                next += state.copy(lastNotifiedAt = now)
                notices += MarketNotice.BoxExtreme(input.pair, now, input.box, direction, input.close, input.barAt, cooldown)
            }
        }
        return if (notices.isEmpty()) MarketDecision.NONE else MarketDecision(next, notices)
    }

    private fun cooledDown(state: MarketAlertState, cooldown: Duration, now: Instant): Boolean {
        val last = state.lastNotifiedAt ?: return true
        return Duration.between(last, now) >= cooldown
    }
}
