package io.premiumspread.application.accountpnl

import java.math.BigDecimal
import java.time.Instant

/**
 * 실계정 열린 포지션 조회 결과 (#198 design D7). 금액은 실계정 값이라 toString 에 넣지 않는다.
 *
 * Facade 공개 계약이라 Domain 타입을 노출하지 않는다(root `architectureTest`) — enum 은 이름 문자열로 싣고
 * Domain → Result 변환은 Facade 파일의 private 함수가 한다.
 */
class AccountLivePositionResult private constructor() {

    data class Live(val state: String, val asOf: Instant, val cash: Cash?, val holding: Holding?, val flat: Flat?) {
        override fun toString(): String = "Live(state=$state, asOf=$asOf)"
    }

    data class Cash(
        val bithumbKrwBalance: BigDecimal?,
        val binanceAvailableUsdt: BigDecimal?,
        val bithumbUsdtPriceKrw: BigDecimal?,
        val observedAt: Instant,
    ) {
        override fun toString(): String = "Cash(observedAt=$observedAt)"
    }

    data class Holding(
        val episodeId: Long,
        val openedAt: Instant,
        val hedgeStatus: String,
        val observation: Observation?,
        val events: List<Event>,
    ) {
        override fun toString(): String = "Holding(episodeId=$episodeId, hedgeStatus=$hedgeStatus)"
    }

    data class Observation(
        val observedAt: Instant,
        val stale: Boolean,
        val netKrw: BigDecimal,
        val netPercent: BigDecimal,
        val fxRate: BigDecimal,
        val premium: Premium,
        val breakdown: Breakdown?,
        val risk: Risk?,
    ) {
        override fun toString(): String = "Observation(observedAt=$observedAt, stale=$stale)"
    }

    data class Premium(
        val entryPercent: BigDecimal,
        val currentPercent: BigDecimal,
        val gapPercentPoint: BigDecimal,
        val observedAt: Instant,
    )

    @Suppress("LongParameterList")
    data class Breakdown(
        val koreaPnlKrw: BigDecimal,
        val foreignPnlKrw: BigDecimal,
        val costKrw: BigDecimal,
        val grossKrw: BigDecimal,
        val koreaValueKrw: BigDecimal,
        val costs: Costs,
        val korea: KoreaLeg,
        val foreign: ForeignLeg,
    ) {
        override fun toString(): String = "Breakdown"
    }

    @Suppress("LongParameterList")
    data class Costs(
        val koreaEntryFeeKrw: BigDecimal?,
        val foreignEntryFeeKrw: BigDecimal?,
        val koreaExitFeeKrw: BigDecimal,
        val foreignExitFeeKrw: BigDecimal,
        val fundingKrw: BigDecimal?,
        val koreaEntryFeeUnrecovered: Boolean,
        val foreignEntryFeeUnrecovered: Boolean,
        val fundingUnrecovered: Boolean,
    ) {
        override fun toString(): String = "Costs"
    }

    data class KoreaLeg(
        val quantity: BigDecimal,
        val averagePrice: BigDecimal,
        val exitPrice: BigDecimal,
        val pnlKrw: BigDecimal,
    ) {
        override fun toString(): String = "KoreaLeg"
    }

    @Suppress("LongParameterList")
    data class ForeignLeg(
        val quantity: BigDecimal,
        val entryPrice: BigDecimal,
        val exitPrice: BigDecimal,
        val pnlUsdt: BigDecimal,
        val pnlKrw: BigDecimal,
        val entryFeeUsdt: BigDecimal?,
        val exitFeeUsdt: BigDecimal,
        val fundingUsdt: BigDecimal?,
    ) {
        override fun toString(): String = "ForeignLeg"
    }

    @Suppress("LongParameterList")
    data class Risk(
        val leverage: Int?,
        val marginType: String?,
        val markPrice: BigDecimal?,
        val liquidationPrice: BigDecimal?,
        val liquidationProgressPercent: BigDecimal?,
        val nextAlertLevel: Int?,
        val isolatedMargin: BigDecimal?,
        val maintMargin: BigDecimal?,
    ) {
        override fun toString(): String = "Risk(nextAlertLevel=$nextAlertLevel)"
    }

    @Suppress("LongParameterList")
    data class Event(
        val seq: Int,
        val type: String,
        val occurredAt: Instant,
        val koreaQuantity: BigDecimal,
        val koreaAveragePrice: BigDecimal,
        val foreignSignedQuantity: BigDecimal,
        val foreignEntryPrice: BigDecimal,
        val hedged: Boolean,
    ) {
        override fun toString(): String = "Event(seq=$seq, type=$type)"
    }

    data class Flat(val lastClosed: LastClosed?, val reentryPremium: Premium?)

    @Suppress("LongParameterList")
    data class LastClosed(
        val episodeId: Long,
        val openedAt: Instant,
        val closedAt: Instant?,
        val ledgerState: String,
        val koreaKrw: BigDecimal?,
        val foreignKrw: BigDecimal?,
        val costKrw: BigDecimal?,
        val totalKrw: BigDecimal?,
    ) {
        override fun toString(): String = "LastClosed(episodeId=$episodeId, ledgerState=$ledgerState)"
    }

    /** 열린 건이 없으면 [episodeId]·[from]·[to]·[bucketSeconds] 가 null 이고 [points] 는 비어 있다. */
    data class Series(
        val episodeId: Long?,
        val from: Instant?,
        val to: Instant?,
        val bucketSeconds: Long?,
        val points: List<Point>,
    ) {
        override fun toString(): String = "Series(episodeId=$episodeId, points=${points.size})"

        companion object {
            val NO_OPEN_EPISODE = Series(null, null, null, null, emptyList())
        }
    }

    data class Point(
        val observedAt: Instant,
        val netKrw: BigDecimal,
        val netPercent: BigDecimal,
        val premiumGapPercentPoint: BigDecimal,
    ) {
        override fun toString(): String = "Point(observedAt=$observedAt)"
    }
}
