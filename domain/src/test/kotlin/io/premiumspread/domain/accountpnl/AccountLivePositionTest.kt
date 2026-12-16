package io.premiumspread.domain.accountpnl

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant

/** #198 dod AC6 — 조회 모델의 순수 계산(design D4·D5, 신선도 180초, 시계열 창 D2). 기대값은 손으로 전개한 상수다. */
class AccountLivePositionTest {

    private val openedAt = Instant.parse("2026-12-15T01:12:00Z")
    private val observedAt = Instant.parse("2026-12-15T02:17:48Z")
    private val now = observedAt.plusSeconds(30)
    private val fx = BigDecimal("1328.4")

    private fun observation(netKrw: String = "37722", at: Instant = observedAt) = PositionObservation(
        kind = PositionObservationKind.HOLDING,
        observedAt = at,
        netPercent = BigDecimal("0.14"),
        netKrw = BigDecimal(netKrw),
        currentPremiumPercent = BigDecimal("1.62"),
        entryPremiumPercent = BigDecimal("1.30"),
        premiumGapPercentPoint = BigDecimal("0.32"),
        fxRate = fx,
        koreaExitPrice = BigDecimal("61533641"),
        foreignExitPrice = BigDecimal("45485.56"),
    )

    private fun breakdown(
        koreaEntryFee: BigDecimal? = BigDecimal("10852.4"),
        foreignEntryFee: BigDecimal? = BigDecimal("10.07"),
        funding: BigDecimal? = BigDecimal.ZERO,
    ) = PositionObservationBreakdown(
        koreaQuantity = BigDecimal("0.441"),
        koreaAveragePrice = BigDecimal("61510000"),
        foreignQuantity = BigDecimal("0.441"),
        foreignEntryPrice = BigDecimal("45614.6"),
        koreaPnlKrw = BigDecimal("10425.681"),
        foreignPnlUsdt = BigDecimal("56.90664"),
        koreaEntryFeeKrw = koreaEntryFee,
        foreignEntryFeeUsdt = foreignEntryFee,
        koreaExitFeeKrw = BigDecimal("10854.5"),
        foreignExitFeeUsdt = BigDecimal("10.0296"),
        fundingUsdt = funding,
    )

    private fun foreignLeg(mark: String = "45490.57", liquidation: String? = "60554.44") = ForeignLegObservation(
        leverage = 3,
        marginType = ForeignPerpMarginType.ISOLATED,
        liquidationPrice = liquidation?.let(::BigDecimal),
        markPrice = BigDecimal(mark),
        isolatedMargin = BigDecimal("6750.0"),
        maintMargin = BigDecimal("80.2"),
        entryCommissionUsdt = BigDecimal("10.07"),
        fundingUsdt = BigDecimal.ZERO,
    )

    private fun event(seq: Int, hedged: Boolean) = RecordedPositionEvent(
        seq = seq,
        event = PositionEvent(
            type = if (seq == 1) PositionEventType.OPENED else PositionEventType.INCREASED,
            legs = PositionLegs(
                KoreaLeg.of(BigDecimal("0.441"), BigDecimal("61510000")),
                ForeignLeg.of(BigDecimal("-0.441"), BigDecimal("45614.6")),
            ),
            hedged = hedged,
            source = ForeignPerpPositionSource.EXCHANGE_API,
            occurredAt = openedAt.plusSeconds(60L * seq),
        ),
    )

    private fun holdingSnapshot(
        observation: PositionObservation? = observation(),
        breakdown: PositionObservationBreakdown? = breakdown(),
        foreignLeg: ForeignLegObservation? = foreignLeg(),
        events: List<RecordedPositionEvent> = listOf(event(1, true), event(2, true)),
        guard: PositionGuardState? = PositionGuardState(EPISODE_ID, 0, false, false, null),
        liquidation: LiquidationProximityState? = shortAt(0),
    ) = AccountLiveSnapshot(
        openEpisode = OpenEpisodeRef(EPISODE_ID, openedAt),
        holding = observation,
        breakdown = breakdown,
        foreignLeg = foreignLeg,
        events = events,
        guard = guard,
        liquidation = liquidation,
        latest = null,
        reentry = null,
        lastClosed = null,
    )

