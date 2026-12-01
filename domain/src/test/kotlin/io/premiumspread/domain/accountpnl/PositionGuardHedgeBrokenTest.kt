package io.premiumspread.domain.accountpnl

import io.premiumspread.domain.owneralert.OwnerAlertKind
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant

class PositionGuardHedgeBrokenTest {

    private val maxHold = Duration.ofDays(60)
    private val t0 = Instant.parse("2026-10-20T00:00:00Z")
    private val api = ForeignPerpPositionSource.EXCHANGE_API

    private val hedged = PositionLegs(
        KoreaLeg.of(BigDecimal("0.5"), BigDecimal("100000000")),
        ForeignLeg.of(BigDecimal("-0.5"), BigDecimal("70000")),
    )
    private val koreaOnly = hedged.copy(foreign = ForeignLeg.FLAT)
    private val foreignOnly = hedged.copy(korea = KoreaLeg.EMPTY)
    private val foreignLong = hedged.copy(korea = KoreaLeg.EMPTY, foreign = ForeignLeg.of(BigDecimal("0.5"), BigDecimal("70000")))
    private val closed = PositionLegs(KoreaLeg.EMPTY, ForeignLeg.FLAT)

    private fun round(legs: PositionLegs, minute: Long, source: ForeignPerpPositionSource = api) =
        AccountRound(legs, source, null, null, t0.plusSeconds(minute * 60))

    private fun decide(state: PositionGuardState, round: AccountRound?, episode: OpenEpisodeRef? = null) =
        PositionGuardPolicy.decide(state, round, episode, maxHold)

    @Test
    fun `미헤지 1회차는 알림이 없고 2회차에 HEDGE_BROKEN 1건 3회차 이상은 0건이다`() {
        val first = decide(PositionGuardState.INITIAL, round(koreaOnly, 1))
        assertThat(first.alerts).isEmpty()
        assertThat(first.next.unhedgedRounds).isEqualTo(1)

        val second = decide(first.next, round(koreaOnly, 2))
        assertThat(second.alerts).hasSize(1)
        val alert = second.alerts.single() as AccountAlert.HedgeBroken
        assertThat(alert.kind).isEqualTo(OwnerAlertKind.HEDGE_BROKEN)
        assertThat(alert.unhedgedRounds).isEqualTo(2)
        assertThat(alert.remaining).isEqualTo(RemainingLeg.KOREA_ONLY)
        assertThat(alert.observedAt).isEqualTo(t0.plusSeconds(120))
        assertThat(second.next.hedgeBrokenSent).isTrue()

        val third = decide(second.next, round(koreaOnly, 3))
        assertThat(third.alerts).isEmpty()
        assertThat(third.next.unhedgedRounds).isEqualTo(3)
        assertThat(decide(third.next, round(koreaOnly, 4)).alerts).isEmpty()
    }

    @Test
    fun `바이낸스만 남으면 FOREIGN_ONLY 다`() {
        val first = decide(PositionGuardState.INITIAL, round(foreignOnly, 1))
        val alert = decide(first.next, round(foreignOnly, 2)).alerts.single() as AccountAlert.HedgeBroken
        assertThat(alert.remaining).isEqualTo(RemainingLeg.FOREIGN_ONLY)
    }

    @Test
    fun `hedged 로 회복하면 회차와 발송 표시가 풀리고 다시 2회차 미헤지면 1건을 더 낸다`() {
        var d = decide(PositionGuardState.INITIAL, round(koreaOnly, 1))
        d = decide(d.next, round(koreaOnly, 2))
        assertThat(d.alerts).hasSize(1)

        d = decide(d.next, round(hedged, 3))
        assertThat(d.alerts).isEmpty()
        assertThat(d.next.unhedgedRounds).isZero()
        assertThat(d.next.hedgeBrokenSent).isFalse()

        d = decide(d.next, round(koreaOnly, 4))
        assertThat(d.alerts).isEmpty()
        d = decide(d.next, round(koreaOnly, 5))
        assertThat(d.alerts).hasSize(1)
    }

