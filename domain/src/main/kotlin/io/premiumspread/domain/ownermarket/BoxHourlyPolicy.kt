package io.premiumspread.domain.ownermarket

import io.premiumspread.domain.accountpnl.AccountPnlLatest
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.premium.PremiumAggregationSnapshot
import io.premiumspread.domain.premium.PremiumSnapshot
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** 직전 1시간 `[from, from+1h)` 의 분봉 OHLC. */
data class HourBar(val from: Instant, val open: BigDecimal, val high: BigDecimal, val low: BigDecimal, val close: BigDecimal)

/**
 * 읽기에 성공한 정시 보고 입력. box null = 박스 없음, currentRate null = 현재 김프 모름, lastHour null = 집계 부족,
 * pnl null = 최신값 행 없음, openedAt null = 열린 에피소드 모름.
 */
data class BoxHourlyInput(
    val box: PremiumBox?,
    val currentRate: BigDecimal?,
    val lastHour: HourBar?,
    val pnl: AccountPnlLatest?,
    val openedAt: Instant?,
)

/** 박스 시간당 알람(#185). 정시(zone 기준)마다 1회, 늦게 깨도 그 시간 1건. */
object BoxHourlyPolicy {
    /** 직전 마지막 분봉이나 현재 김프가 아직 없을 때 기다려 주는 최대 시간. */
    val READY_GRACE: Duration = Duration.ofMinutes(5)

    private const val BARS_PER_HOUR = 60
    private val ONE_HOUR: Duration = Duration.ofHours(1)
    private val ONE_MINUTE: Duration = Duration.ofMinutes(1)

    /** 이번 시간에 아직 보내지 않았는가. 입력 읽기 전에 부른다. key 는 검사하지 않는다. */
    fun due(state: MarketAlertState, now: Instant, zone: ZoneId): Boolean {
        val last = state.lastNotifiedAt ?: return true
        return floorHour(last, zone) < floorHour(now, zone)
    }

    /** 직전 마지막 분봉(정시 − 1분)이 있으면 참. */
    fun lastBarReady(minutes: List<PremiumAggregationSnapshot>?, now: Instant, zone: ZoneId): Boolean {
        val lastBarAt = floorHour(now, zone).minus(ONE_MINUTE)
        return minutes?.any { it.observedAt == lastBarAt } == true
    }

    /**
     * 직전 마지막 분봉이 있고 신선한 [current] 가 있거나, 정시 + 유예가 지났을 때만 참.
     * [current] 는 호출자가 이미 신선도를 거른 값이다. 유예가 지나면 current 가 없어도 참이라 '확인 불가'로 나간다.
     */
    fun ready(minutes: List<PremiumAggregationSnapshot>?, current: PremiumSnapshot?, now: Instant, zone: ZoneId): Boolean {
        val hour = floorHour(now, zone)
        return (lastBarReady(minutes, now, zone) && current != null) || now >= hour.plus(READY_GRACE)
    }

    /** `[정시 − 1h, 정시)` 분봉이 80%(48개) 이상일 때만 OHLC. 아니면 null. */
    fun lastHour(minutes: List<PremiumAggregationSnapshot>?, now: Instant, zone: ZoneId): HourBar? {
        val to = floorHour(now, zone)
        val from = to.minus(ONE_HOUR)
        val bars = minutes.orEmpty().filter { it.observedAt >= from && it.observedAt < to }.sortedBy { it.observedAt }
        if (bars.isEmpty() || !MarketEvidence.sufficient(bars.size, BARS_PER_HOUR)) return null
        return HourBar(from, bars.first().open, bars.maxOf { it.high }, bars.minOf { it.low }, bars.last().close)
    }

    /** due·ready 가 참이고 입력 읽기가 모두 예외 없이 끝났을 때만 부른다. */
    fun decide(
        state: MarketAlertState,
        pair: MarketPair,
        input: BoxHourlyInput,
        settings: MarketAlertSettings,
        now: Instant,
        zone: ZoneId,
    ): MarketDecision {
        MarketKeys.requireKey(state, MarketKeys.boxHourly(MarketKeys.pairKey(pair)))
        val notice = MarketNotice.BoxHourly(
            pair,
            now,
            floorHour(now, zone),
            input.box,
            input.currentRate,
            input.lastHour,
            DailySummaryPolicy.summaryPnl(input.pnl, settings, now),
            input.openedAt,
        )
        return MarketDecision(listOf(state.copy(lastNotifiedAt = now)), listOf(notice))
    }

    /**
     * 설정 zone 기준으로 정시를 내리지만 분 창(`MarketWindows`)은 UTC 정시에서 시작한다.
     * 오프셋이 정수 시간인 zone(예: Asia/Seoul)을 전제하며, 30분 오프셋 zone 은 마지막 1시간 분봉이 잘릴 수 있다.
     */
    private fun floorHour(at: Instant, zone: ZoneId): Instant = at.atZone(zone).truncatedTo(ChronoUnit.HOURS).toInstant()
}