    /** 표시 관측과 같은 숏·진입가(45614.6, scale 만 다름)의 저장 단계. */
    private fun shortAt(level: Int, entry: String = "45614.60000000", side: PerpSide = PerpSide.SHORT) =
        LiquidationProximityState(side, BigDecimal(entry), level)

    private fun live(snapshot: AccountLiveSnapshot = holdingSnapshot(), at: Instant = now) =
        AccountLivePosition.of(snapshot, at)

    // ---- (a) 세 막대 합 = 순손익 ----

    @Test
    fun `빗썸 바이낸스 비용 세 막대는 정수 원이고 합이 순손익과 같다`() {
        val b = live().holding!!.observation!!.breakdown!!

        assertThat(b.koreaPnlKrw).isEqualByComparingTo("10426") // round0(10425.681)
        assertThat(b.foreignPnlKrw).isEqualByComparingTo("75595") // round0(56.90664 × 1328.4 = 75594.780576)
        assertThat(b.costKrw).isEqualByComparingTo("-48299") // 37722 − 10426 − 75595
        assertThat(b.koreaPnlKrw + b.foreignPnlKrw + b.costKrw).isEqualByComparingTo("37722")
        assertThat(b.grossKrw).isEqualByComparingTo("86021")
        assertThat(b.koreaValueKrw).isEqualByComparingTo("27136336") // round0(61533641 × 0.441 = 27136335.681)
    }

    @Test
    fun `비용 상세는 각각 정수 원으로 반올림하고 미확보는 null 과 플래그다`() {
        val costs = live().holding!!.observation!!.breakdown!!.costs

        assertThat(costs.koreaEntryFeeKrw).isEqualByComparingTo("10852")
        assertThat(costs.foreignEntryFeeKrw).isEqualByComparingTo("13377") // round0(10.07 × 1328.4 = 13376.988)
        assertThat(costs.koreaExitFeeKrw).isEqualByComparingTo("10855") // round0(10854.5) HALF_UP
        assertThat(costs.foreignExitFeeKrw).isEqualByComparingTo("13323") // round0(10.0296 × 1328.4 = 13323.32064)
        assertThat(costs.fundingKrw).isEqualByComparingTo("0")
        assertThat(costs.koreaEntryFeeUnrecovered).isFalse()

        val unrecovered = live(holdingSnapshot(breakdown = breakdown(null, null, null)))
            .holding!!.observation!!.breakdown!!.costs
        assertThat(unrecovered.koreaEntryFeeKrw).isNull()
        assertThat(unrecovered.foreignEntryFeeKrw).isNull()
        assertThat(unrecovered.fundingKrw).isNull()
        assertThat(unrecovered.koreaEntryFeeUnrecovered).isTrue()
        assertThat(unrecovered.foreignEntryFeeUnrecovered).isTrue()
        assertThat(unrecovered.fundingUnrecovered).isTrue()
    }

    @Test
    fun `leg 표는 수량 평균가 정리 예상가 손익을 준다`() {
        val b = live().holding!!.observation!!.breakdown!!

        assertThat(b.korea.quantity).isEqualByComparingTo("0.441")
        assertThat(b.korea.averagePrice).isEqualByComparingTo("61510000")
        assertThat(b.korea.exitPrice).isEqualByComparingTo("61533641")
        assertThat(b.korea.pnlKrw).isEqualByComparingTo("10426")
        assertThat(b.foreign.quantity).isEqualByComparingTo("0.441")
        assertThat(b.foreign.entryPrice).isEqualByComparingTo("45614.6")
        assertThat(b.foreign.exitPrice).isEqualByComparingTo("45485.56")
        assertThat(b.foreign.pnlUsdt).isEqualByComparingTo("56.90664")
        assertThat(b.foreign.pnlKrw).isEqualByComparingTo("75595")
        assertThat(b.foreign.entryFeeUsdt).isEqualByComparingTo("10.07")
        assertThat(b.foreign.exitFeeUsdt).isEqualByComparingTo("10.0296")
        assertThat(b.foreign.fundingUsdt).isEqualByComparingTo("0")
    }

    @Test
    fun `분해 행이 없는 관측은 breakdown 이 null 이고 순손익과 김프는 그대로 준다`() {
        val observation = live(holdingSnapshot(breakdown = null)).holding!!.observation!!

        assertThat(observation.breakdown).isNull()
        assertThat(observation.netKrw).isEqualByComparingTo("37722")
        assertThat(observation.premium.gapPercentPoint).isEqualByComparingTo("0.32")
        // 진행률은 분해 행의 진입가가 필요하다
        assertThat(observation.risk!!.liquidationProgressPercent).isNull()
    }

