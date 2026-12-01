package io.premiumspread.domain.ownermarket

import io.premiumspread.domain.accountpnl.AccountPnlLatest
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.owneralert.OwnerAlertKind
import io.premiumspread.domain.ticker.Symbol
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant

/** 박스 P30 = 1.0, P50 = 1.5, P80 = 2.0, 근접 폭 0.10. */
class BoxSignalPolicyTest {
    private val pair = MarketPair.default(Symbol("BTC"))
    private val pairKey = MarketKeys.pairKey(pair)
    private val settings = BoxSignalSettings()
    private val t0 = Instant.parse("2026-12-01T01:00:00Z")
    private val box = box("1.0", "1.5", "2.0")

    private fun box(entry: String, mid: String, exit: String) = PremiumBox(
        pair = pair,
        boxDate = java.time.LocalDate.parse("2026-12-01"),
        windowFrom = Instant.parse("2026-10-31T15:00:00Z"),
        windowTo = Instant.parse("2026-11-30T15:00:00Z"),
        entry = BoxLevel(BigDecimal("0.30"), BigDecimal(entry)),
        mid = BoxLevel(BigDecimal("0.50"), BigDecimal(mid)),
        exit = BoxLevel(BigDecimal("0.80"), BigDecimal(exit)),
        high = BigDecimal("5.0"),
        low = BigDecimal("-1.0"),
        sampleCount = 40000,
        expectedCount = 43200,
        computedAt = Instant.parse("2026-11-30T15:05:00Z"),
    )

    private val noPosition = AccountPnlLatest.noPosition(t0)
    private val holding = AccountPnlLatest(true, BigDecimal("1.5"), BigDecimal("150000"), t0)

    private fun initial() = BoxStates(
        MarketAlertState.initial(MarketKeys.boxEntry(pairKey), OwnerAlertKind.BOX_ENTRY),
        MarketAlertState.initial(MarketKeys.boxExit(pairKey), OwnerAlertKind.BOX_EXIT),
        MarketAlertState.initial(MarketKeys.boxApproach(pairKey), OwnerAlertKind.BOX_APPROACH),
    )

    /** 회차마다 close 를 넣고 상태를 이어 붙인다. 알림 종류 목록(회차 순)을 돌려준다. */
    private fun run(
        closes: List<String>,
        latest: AccountPnlLatest,
        box: PremiumBox = this.box,
        start: BoxStates = initial(),
    ): List<MarketNotice> {
        var states = start
        val notices = mutableListOf<MarketNotice>()
        closes.forEachIndexed { index, close ->
            val now = t0.plusSeconds(60L * (index + 1))
            val decision = BoxSignalPolicy.decide(
                BoxSignalInput(pair, box, BigDecimal(close), now.minusSeconds(60), latest),
                states,
                settings,
                now,
            )
            states = apply(states, decision)
            notices += decision.notices
        }
        return notices
    }

    private fun apply(states: BoxStates, decision: MarketDecision): BoxStates {
        val byKey = decision.next.associateBy { it.signalKey }
        return BoxStates(
            byKey[states.entry.signalKey] ?: states.entry,
            byKey[states.exit.signalKey] ?: states.exit,
            byKey[states.approach.signalKey] ?: states.approach,
        )
    }

    private fun entries(notices: List<MarketNotice>) = notices.filterIsInstance<MarketNotice.BoxEntry>()
    private fun exits(notices: List<MarketNotice>) = notices.filterIsInstance<MarketNotice.BoxExit>()
    private fun approaches(notices: List<MarketNotice>) = notices.filterIsInstance<MarketNotice.BoxApproach>()

    @Test
    fun `AC1 진입 - 0_9, 1_1, 0_9, 1_4, 0_8 은 첫 0_9 에서만 1건`() {
        val notices = run(listOf("0.9", "1.1", "0.9", "1.4", "0.8"), noPosition)

        assertThat(entries(notices)).hasSize(1)
        assertThat(entries(notices).single().close).isEqualByComparingTo("0.9")
        assertThat(entries(notices).single().barAt).isEqualTo(t0)
    }

