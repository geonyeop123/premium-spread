package io.premiumspread.interfaces.api.accountpnl

import io.premiumspread.application.accountpnl.AccountLivePositionResult
import java.math.BigDecimal
import java.time.Instant

/**
 * 실계정 열린 포지션 응답 DTO (#198 design D7, `.ai/rules/naming.md` inner class 패턴).
 *
 * - NULL 은 JSON `null` 그대로 낸다(필드를 빼지 않는다). 분해 행이 없는 관측(V34 이전)은 `breakdown: null` 이다.
 * - 금액·가격은 JSON number, 시각은 ISO-8601 `Instant`. 금액은 실계정 값이라 toString 에 넣지 않는다.
 */
class AccountLivePositionResponse private constructor() {

    data class Live(val state: String, val asOf: Instant, val cash: Cash?, val holding: Holding?, val flat: Flat?) {
        override fun toString(): String = "Live(state=$state, asOf=$asOf)"

        companion object {
            fun from(r: AccountLivePositionResult.Live): Live = Live(
                state = r.state,
                asOf = r.asOf,
                cash = r.cash?.let { Cash(it.bithumbKrwBalance, it.binanceAvailableUsdt, it.bithumbUsdtPriceKrw, it.observedAt) },
                holding = r.holding?.let(Holding::from),
                flat = r.flat?.let(Flat::from),
            )
        }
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

        companion object {
            fun from(r: AccountLivePositionResult.Holding): Holding = Holding(
                episodeId = r.episodeId,
                openedAt = r.openedAt,
                hedgeStatus = r.hedgeStatus,
                observation = r.observation?.let(Observation::from),
                events = r.events.map(Event::from),
            )
        }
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

        companion object {
            fun from(r: AccountLivePositionResult.Observation): Observation = Observation(
                observedAt = r.observedAt,
                stale = r.stale,
                netKrw = r.netKrw,
                netPercent = r.netPercent,
                fxRate = r.fxRate,
                premium = Premium.from(r.premium),
                breakdown = r.breakdown?.let(Breakdown::from),
                risk = r.risk?.let(Risk::from),
            )
        }
    }

    data class Premium(
        val entryPercent: BigDecimal,
        val currentPercent: BigDecimal,
        val gapPercentPoint: BigDecimal,
        val observedAt: Instant,
    ) {
        companion object {
            fun from(r: AccountLivePositionResult.Premium): Premium =
                Premium(r.entryPercent, r.currentPercent, r.gapPercentPoint, r.observedAt)
        }
    }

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

        companion object {
            fun from(r: AccountLivePositionResult.Breakdown): Breakdown = Breakdown(
                koreaPnlKrw = r.koreaPnlKrw,
                foreignPnlKrw = r.foreignPnlKrw,
                costKrw = r.costKrw,
                grossKrw = r.grossKrw,
                koreaValueKrw = r.koreaValueKrw,
                costs = r.costs.let {
                    Costs(
                        it.koreaEntryFeeKrw,
                        it.foreignEntryFeeKrw,
                        it.koreaExitFeeKrw,
                        it.foreignExitFeeKrw,
                        it.fundingKrw,
                        it.koreaEntryFeeUnrecovered,
                        it.foreignEntryFeeUnrecovered,
                        it.fundingUnrecovered,
                    )
                },
                korea = r.korea.let { KoreaLeg(it.quantity, it.averagePrice, it.exitPrice, it.pnlKrw) },
                foreign = r.foreign.let {
                    ForeignLeg(
                        it.quantity,
                        it.entryPrice,
                        it.exitPrice,
                        it.pnlUsdt,
                        it.pnlKrw,
                        it.entryFeeUsdt,
                        it.exitFeeUsdt,
                        it.fundingUsdt,
                    )
                },
            )
        }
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

        companion object {
            fun from(r: AccountLivePositionResult.Risk): Risk = Risk(
                leverage = r.leverage,
                marginType = r.marginType,
                markPrice = r.markPrice,
                liquidationPrice = r.liquidationPrice,
                liquidationProgressPercent = r.liquidationProgressPercent,
                nextAlertLevel = r.nextAlertLevel,
                isolatedMargin = r.isolatedMargin,
                maintMargin = r.maintMargin,
            )
        }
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

        companion object {
            fun from(r: AccountLivePositionResult.Event): Event = Event(
                seq = r.seq,
                type = r.type,
                occurredAt = r.occurredAt,
                koreaQuantity = r.koreaQuantity,
                koreaAveragePrice = r.koreaAveragePrice,
                foreignSignedQuantity = r.foreignSignedQuantity,
                foreignEntryPrice = r.foreignEntryPrice,
                hedged = r.hedged,
            )
        }
    }

    data class Flat(val lastClosed: LastClosed?, val reentryPremium: Premium?) {
        companion object {
            fun from(r: AccountLivePositionResult.Flat): Flat = Flat(
                lastClosed = r.lastClosed?.let {
                    LastClosed(
                        it.episodeId,
                        it.openedAt,
                        it.closedAt,
                        it.ledgerState,
                        it.koreaKrw,
                        it.foreignKrw,
                        it.costKrw,
                        it.totalKrw,
                    )
                },
                reentryPremium = r.reentryPremium?.let(Premium::from),
            )
        }
    }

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

    data class Series(
        val episodeId: Long?,
        val from: Instant?,
        val to: Instant?,
        val bucketSeconds: Long?,
        val points: List<Point>,
    ) {
        override fun toString(): String = "Series(episodeId=$episodeId, points=${points.size})"

        companion object {
            fun from(r: AccountLivePositionResult.Series): Series = Series(
                episodeId = r.episodeId,
                from = r.from,
                to = r.to,
                bucketSeconds = r.bucketSeconds,
                points = r.points.map { Point(it.observedAt, it.netKrw, it.netPercent, it.premiumGapPercentPoint) },
            )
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
