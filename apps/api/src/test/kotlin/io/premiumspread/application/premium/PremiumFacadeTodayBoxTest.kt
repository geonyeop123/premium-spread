package io.premiumspread.application.premium

import io.mockk.every
import io.mockk.mockk
import io.premiumspread.config.AggregationProperties
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.ownermarket.BoxLevel
import io.premiumspread.domain.ownermarket.PremiumBox
import io.premiumspread.domain.ownermarket.PremiumBoxStore
import io.premiumspread.domain.premium.PremiumService
import io.premiumspread.domain.premium.PremiumSnapshot
import io.premiumspread.domain.ticker.Symbol
import io.premiumspread.domain.ticker.TickerService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.TimeZone

class PremiumFacadeTodayBoxTest {
    private val store = mockk<PremiumBoxStore>()
    private val premiumService = mockk<PremiumService>()
    private val pair = MarketPair.default(Symbol("BTC"))
    private val now = Instant.parse("2026-11-30T12:00:00Z")

    private fun today(at: Instant = now): PremiumResult.BoxToday =
        PremiumFacade(
            mockk<TickerService>(),
            premiumService,
            AggregationProperties("UTC"),
            store,
            Clock.fixed(at, ZoneOffset.UTC),
        ).findTodayBox(PremiumCriteria.FindTodayBox("BTC"))

    @Test
    fun `KST 경계 3시각은 기본 시간대와 무관하게 같은 boxDate로 조회한다`() {
        val original = TimeZone.getDefault()
        try {
            for (tz in listOf("UTC", "Asia/Seoul")) {
                TimeZone.setDefault(TimeZone.getTimeZone(tz))
                listOf(
                    "2026-11-30T14:59:59Z" to "2026-11-30",
                    "2026-11-30T15:00:00Z" to "2026-12-01",
                    "2026-11-30T15:05:00Z" to "2026-12-01",
                ).forEach { (instant, date) ->
                    val day = LocalDate.parse(date)
                    every { store.find(pair, day) } returns null
                    every { premiumService.findLatestSnapshot(pair) } returns null

                    assertThat(today(Instant.parse(instant)).boxDate).describedAs("$tz $instant").isEqualTo(day)
                }
            }
        } finally {
            TimeZone.setDefault(original)
        }
    }

    @Test
    fun `박스와 fresh 현재값이 모두 있으면 위치와 거리를 낸다`() {
        stub(box(), snapshot(now))

        val r = today()

        assertThat(r.box).isNotNull
        assertThat(r.current).isEqualTo(PremiumResult.BoxCurrent(BigDecimal("2.5"), now, true))
        assertThat(r.position).isEqualTo(PremiumResult.BoxPosition("WITHIN", 65))
        assertThat(r.distanceToEntry).isEqualByComparingTo("-1.5")
        assertThat(r.distanceToExit).isEqualByComparingTo("0.5")
    }

    @Test
    fun `박스만 있으면 current와 위치가 null이다`() {
        stub(box(), null)

        val r = today()

        assertThat(r.box).isNotNull
        assertThat(r.current).isNull()
        assertThat(r.position).isNull()
        assertThat(r.distanceToEntry).isNull()
        assertThat(r.distanceToExit).isNull()
    }

    @Test
    fun `스냅샷만 있으면 box와 위치가 null이고 current는 남는다`() {
        stub(null, snapshot(now))

        val r = today()

        assertThat(r.box).isNull()
        assertThat(r.current).isEqualTo(PremiumResult.BoxCurrent(BigDecimal("2.5"), now, true))
        assertThat(r.position).isNull()
        assertThat(r.distanceToExit).isNull()
    }

    @Test
    fun `둘 다 없어도 예외 없이 결과를 낸다`() {
        stub(null, null)

        val r = today()

        assertThat(r.boxDate).isEqualTo(LocalDate.parse("2026-11-30"))
        assertThat(r.box).isNull()
        assertThat(r.current).isNull()
        assertThat(r.position).isNull()
    }

    @Test
    fun `관측 나이 10초 정각은 fresh이고 위치와 거리가 있다`() {
        stub(box(), snapshot(now.minusSeconds(10)))

        val r = today()

        assertThat(r.current!!.fresh).isTrue()
        assertThat(r.position).isEqualTo(PremiumResult.BoxPosition("WITHIN", 65))
        assertThat(r.distanceToEntry).isEqualByComparingTo("-1.5")
        assertThat(r.distanceToExit).isEqualByComparingTo("0.5")
    }

    @Test
    fun `관측 나이 10초 1ms는 stale이고 위치와 거리는 null이며 current는 남는다`() {
        stub(box(), snapshot(now.minusSeconds(10).minusMillis(1)))

        val r = today()

        assertThat(r.box).isNotNull
        assertThat(r.current).isNotNull
        assertThat(r.current!!.fresh).isFalse()
        assertThat(r.current!!.rate).isEqualByComparingTo("2.5")
        assertThat(r.position).isNull()
        assertThat(r.distanceToEntry).isNull()
        assertThat(r.distanceToExit).isNull()
    }

    @Test
    fun `high를 넘으면 ABOVE_HIGH이고 percentile이 null이다`() {
        stub(box(), snapshot(now, "5.0"))

        assertThat(today().position).isEqualTo(PremiumResult.BoxPosition("ABOVE_HIGH", null))
    }

    @Test
    fun `low 아래면 BELOW_LOW이고 percentile이 null이다`() {
        stub(box(), snapshot(now, "-1.0"))

        assertThat(today().position).isEqualTo(PremiumResult.BoxPosition("BELOW_LOW", null))
    }

    private fun stub(box: PremiumBox?, snapshot: PremiumSnapshot?) {
        every { store.find(pair, LocalDate.parse("2026-11-30")) } returns box
        every { premiumService.findLatestSnapshot(pair) } returns snapshot
    }

    private fun snapshot(observedAt: Instant, rate: String = "2.5") = PremiumSnapshot(
        pair = pair,
        premiumRate = BigDecimal(rate),
        koreaPrice = BigDecimal("1"),
        foreignPrice = BigDecimal("1"),
        foreignPriceInKrw = BigDecimal("1"),
        fxRate = BigDecimal("1"),
        observedAt = observedAt,
    )

    private fun box() = PremiumBox(
        pair = pair,
        boxDate = LocalDate.parse("2026-11-30"),
        windowFrom = Instant.parse("2026-10-31T00:00:00Z"),
        windowTo = Instant.parse("2026-11-30T00:00:00Z"),
        entry = BoxLevel(BigDecimal("0.300"), BigDecimal("1.0")),
        mid = BoxLevel(BigDecimal("0.500"), BigDecimal("2.0")),
        exit = BoxLevel(BigDecimal("0.800"), BigDecimal("3.0")),
        high = BigDecimal("4.0"),
        low = BigDecimal("0.0"),
        sampleCount = 100,
        expectedCount = 100,
        computedAt = Instant.parse("2026-11-30T00:05:00Z"),
    )
}