    @Test
    fun `AC1 진입 - 0_9, 1_6, 0_9 는 P50 이상을 지나 2건`() {
        val notices = run(listOf("0.9", "1.6", "0.9"), noPosition)

        assertThat(entries(notices)).hasSize(2)
    }

    @Test
    fun `AC1 정리 - 보유 중 2_1, 1_9, 2_1 은 1건`() {
        val notices = run(listOf("2.1", "1.9", "2.1"), holding)

        assertThat(exits(notices)).hasSize(1)
        assertThat(exits(notices).single().pnl).isEqualTo(holding)
    }

    @Test
    fun `AC1 정리 - 보유 중 2_1, 1_4, 2_1 은 P50 이하를 지나 2건`() {
        val notices = run(listOf("2.1", "1.4", "2.1"), holding)

        assertThat(exits(notices)).hasSize(2)
    }

    @Test
    fun `AC1 근접 - 포지션 없음 1_05, 1_6, 1_05 는 2건`() {
        val notices = run(listOf("1.05", "1.6", "1.05"), noPosition)

        assertThat(approaches(notices)).hasSize(2)
        assertThat(approaches(notices).first().margin).isEqualByComparingTo("0.10")
    }

    @Test
    fun `AC1 근접 - 포지션 없음 1_05, 1_4, 1_05 는 1건`() {
        val notices = run(listOf("1.05", "1.4", "1.05"), noPosition)

        assertThat(approaches(notices)).hasSize(1)
    }

    @Test
    fun `AC2 포지션이 없으면 정리 구역 close 에서 알림이 없다`() {
        val notices = run(listOf("2.1", "2.5"), noPosition)

        assertThat(notices).isEmpty()
    }

    @Test
    fun `AC2 보유 중이면 진입·근접 구역 close 에서 알림이 없다`() {
        val notices = run(listOf("0.9", "1.05"), holding)

        assertThat(notices).isEmpty()
    }

    @Test
    fun `AC2 진입 알림이 나간 회차에 근접도 해제되어 이후 근접 구역에서 알리지 않는다`() {
        val first = BoxSignalPolicy.decide(
            BoxSignalInput(pair, box, BigDecimal("0.9"), t0, noPosition),
            initial(),
            settings,
            t0.plusSeconds(60),
        )

        assertThat(first.notices).hasSize(1).first().isInstanceOf(MarketNotice.BoxEntry::class.java)
        val approach = first.next.single { it.signalKey == MarketKeys.boxApproach(pairKey) }
        assertThat(approach.lastNotifiedAt).isEqualTo(t0.plusSeconds(60))

        // 0.9 → 1.05(근접 구역): 진입 상태가 해제되어 있고 근접도 해제라 아무 알림이 없다.
        assertThat(run(listOf("0.9", "1.05"), noPosition)).hasSize(1)
    }

    @Test
    fun `바뀐 상태만 next 로 낸다`() {
        val quiet = BoxSignalPolicy.decide(
            BoxSignalInput(pair, box, BigDecimal("1.3"), t0, noPosition),
            initial(),
            settings,
            t0.plusSeconds(60),
        )
        assertThat(quiet).isEqualTo(MarketDecision.NONE)

        val approach = BoxSignalPolicy.decide(
            BoxSignalInput(pair, box, BigDecimal("1.05"), t0, noPosition),
            initial(),
            settings,
            t0.plusSeconds(60),
        )
        assertThat(approach.next.map { it.signalKey }).containsExactly(MarketKeys.boxApproach(pairKey))
        assertThat(approach.next.single().lastNotifiedAt).isEqualTo(t0.plusSeconds(60))
        assertThat(approach.notices.single().kind).isEqualTo(OwnerAlertKind.BOX_APPROACH)
    }