    // ---- (b)(c) 강제청산 진행률·다음 알림 단계 ----

    @Test
    fun `진행률은 LiquidationProximityPolicy progress 값이고 청산가가 없거나 진입가 아래면 null 이다`() {
        val risk = live().holding!!.observation!!.risk!!
        val expected = LiquidationProximityPolicy.progress(
            BigDecimal("45614.6"),
            BigDecimal("45490.57"),
            BigDecimal("60554.44"),
        )
        assertThat(risk.liquidationProgressPercent).isEqualByComparingTo(expected)
        assertThat(risk.leverage).isEqualTo(3)
        assertThat(risk.marginType).isEqualTo(ForeignPerpMarginType.ISOLATED)
        assertThat(risk.markPrice).isEqualByComparingTo("45490.57")
        assertThat(risk.liquidationPrice).isEqualByComparingTo("60554.44")
        assertThat(risk.isolatedMargin).isEqualByComparingTo("6750.0")
        assertThat(risk.maintMargin).isEqualByComparingTo("80.2")

        assertThat(live(holdingSnapshot(foreignLeg = foreignLeg(liquidation = null))).holding!!.observation!!.risk!!.liquidationProgressPercent)
            .isNull()
        assertThat(live(holdingSnapshot(foreignLeg = foreignLeg(liquidation = "40000"))).holding!!.observation!!.risk!!.liquidationProgressPercent)
            .isNull()
    }

    @Test
    fun `다음 알림 단계는 저장 level 보다 큰 첫 경계이고 95 다음은 없다`() {
        fun next(state: LiquidationProximityState?) =
            live(holdingSnapshot(liquidation = state)).holding!!.observation!!.risk!!.nextAlertLevel

        assertThat(next(null)).isEqualTo(50)
        assertThat(next(LiquidationProximityState.INITIAL)).isEqualTo(50)
        assertThat(next(shortAt(0))).isEqualTo(50)
        assertThat(next(shortAt(50))).isEqualTo(60)
        assertThat(next(shortAt(90))).isEqualTo(95)
        assertThat(next(shortAt(95))).isNull()
    }

    @Test
    fun `저장 단계가 표시 포지션과 진입가나 방향이 다르면 이미 알린 경계를 0 으로 보고 다음 단계는 50 이다`() {
        fun next(state: LiquidationProximityState, breakdown: PositionObservationBreakdown? = breakdown()) =
            live(holdingSnapshot(liquidation = state, breakdown = breakdown)).holding!!.observation!!.risk!!.nextAlertLevel

        assertThat(next(shortAt(95, entry = "50000"))).isEqualTo(50) // 이전 포지션의 단계
        assertThat(next(shortAt(95, side = PerpSide.LONG))).isEqualTo(50)
        // 분해 행이 없어도 마지막 사건의 바이낸스 진입가(45614.6)와 대조한다
        assertThat(next(shortAt(90), breakdown = null)).isEqualTo(95)
        assertThat(next(shortAt(90, entry = "50000"), breakdown = null)).isEqualTo(50)
    }

    @Test
    fun `사건이 없으면 분해 행 진입가와 scale 8 로 맞춰 대조해 8자리를 넘는 원문 진입가도 같은 포지션으로 본다`() {
        fun next(entry: String, breakdownEntry: String) = live(
            holdingSnapshot(
                liquidation = shortAt(90, entry = entry),
                breakdown = breakdown().copy(foreignEntryPrice = BigDecimal(breakdownEntry)),
                events = emptyList(),
            ),
        ).holding!!.observation!!.risk!!.nextAlertLevel

        assertThat(next("83549.43333333333", "83549.43333333")).isEqualTo(95)
        assertThat(next("83549.5", "83549.43333333")).isEqualTo(50)
    }

    @Test
    fun `바이낸스 레그 관측이 없으면 risk 는 null 이다`() {
        assertThat(live(holdingSnapshot(foreignLeg = null)).holding!!.observation!!.risk).isNull()
    }

    // ---- (d) 헤지 상태 ----