    @Test
    fun `닫힘 회차는 INITIAL 에 닫힘 관측 시각만 남긴다`() {
        var d = decide(PositionGuardState.INITIAL, round(koreaOnly, 1), OpenEpisodeRef(7, t0))
        d = decide(d.next, round(koreaOnly, 2), OpenEpisodeRef(7, t0))
        val closedRound = round(closed, 3)

        val next = decide(d.next, closedRound, OpenEpisodeRef(7, t0))

        assertThat(next.alerts).isEmpty()
        assertThat(next.next).isEqualTo(PositionGuardState.INITIAL.copy(closedObservedAt = closedRound.observedAt))
    }

    @Test
    fun `실패 회차와 수동 회차는 상태를 그대로 두고 알림이 없다`() {
        val state = PositionGuardState(7, 1, false, false, t0)

        val failed = decide(state, null, OpenEpisodeRef(7, t0))
        assertThat(failed.next).isEqualTo(state)
        assertThat(failed.alerts).isEmpty()

        val manual = decide(state, round(koreaOnly, 5, ForeignPerpPositionSource.MANUAL_ENV), OpenEpisodeRef(7, t0))
        assertThat(manual.next).isEqualTo(state)
        assertThat(manual.alerts).isEmpty()

        val manualClosed = decide(state, round(closed, 5, ForeignPerpPositionSource.MANUAL_ENV))
        assertThat(manualClosed.next).isEqualTo(state)
    }

    @Test
    fun `바이낸스 롱만 있으면 flat 으로 보아 포지션이 닫힌 것으로 취급한다`() {
        val d = decide(PositionGuardState(null, 1, false, false, null), round(foreignLong, 2))
        assertThat(d.alerts).isEmpty()
        assertThat(d.next.unhedgedRounds).isZero()
        assertThat(d.next.closedObservedAt).isEqualTo(t0.plusSeconds(120))
    }

    @Test
    fun `바이낸스 롱과 빗썸 현물은 현물만 남은 미헤지로 센다`() {
        val legs = hedged.copy(foreign = ForeignLeg.of(BigDecimal("0.5"), BigDecimal("70000")))
        var d = decide(PositionGuardState.INITIAL, round(legs, 1))
        d = decide(d.next, round(legs, 2))
        val alert = d.alerts.single() as AccountAlert.HedgeBroken
        assertThat(alert.remaining).isEqualTo(RemainingLeg.KOREA_ONLY)
        assertThat(alert.legs.foreign.isFlat).isTrue()
    }

    @Test
    fun `첫 회차 episode null 에서 다음 회차 id 가 생겨도 회차 수를 유지한다`() {
        val first = decide(PositionGuardState.INITIAL, round(koreaOnly, 1), null)
        assertThat(first.next.episodeId).isNull()

        val second = decide(first.next, round(koreaOnly, 2), OpenEpisodeRef(9, t0))

        assertThat(second.alerts).hasSize(1)
        assertThat(second.next.episodeId).isEqualTo(9)
        assertThat(second.next.unhedgedRounds).isEqualTo(2)
    }

    @Test
    fun `에피소드 id 가 바뀌면 INITIAL 에서 다시 센다`() {
        val state = PositionGuardState(7, 5, true, true, t0)

        val d = decide(state, round(koreaOnly, 9), OpenEpisodeRef(8, t0.plusSeconds(60)))

        assertThat(d.alerts).isEmpty()
        assertThat(d.next).isEqualTo(PositionGuardState(8, 1, false, false, null))
    }

    @Test
    fun `알림 toString 에 실계정 수량과 가격이 없다`() {
        val alert = AccountAlert.HedgeBroken(koreaOnly, 2, 1L, t0)
        assertThat(alert.toString()).doesNotContain("0.5").doesNotContain("100000000")
    }
}