    @Test
    fun `재무장은 포지션과 무관하고 알림 없이 상태만 바꾼다`() {
        val released = initial().copy(
            entry = initial().entry.copy(lastNotifiedAt = t0, version = 1),
            exit = initial().exit.copy(lastNotifiedAt = t0, version = 1),
        )
        // close 1.5 = P50: 진입은 c ≥ P50, 정리는 c ≤ P50 — 둘 다 재무장. 보유 중이어도 같다.
        val decision = BoxSignalPolicy.decide(
            BoxSignalInput(pair, box, BigDecimal("1.5"), t0, holding),
            released,
            settings,
            t0.plusSeconds(60),
        )

        assertThat(decision.notices).isEmpty()
        assertThat(decision.next).hasSize(2)
        assertThat(decision.next.map { it.lastNotifiedAt }).containsOnlyNulls()
        assertThat(decision.next.map { it.version }).containsOnly(1L)
    }

    @Test
    fun `경계값 - c 가 P30 이면 진입이 아니라 근접`() {
        val notices = run(listOf("1.0"), noPosition)

        assertThat(entries(notices)).isEmpty()
        assertThat(approaches(notices)).hasSize(1)
    }

    @Test
    fun `경계값 - c 가 P30 더하기 폭이면 근접이 아니다`() {
        assertThat(run(listOf("1.10"), noPosition)).isEmpty()
        assertThat(approaches(run(listOf("1.0999"), noPosition))).hasSize(1)
    }

    @Test
    fun `경계값 - c 가 P80 이면 정리`() {
        assertThat(exits(run(listOf("2.0"), holding))).hasSize(1)
        assertThat(run(listOf("1.9999"), holding)).isEmpty()
    }

    @Test
    fun `경계값 - c 가 P50 이면 진입·근접·정리 모두 재무장`() {
        // 진입·근접 해제 상태에서 c == P50 → 진입·근접 재무장
        val entryReleased = initial().copy(
            entry = initial().entry.copy(lastNotifiedAt = t0, version = 1),
            approach = initial().approach.copy(lastNotifiedAt = t0, version = 1),
        )
        val rearmed = BoxSignalPolicy.decide(
            BoxSignalInput(pair, box, BigDecimal("1.5"), t0, noPosition),
            entryReleased,
            settings,
            t0.plusSeconds(60),
        )
        assertThat(rearmed.next.map { it.signalKey })
            .containsExactlyInAnyOrder(MarketKeys.boxEntry(pairKey), MarketKeys.boxApproach(pairKey))
        // c 가 P50 바로 아래(1.4999)면 진입·근접은 재무장하지 않는다.
        val notRearmed = BoxSignalPolicy.decide(
            BoxSignalInput(pair, box, BigDecimal("1.4999"), t0, noPosition),
            entryReleased,
            settings,
            t0.plusSeconds(60),
        )
        assertThat(notRearmed).isEqualTo(MarketDecision.NONE)
    }

    @Test
    fun `근접 구역이 P50 과 겹치는 좁은 박스에서는 구역 안에서 재무장하지 않는다`() {
        // P30 = 1.0, P50 = 1.05, 근접 구역 [1.0, 1.10). c = 1.07 은 c ≥ P50 이지만 근접 구역이다.
        val narrow = box("1.0", "1.05", "2.0")
        val notices = run(listOf("1.07", "1.07", "1.07"), noPosition, narrow)

        assertThat(approaches(notices)).hasSize(1)
    }

    @Test
    fun `key 가 다른 상태는 거부한다`() {
        val wrong = initial().copy(entry = initial().entry.copy(signalKey = "market.eth-bithumb-binance.box-entry"))

        assertThatThrownBy {
            BoxSignalPolicy.decide(BoxSignalInput(pair, box, BigDecimal("0.9"), t0, noPosition), wrong, settings, t0)
        }.isInstanceOf(IllegalArgumentException::class.java).hasMessage("market state key mismatch.")
    }
}
