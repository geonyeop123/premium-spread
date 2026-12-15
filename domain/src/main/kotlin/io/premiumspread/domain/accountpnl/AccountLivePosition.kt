package io.premiumspread.domain.accountpnl

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Duration
import java.time.Instant

/** 건의 사건 한 줄과 그 순번. */
data class RecordedPositionEvent(val seq: Int, val event: PositionEvent) {
    override fun toString(): String = "RecordedPositionEvent(seq=$seq, type=${event.type})"
}

/**
 * 실계정 열린 포지션 조회의 원재료 (#198 design D6). 여러 테이블을 **한 읽기 트랜잭션**에서 읽어 infrastructure 가 조합한다.
 *
 * - [openEpisode] 가 있으면 보유 중: [holding] 은 그 건의 최신 HOLDING 관측(없을 수 있다), [breakdown]·[foreignLeg] 는 같은 관측 키의 행.
 *   [events] 는 그 건의 사건(seq 오름차순), [guard]·[liquidation] 은 monitor state(행이 없으면 null).
 * - 없으면 보유 없음: [reentry] 는 최신 FLAT 관측, [lastClosed] 는 마지막 CLOSED 건(`closed_at DESC, id DESC`).
 * - [latest] 는 `account_pnl_latest`(현금). 보유 여부와 무관하다.
 */
data class AccountLiveSnapshot(
    val openEpisode: OpenEpisodeRef?,
    val holding: PositionObservation?,
    val breakdown: PositionObservationBreakdown?,
    val foreignLeg: ForeignLegObservation?,
    val events: List<RecordedPositionEvent>,
    val guard: PositionGuardState?,
    val liquidation: LiquidationProximityState?,
    val latest: AccountPnlLatest?,
    val reentry: PositionObservation?,
    val lastClosed: LedgerEpisode?,
) {
    override fun toString(): String = "AccountLiveSnapshot(openEpisode=$openEpisode)"
}

/** 열린 건 관측 시계열의 한 점. */
data class AccountLivePoint(
    val observedAt: Instant,
    val netKrw: BigDecimal,
    val netPercent: BigDecimal,
    val premiumGapPercentPoint: BigDecimal,
) {
    override fun toString(): String = "AccountLivePoint(observedAt=$observedAt)"
}

/** 실계정 열린 포지션 조회 port (#198 design D6). 읽기 전용. */
interface AccountLivePositionReadPort {
    /** 지금 상태의 원재료. 여러 SELECT 를 한 읽기 트랜잭션에서 읽는다. */
    fun live(): AccountLiveSnapshot

    /** [episodeId] 의 HOLDING 관측 중 `[from, to)`, `from` 기준 [bucketSeconds] 버킷마다 마지막 한 점, 시각 오름차순. */
    fun series(episodeId: Long, from: Instant, to: Instant, bucketSeconds: Long): List<AccountLivePoint>
}

enum class AccountLiveState { HOLDING, FLAT }

enum class HedgeStatus { HEDGED, UNHEDGED, BROKEN }

/**
 * 화면용 열린 포지션 모델 (#198 design D4·D5·D7). [of] 가 순수 계산이다.
 *
 * KRW 표시값은 scale 0 HALF_UP(`AccountPnlLatest.computed` 와 같은 규칙)이다. 세 막대의 비용은 잔차
 * (`costKrw = netKrw − koreaPnlKrw − foreignPnlKrw`)라 세 막대의 합이 표시 순손익과 정확히 같다.
 * 비용 상세는 각각 반올림해 그 합이 `costKrw` 와 몇 원 다를 수 있다. 실계정 값이므로 toString 은 상태만.
 */