    @Test
    fun `guard 가 열린 건이면 미헤지 0회는 HEDGED 발송했으면 BROKEN 그 밖은 UNHEDGED 다`() {
        fun status(guard: PositionGuardState) = live(holdingSnapshot(guard = guard)).holding!!.hedgeStatus

        assertThat(status(PositionGuardState(EPISODE_ID, 0, false, false, null))).isEqualTo(HedgeStatus.HEDGED)
        assertThat(status(PositionGuardState(EPISODE_ID, 1, false, false, null))).isEqualTo(HedgeStatus.UNHEDGED)
        assertThat(status(PositionGuardState(EPISODE_ID, 3, true, false, null))).isEqualTo(HedgeStatus.BROKEN)
    }

    @Test
    fun `guard 가 다른 건이거나 없으면 최신 event 의 hedged 를 따른다`() {
        val otherGuard = PositionGuardState(EPISODE_ID + 1, 5, true, false, null)
        val unhedgedLast = listOf(event(1, true), event(2, false))

        assertThat(live(holdingSnapshot(guard = otherGuard)).holding!!.hedgeStatus).isEqualTo(HedgeStatus.HEDGED)
        assertThat(live(holdingSnapshot(guard = null, events = unhedgedLast)).holding!!.hedgeStatus)
            .isEqualTo(HedgeStatus.UNHEDGED)
        assertThat(live(holdingSnapshot(guard = null, events = emptyList())).holding!!.hedgeStatus)
            .isEqualTo(HedgeStatus.UNHEDGED)
    }

    // ---- (e) 신선도 ----

    @Test
    fun `관측 나이가 180초를 넘으면 stale 이다`() {
        assertThat(live(at = observedAt.plusSeconds(180)).holding!!.observation!!.stale).isFalse()
        assertThat(live(at = observedAt.plusSeconds(181)).holding!!.observation!!.stale).isTrue()
    }

    // ---- 상태 조합 ----

    @Test
    fun `열린 건이 있으면 HOLDING 이고 관측이 아직 없으면 observation 이 null 이다`() {
        val result = live(holdingSnapshot(observation = null, breakdown = null, foreignLeg = null))

        assertThat(result.state).isEqualTo(AccountLiveState.HOLDING)
        assertThat(result.flat).isNull()
        assertThat(result.holding!!.episodeId).isEqualTo(EPISODE_ID)
        assertThat(result.holding!!.openedAt).isEqualTo(openedAt)
        assertThat(result.holding!!.observation).isNull()
        assertThat(result.holding!!.events.map { it.seq }).containsExactly(1, 2)
    }

    @Test
    fun `열린 건이 없으면 FLAT 이고 마지막 정리 건 막대는 장부 값으로 합이 확정 손익이다`() {
        val closed = LedgerEpisode(
            id = 3,
            status = LedgerEpisodeStatus.CLOSED,
            openedAt = Instant.parse("2026-11-13T00:00:00Z"),
            closedAt = Instant.parse("2026-11-14T02:30:00Z"),
            koreaSettlement = SettlementStatus.CONFIRMED,
            foreignSettlement = SettlementStatus.CONFIRMED,
            settlementFailure = null,
            settledSeq = 4,
            settledAt = Instant.parse("2026-11-14T02:31:00Z"),
            koreaRealizedKrw = BigDecimal("-512300.4"),
            foreignRealizedPnlUsdt = BigDecimal("725.6"),
            foreignCommissionUsdt = BigDecimal("40.1"),
            foreignFundingUsdt = BigDecimal("-3.5"),
            fxRate = BigDecimal("1328.3"),
            fxObservedAt = Instant.parse("2026-11-14T02:30:00Z"),
            totalRealizedKrw = BigDecimal("393383"),
        )
        val reentry = observation().copy(
            kind = PositionObservationKind.FLAT,
            netKrw = null,
            netPercent = null,
            premiumGapPercentPoint = BigDecimal("0.28"),
        )
        val latest = AccountPnlLatest.noPosition(
            observedAt,
            AccountCash(BigDecimal("122986"), BigDecimal("25.65"), BigDecimal("1353")),
        )
        val result = live(
            AccountLiveSnapshot(null, null, null, null, emptyList(), null, null, latest, reentry, closed),
        )

        assertThat(result.state).isEqualTo(AccountLiveState.FLAT)
        assertThat(result.holding).isNull()
        val last = result.flat!!.lastClosed!!
        assertThat(last.episodeId).isEqualTo(3)
        assertThat(last.ledgerState).isEqualTo(LedgerState.CONFIRMED)
        assertThat(last.koreaKrw).isEqualByComparingTo("-512300") // round0(−512300.4)
        assertThat(last.foreignKrw).isEqualByComparingTo("963814") // round0(725.6 × 1328.3 = 963814.48)
        assertThat(last.costKrw).isEqualByComparingTo("-58131") // 393383 + 512300 − 963814
        assertThat(last.koreaKrw!! + last.foreignKrw!! + last.costKrw!!).isEqualByComparingTo(last.totalKrw!!)
        assertThat(result.flat!!.reentryPremium!!.gapPercentPoint).isEqualByComparingTo("0.28")
        assertThat(result.flat!!.reentryPremium!!.observedAt).isEqualTo(observedAt)
        assertThat(result.cash!!.bithumbKrwBalance).isEqualByComparingTo("122986")
        assertThat(result.cash!!.observedAt).isEqualTo(observedAt)
    }

