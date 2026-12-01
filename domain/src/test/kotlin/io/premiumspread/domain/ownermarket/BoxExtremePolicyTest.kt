package io.premiumspread.domain.ownermarket

import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.owneralert.OwnerAlertKind
import io.premiumspread.domain.ticker.Exchange
import io.premiumspread.domain.ticker.Symbol
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

/** 박스 low = 0.5, high = 2.5, 쿨다운 1일 (dod AC1). */
class BoxExtremePolicyTest {
    private val pair = MarketPair.default(Symbol("BTC"))
    private val pairKey = MarketKeys.pairKey(pair)
    private val cooldown = Duration.ofDays(1)

    /** 2026-12-02 10:00 KST. */
    private val day1Ten = Instant.parse("2026-12-02T01:00:00Z")
    private val box = box(LocalDate.parse("2026-12-02"), "2.5")

    private fun box(date: LocalDate, high: String) = PremiumBox(
        pair = pair,
        boxDate = date,
        windowFrom = Instant.parse("2026-11-01T15:00:00Z"),
        windowTo = Instant.parse("2026-12-01T15:00:00Z"),
        entry = BoxLevel(BigDecimal("0.30"), BigDecimal("1.0")),
        mid = BoxLevel(BigDecimal("0.50"), BigDecimal("1.5")),
        exit = BoxLevel(BigDecimal("0.80"), BigDecimal("2.0")),
        high = BigDecimal(high),
        low = BigDecimal("0.5"),
        sampleCount = 40000,
        expectedCount = 43200,
        computedAt = Instant.parse("2026-12-01T15:05:00Z"),
    )

    private var states = BoxExtremeStates(
        MarketAlertState.initial(MarketKeys.boxExtreme(pairKey, MarketDirection.UP), OwnerAlertKind.PREMIUM_BOX_EXTREME),
        MarketAlertState.initial(MarketKeys.boxExtreme(pairKey, MarketDirection.DOWN), OwnerAlertKind.PREMIUM_BOX_EXTREME),
    )

    /** 한 회차 판정 후 상태를 이어 붙이고 극단 notice 를 돌려준다. */
    private fun step(now: Instant, close: String, box: PremiumBox = this.box): List<MarketNotice.BoxExtreme> {
        val decision = BoxExtremePolicy.decide(
            BoxExtremeInput(pair, box, BigDecimal(close), now.minusSeconds(60)),
            states,
            cooldown,
            now,
        )
        val byKey = decision.next.associateBy { it.signalKey }
        states = BoxExtremeStates(byKey[states.high.signalKey] ?: states.high, byKey[states.low.signalKey] ?: states.low)
        return decision.notices.filterIsInstance<MarketNotice.BoxExtreme>()
    }

    @Test
    fun `30일 최고 돌파는 1건, 같은 날 더 높아도 0건, 24시간 직전 0건, 24시간 뒤 1건`() {
        val first = step(day1Ten, "2.6")
        assertThat(first).hasSize(1)
        assertThat(first.single().direction).isEqualTo(MarketDirection.UP)
        assertThat(first.single().reference).isEqualByComparingTo("2.5")
        assertThat(first.single().close).isEqualByComparingTo("2.6")
        assertThat(first.single().kind).isEqualTo(OwnerAlertKind.PREMIUM_BOX_EXTREME)

        // C3: 그날 갱신된 값(2.6)은 기준에 들어가지 않는다 - 더 높은 close 도 쿨다운으로 0건
        assertThat(step(day1Ten.plus(Duration.ofHours(5)), "3.0")).isEmpty()

        val nextBox = box(LocalDate.parse("2026-12-03"), "3.0")
        assertThat(step(day1Ten.plus(Duration.ofDays(1)).minusSeconds(60), "3.1", nextBox)).isEmpty()
        val nextDay = step(day1Ten.plus(Duration.ofDays(1)), "3.1", nextBox)
        assertThat(nextDay).hasSize(1)
        assertThat(nextDay.single().reference).isEqualByComparingTo("3.0")
    }

    @Test
    fun `경계와 같은 close 는 극단이 아니다`() {
        assertThat(step(day1Ten, "2.5")).isEmpty()
        assertThat(step(day1Ten.plusSeconds(60), "0.5")).isEmpty()
        assertThat(states.high.version).isZero()
        assertThat(states.high.lastNotifiedAt).isNull()
    }

    @Test
    fun `위쪽 쿨다운 중에도 아래쪽 극단은 따로 1건이다`() {
        assertThat(step(day1Ten, "2.6")).hasSize(1)

        val low = step(day1Ten.plus(Duration.ofHours(2)), "0.4")

        assertThat(low).hasSize(1)
        assertThat(low.single().direction).isEqualTo(MarketDirection.DOWN)
        assertThat(low.single().reference).isEqualByComparingTo("0.5")
        assertThat(states.high.lastNotifiedAt).isEqualTo(day1Ten)
        assertThat(states.low.lastNotifiedAt).isEqualTo(day1Ten.plus(Duration.ofHours(2)))
    }

    @Test
    fun `박스 안 close 는 상태를 바꾸지 않는다`() {
        val decision = BoxExtremePolicy.decide(BoxExtremeInput(pair, box, BigDecimal("1.5"), day1Ten), states, cooldown, day1Ten)

        assertThat(decision).isEqualTo(MarketDecision.NONE)
    }

    @Test
    fun `상태 key 나 박스 pair 가 다르면 예외다`() {
        val wrong = states.copy(high = states.low)
        assertThatThrownBy { BoxExtremePolicy.decide(BoxExtremeInput(pair, box, BigDecimal("2.6"), day1Ten), wrong, cooldown, day1Ten) }
            .isInstanceOf(IllegalArgumentException::class.java)

        // 입력 pair·상태는 BTC 이고 박스만 다른 pair 면 박스 pair 검사가 막는다
        val otherBox = box.copy(pair = MarketPair(Symbol("ETH"), Exchange.BITHUMB, Exchange.BINANCE))
        assertThatThrownBy { BoxExtremePolicy.decide(BoxExtremeInput(pair, otherBox, BigDecimal("2.6"), day1Ten), states, cooldown, day1Ten) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessage("box pair must match the input pair.")
    }
}