data class AccountLivePosition(
    val state: AccountLiveState,
    val asOf: Instant,
    val cash: Cash?,
    val holding: Holding?,
    val flat: Flat?,
) {
    override fun toString(): String = "AccountLivePosition(state=$state, asOf=$asOf)"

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
        val hedgeStatus: HedgeStatus,
        val observation: Observation?,
        val events: List<RecordedPositionEvent>,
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
        val marginType: ForeignPerpMarginType?,
        val markPrice: BigDecimal?,
        val liquidationPrice: BigDecimal?,
        val liquidationProgressPercent: BigDecimal?,
        val nextAlertLevel: Int?,
        val isolatedMargin: BigDecimal?,
        val maintMargin: BigDecimal?,
    ) {
        override fun toString(): String = "Risk(nextAlertLevel=$nextAlertLevel)"
    }

    data class Flat(val lastClosed: LastClosed?, val reentryPremium: Premium?)

    data class LastClosed(
        val episodeId: Long,
        val openedAt: Instant,
        val closedAt: Instant?,
        val ledgerState: LedgerState,
        val koreaKrw: BigDecimal?,
        val foreignKrw: BigDecimal?,
        val costKrw: BigDecimal?,
        val totalKrw: BigDecimal?,
    ) {
        override fun toString(): String = "LastClosed(episodeId=$episodeId, ledgerState=$ledgerState)"
    }

    companion object {
        /** 관측 나이가 이보다 길면 stale — 60초 회차 3번. */
        val STALE_AFTER: Duration = Duration.ofSeconds(180)

        /** V34 `foreign_entry_price` 열 scale. */
        private const val ENTRY_SCALE = 8

        fun of(snapshot: AccountLiveSnapshot, now: Instant): AccountLivePosition {
            val cash = snapshot.latest?.let {
                Cash(it.cash.bithumbKrwBalance, it.cash.binanceAvailableUsdt, it.cash.bithumbUsdtPriceKrw, it.calculatedAt)
            }
            val open = snapshot.openEpisode
            return if (open != null) {
                AccountLivePosition(AccountLiveState.HOLDING, now, cash, holding(open, snapshot, now), null)
            } else {
                val flat = Flat(snapshot.lastClosed?.let(::lastClosed), snapshot.reentry?.let(::premium))
                AccountLivePosition(AccountLiveState.FLAT, now, cash, null, flat)
            }
        }

        private fun holding(open: OpenEpisodeRef, snapshot: AccountLiveSnapshot, now: Instant): Holding {
            val observation = snapshot.holding?.let { observation(it, snapshot, now) }
            return Holding(open.id, open.openedAt, hedgeStatus(open, snapshot), observation, snapshot.events)
        }

        private fun observation(o: PositionObservation, snapshot: AccountLiveSnapshot, now: Instant): Observation {
            val netKrw = requireNotNull(o.netKrw) { "holding observation must carry netKrw." }
            val netPercent = requireNotNull(o.netPercent) { "holding observation must carry netPercent." }
            val breakdown = snapshot.breakdown
            return Observation(
                observedAt = o.observedAt,
                stale = Duration.between(o.observedAt, now) > STALE_AFTER,
                netKrw = netKrw,
                netPercent = netPercent,
                fxRate = o.fxRate,
                premium = premium(o),
                breakdown = breakdown?.let { breakdown(o, netKrw, it) },
                risk = snapshot.foreignLeg?.let { risk(it, breakdown?.foreignEntryPrice, alertedLevel(snapshot, breakdown)) },
            )
        }

        private fun premium(o: PositionObservation) =
            Premium(o.entryPremiumPercent, o.currentPremiumPercent, o.premiumGapPercentPoint, o.observedAt)

        private fun breakdown(o: PositionObservation, netKrw: BigDecimal, b: PositionObservationBreakdown): Breakdown {
            val fx = o.fxRate
            val koreaPnl = round0(b.koreaPnlKrw)
            val foreignPnl = round0(b.foreignPnlUsdt.multiply(fx))
            return Breakdown(
                koreaPnlKrw = koreaPnl,
                foreignPnlKrw = foreignPnl,
                costKrw = netKrw.subtract(koreaPnl).subtract(foreignPnl),
                grossKrw = koreaPnl.add(foreignPnl),
                koreaValueKrw = round0(o.koreaExitPrice.multiply(b.koreaQuantity)),
                costs = Costs(
                    koreaEntryFeeKrw = b.koreaEntryFeeKrw?.let(::round0),
                    foreignEntryFeeKrw = b.foreignEntryFeeUsdt?.let { round0(it.multiply(fx)) },
                    koreaExitFeeKrw = round0(b.koreaExitFeeKrw),
                    foreignExitFeeKrw = round0(b.foreignExitFeeUsdt.multiply(fx)),
                    fundingKrw = b.fundingUsdt?.let { round0(it.multiply(fx)) },
                    koreaEntryFeeUnrecovered = b.koreaEntryFeeKrw == null,
                    foreignEntryFeeUnrecovered = b.foreignEntryFeeUsdt == null,
                    fundingUnrecovered = b.fundingUsdt == null,
                ),
                korea = KoreaLeg(b.koreaQuantity, b.koreaAveragePrice, o.koreaExitPrice, koreaPnl),
                foreign = ForeignLeg(
                    quantity = b.foreignQuantity,
                    entryPrice = b.foreignEntryPrice,
                    exitPrice = o.foreignExitPrice,
                    pnlUsdt = b.foreignPnlUsdt,
                    pnlKrw = foreignPnl,
                    entryFeeUsdt = b.foreignEntryFeeUsdt,
                    exitFeeUsdt = b.foreignExitFeeUsdt,
                    fundingUsdt = b.fundingUsdt,
                ),
            )
        }

        /** 진행률은 숏·청산가가 진입가 위일 때만(design D5). 진입가는 같은 관측의 분해 행에서 온다. */
        private fun risk(leg: ForeignLegObservation, entry: BigDecimal?, alertedLevel: Int): Risk {
            val mark = leg.markPrice
            val liquidation = leg.liquidationPrice
            val progress = progress(entry, mark, liquidation)
            return Risk(
                leverage = leg.leverage,
                marginType = leg.marginType,
                markPrice = mark,
                liquidationPrice = liquidation,
                liquidationProgressPercent = progress,
                nextAlertLevel = LiquidationProximityPolicy.BOUNDARIES.firstOrNull { it > alertedLevel },
                isolatedMargin = leg.isolatedMargin,
                maintMargin = leg.maintMargin,
            )
        }

        /**
         * 표시 중인 포지션에 대해 이미 알린 경계. 저장 단계가 **숏이고 진입가가 같을 때만** 그 level 을 쓰고,
         * 다르거나 상태가 없으면 0 — 포지션이 바뀐 직후 이전 포지션의 단계(예: 95)로 "다음 단계 없음" 을 보이지 않는다.
         *
         * 저장 진입가는 거래소 원문이다. 마지막 사건의 바이낸스 진입가(원문)와 먼저 compareTo 하고, 사건이 없으면
         * 분해 행 진입가(DECIMAL scale 8, HALF_UP 저장)와 같은 scale 로 맞춰 대조한다 — 8자리를 넘는 평균가가 늘 다르게 나오지 않게.
         */
        private fun alertedLevel(snapshot: AccountLiveSnapshot, breakdown: PositionObservationBreakdown?): Int {
            val state = snapshot.liquidation ?: return 0
            val storedEntry = state.entryPrice ?: return 0
            if (state.side != PerpSide.SHORT) return 0
            val eventEntry = snapshot.events.maxByOrNull { it.seq }?.event?.legs?.foreign?.entryPrice
            val same = when {
                eventEntry != null -> storedEntry.compareTo(eventEntry) == 0

                breakdown != null ->
                    storedEntry.setScale(ENTRY_SCALE, RoundingMode.HALF_UP).compareTo(breakdown.foreignEntryPrice) == 0

                else -> false
            }
            return if (same) state.level ?: 0 else 0
        }

        private fun progress(entry: BigDecimal?, mark: BigDecimal?, liquidation: BigDecimal?): BigDecimal? {
            if (entry == null || mark == null || liquidation == null) return null
            return if (liquidation > entry) LiquidationProximityPolicy.progress(entry, mark, liquidation) else null
        }

        private fun hedgeStatus(open: OpenEpisodeRef, snapshot: AccountLiveSnapshot): HedgeStatus {
            val guard = snapshot.guard
            if (guard != null && guard.episodeId == open.id) {
                return when {
                    guard.unhedgedRounds == 0 -> HedgeStatus.HEDGED
                    guard.hedgeBrokenSent -> HedgeStatus.BROKEN
                    else -> HedgeStatus.UNHEDGED
                }
            }
            val last = snapshot.events.maxByOrNull { it.seq } ?: return HedgeStatus.UNHEDGED
            return if (last.event.hedged) HedgeStatus.HEDGED else HedgeStatus.UNHEDGED
        }

        /** 장부 값 막대. CONFIRMED 이고 필요한 값이 모두 있을 때만 채운다(design D6). */
        private fun lastClosed(e: LedgerEpisode): LastClosed {
            val empty = LastClosed(e.id, e.openedAt, e.closedAt, e.ledgerState, null, null, null, null)
            val values = listOf(e.koreaRealizedKrw, e.foreignRealizedPnlUsdt, e.fxRate, e.totalRealizedKrw)
            if (e.ledgerState != LedgerState.CONFIRMED || values.any { it == null }) return empty
            val (korea, foreign, fx, total) = values.map { requireNotNull(it) }
            val koreaKrw = round0(korea)
            val foreignKrw = round0(foreign.multiply(fx))
            return empty.copy(
                koreaKrw = koreaKrw,
                foreignKrw = foreignKrw,
                costKrw = total.subtract(koreaKrw).subtract(foreignKrw),
                totalKrw = total,
            )
        }

        private fun round0(value: BigDecimal): BigDecimal = value.setScale(0, RoundingMode.HALF_UP)
    }
}