    @Test
    fun `확정 전 마지막 정리 건은 막대 값이 모두 null 이다`() {
        val pending = LedgerEpisode(
            3, LedgerEpisodeStatus.CLOSED, openedAt, observedAt, SettlementStatus.PENDING, SettlementStatus.PENDING,
            null, null, null, null, null, null, null, null, null, null,
        )
        val last = live(AccountLiveSnapshot(null, null, null, null, emptyList(), null, null, null, null, pending))
            .flat!!.lastClosed!!

        assertThat(last.ledgerState).isEqualTo(LedgerState.PENDING)
        assertThat(listOf(last.koreaKrw, last.foreignKrw, last.costKrw, last.totalKrw)).containsOnlyNulls()
    }

    // ---- 시계열 창 (design D2) ----

    @Test
    fun `시계열 창 기본은 열린 시각부터 지금까지이고 버킷은 최소 60초 최대 1440점이다`() {
        val window = AccountLiveSeriesWindow.of(openedAt, null, null, openedAt.plusSeconds(3600))
        assertThat(window.from).isEqualTo(openedAt)
        assertThat(window.to).isEqualTo(openedAt.plusSeconds(3600))
        assertThat(window.bucketSeconds).isEqualTo(60)

        val tenDays = AccountLiveSeriesWindow.of(openedAt, null, null, openedAt.plusSeconds(864_000))
        assertThat(tenDays.bucketSeconds).isEqualTo(600) // ceil(864000 / 1440)

        val odd = AccountLiveSeriesWindow.of(openedAt, null, null, openedAt.plusSeconds(86_401 * 2))
        assertThat(odd.bucketSeconds).isEqualTo(121) // ceil(172802 / 1440) = 120.0013… → 121

        // 소수 초도 길이에 넣는다: 86400.000001초를 86400초로 자르면 60초 버킷에 1441점이 들어갈 수 있다
        val justOverDay = AccountLiveSeriesWindow.of(openedAt, null, null, openedAt.plusSeconds(86_400).plusNanos(1_000))
        assertThat(justOverDay.bucketSeconds).isEqualTo(61) // ceil(86401 / 1440)
    }

    @Test
    fun `주어진 from 이 열린 시각보다 이르면 열린 시각으로 자른다`() {
        val window = AccountLiveSeriesWindow.of(openedAt, openedAt.minusSeconds(999), openedAt.plusSeconds(600), now)
        assertThat(window.from).isEqualTo(openedAt)
        assertThat(window.to).isEqualTo(openedAt.plusSeconds(600))
    }

    @Test
    fun `잘린 창이 비면 empty 다`() {
        val window = AccountLiveSeriesWindow.of(openedAt, null, openedAt.minusSeconds(60), now)
        assertThat(window.empty).isTrue()
        assertThat(window.to).isEqualTo(window.from) // from > to 를 내지 않는다
    }

    @Test
    fun `미래 to 는 지금으로 자르고 버킷도 잘린 길이로 계산한다`() {
        val nowAt = openedAt.plusSeconds(3600)
        val window = AccountLiveSeriesWindow.of(openedAt, null, nowAt.plusSeconds(864_000), nowAt)
        assertThat(window.to).isEqualTo(nowAt)
        assertThat(window.bucketSeconds).isEqualTo(60)
    }

    private companion object {
        const val EPISODE_ID = 42L
    }
}
