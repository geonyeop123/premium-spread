package io.premiumspread.domain.accountpnl

import io.premiumspread.domain.owneralert.OwnerAlertKind
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant

class PositionGuardBoxTimeoutTest {

    private val maxHold = Duration.ofDays(60)
    private val openedAt = Instant.parse("2026-08-01T00:00:00Z")
    private val deadline = openedAt.plus(maxHold)
    private val api = ForeignPerpPositionSource.EXCHANGE_API

    private val hedged = PositionLegs(
        KoreaLeg.of(BigDecimal("0.5"), BigDecimal("100000000")),
        ForeignLeg.of(BigDecimal("-0.5"), BigDecimal("70000")),
    )
    private val closed = PositionLegs(KoreaLeg.EMPTY, ForeignLeg.FLAT)
    private val episode = OpenEpisodeRef(7, openedAt)

    private fun round(at: Instant, legs: PositionLegs = hedged) = AccountRound(legs, api, null, null, at)

    private fun decide(state: PositionGuardState, round: AccountRound?, episode: OpenEpisodeRef?) =
        PositionGuardPolicy.decide(state, round, episode, maxHold)

    @Test
    fun `기한 1ms 전은 0건이고 정각은 BOX_TIMEOUT 1건이다`() {
        val before = decide(PositionGuardState.INITIAL, round(deadline.minusMillis(1)), episode)
        assertThat(before.alerts).isEmpty()
        assertThat(before.next.boxTimeoutSent).isFalse()

        val at = decide(before.next, round(deadline), episode)
        val alert = at.alerts.single() as AccountAlert.BoxTimeout
        assertThat(alert.kind).isEqualTo(OwnerAlertKind.BOX_TIMEOUT)
        assertThat(alert.episodeId).isEqualTo(7)
        assertThat(alert.deadlineStart).isEqualTo(openedAt)
        assertThat(alert.maxHold).isEqualTo(maxHold)
        assertThat(alert.observedAt).isEqualTo(deadline)
        assertThat(alert.heldDays).isEqualTo(60)
        assertThat(at.next.boxTimeoutSent).isTrue()
        assertThat(at.next.episodeId).isEqualTo(7)
    }

    @Test
    fun `같은 에피소드의 다음 회차는 0건이다`() {
        val sent = decide(PositionGuardState.INITIAL, round(deadline), episode)
        assertThat(decide(sent.next, round(deadline.plusSeconds(60)), episode).alerts).isEmpty()
    }

    @Test
    fun `다른 에피소드 id 가 오면 다시 판정해 기한이 지났으면 1건을 낸다`() {
        val sent = decide(PositionGuardState.INITIAL, round(deadline), episode)
        val newEpisode = OpenEpisodeRef(8, openedAt.minusSeconds(86_400))

        val d = decide(sent.next, round(deadline.plusSeconds(60)), newEpisode)

        val alert = d.alerts.single() as AccountAlert.BoxTimeout
        assertThat(alert.episodeId).isEqualTo(8)
        assertThat(alert.deadlineStart).isEqualTo(newEpisode.openedAt)
    }

    @Test
    fun `episode 가 null 이면 판정하지 않고 발송 여부도 바꾸지 않는다`() {
        val state = PositionGuardState(7, 0, false, true, null)
        val d = decide(state, round(deadline.plus(Duration.ofDays(30))), null)
        assertThat(d.alerts).isEmpty()
        assertThat(d.next.boxTimeoutSent).isTrue()

        val unsent = decide(PositionGuardState.INITIAL, round(deadline.plus(Duration.ofDays(30))), null)
        assertThat(unsent.alerts).isEmpty()
        assertThat(unsent.next.boxTimeoutSent).isFalse()
    }

    @Test
    fun `닫힘 관측 뒤 더 이른 openedAt 에피소드가 오면 기한 시작은 닫힘 관측 시각이다`() {
        val closedAt = openedAt.plus(Duration.ofDays(10))
        val state = PositionGuardState.INITIAL.copy(closedObservedAt = closedAt)
        val closedDeadline = closedAt.plus(maxHold)

        val before = decide(state, round(closedDeadline.minusMillis(1)), episode)
        assertThat(before.alerts).isEmpty()

        val at = decide(before.next, round(closedDeadline), episode)
        val alert = at.alerts.single() as AccountAlert.BoxTimeout
        assertThat(alert.deadlineStart).isEqualTo(closedAt)
        assertThat(alert.episodeId).isEqualTo(7)
    }

    @Test
    fun `닫힘 관측 뒤 열린 에피소드는 openedAt 이 기한 시작이다`() {
        val closedAt = openedAt.minus(Duration.ofDays(1))
        val state = PositionGuardState.INITIAL.copy(closedObservedAt = closedAt)

        val d = decide(state, round(deadline), episode)

        assertThat((d.alerts.single() as AccountAlert.BoxTimeout).deadlineStart).isEqualTo(openedAt)
    }

    @Test
    fun `닫힘 회차는 기한을 판정하지 않는다`() {
        val d = decide(PositionGuardState.INITIAL, round(deadline.plusSeconds(1), closed), episode)
        assertThat(d.alerts).isEmpty()
    }

    @Test
    fun `헤지 풀림과 기한이 같은 회차면 HEDGE_BROKEN 다음 BOX_TIMEOUT 순서다`() {
        val koreaOnly = hedged.copy(foreign = ForeignLeg.FLAT)
        val state = PositionGuardState(7, 1, false, false, null)

        val d = decide(state, round(deadline, koreaOnly), episode)

        assertThat(d.alerts.map { it.kind }).containsExactly(OwnerAlertKind.HEDGE_BROKEN, OwnerAlertKind.BOX_TIMEOUT)
    }
}