/**
 * 시계열 조회 창 (#198 design D2). 기본 `[openedAt, now)`, 주어진 범위는 열린 건 구간 `[openedAt, now)` 와 교집합이다.
 * 버킷 = `max(60초, ceil(길이 / 1440))` — 최대 1440점.
 */
data class AccountLiveSeriesWindow(val from: Instant, val to: Instant, val bucketSeconds: Long) {
    val empty: Boolean get() = !to.isAfter(from)

    companion object {
        const val MAX_POINTS: Long = 1440
        const val MIN_BUCKET_SECONDS: Long = 60

        fun of(openedAt: Instant, from: Instant?, to: Instant?, now: Instant): AccountLiveSeriesWindow {
            val start = if (from == null || from.isBefore(openedAt)) openedAt else from
            val requestedEnd = if (to == null || to.isAfter(now)) now else to
            // 교집합이 비면 [start, start) — 응답에 from > to 가 나가지 않게 한다.
            val end = if (requestedEnd.isBefore(start)) start else requestedEnd
            // 소수 초는 올린다 — 잘라 내면 하루를 막 넘긴 범위가 60초 버킷으로 1441점이 될 수 있다.
            val duration = Duration.between(start, end)
            val length = if (duration.isNegative) 0 else duration.seconds + if (duration.nano > 0) 1 else 0
            val bucket = maxOf(MIN_BUCKET_SECONDS, (length + MAX_POINTS - 1) / MAX_POINTS)
            return AccountLiveSeriesWindow(start, end, bucket)
        }
    }
}
