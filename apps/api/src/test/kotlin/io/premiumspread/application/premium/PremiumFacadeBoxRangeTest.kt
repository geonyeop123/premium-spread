package io.premiumspread.application.premium

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.premiumspread.application.common.ApplicationError
import io.premiumspread.application.common.ApplicationException
import io.premiumspread.config.AggregationProperties
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.ownermarket.BoxLevel
import io.premiumspread.domain.ownermarket.PremiumBox
import io.premiumspread.domain.ownermarket.PremiumBoxStore
import io.premiumspread.domain.premium.PremiumService
import io.premiumspread.domain.ticker.Symbol
import io.premiumspread.domain.ticker.TickerService
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class PremiumFacadeBoxRangeTest {
    private val store = mockk<PremiumBoxStore>()
    private val pair = MarketPair.default(Symbol("BTC"))
    private lateinit var facade: PremiumFacade

    @BeforeEach
    fun setUp() {
        facade = PremiumFacade(
            mockk<TickerService>(),
            mockk<PremiumService>(),
            AggregationProperties("UTC"),
            store,
            Clock.fixed(Instant.parse("2026-11-30T00:00:00Z"), ZoneOffset.UTC),
        )
    }

    @Test
    fun `60일 구간은 받아들이고 저장소를 default pair로 부른다`() {
        val from = LocalDate.parse("2026-10-01")
        val to = LocalDate.parse("2026-11-30")
        every { store.findRange(pair, from, to) } returns emptyList()

        val result = facade.findBoxes(PremiumCriteria.FindBoxes("BTC", from, to))

        assertThat(result.boxes).isEmpty()
        assertThat(result.missingDates).hasSize(60)
        verify(exactly = 1) { store.findRange(MarketPair.default(Symbol("BTC")), from, to) }
    }

    @Test
    fun `61일 구간은 INVALID_PREMIUM_INPUT 이고 저장소를 부르지 않는다`() {
        assertInvalid(LocalDate.parse("2026-10-01"), LocalDate.parse("2026-12-01"))
        verify(exactly = 0) { store.findRange(any(), any(), any()) }
    }

    @Test
    fun `from이 to보다 늦으면 거부하고 저장소를 부르지 않는다`() {
        assertInvalid(LocalDate.parse("2026-11-02"), LocalDate.parse("2026-11-01"))
        verify(exactly = 0) { store.findRange(any(), any(), any()) }
    }

    @Test
    fun `from과 to가 같으면 boxes와 missingDates가 모두 비어 있다`() {
        val day = LocalDate.parse("2026-11-01")
        every { store.findRange(pair, day, day) } returns emptyList()

        val result = facade.findBoxes(PremiumCriteria.FindBoxes("BTC", day, day))

        assertThat(result.boxes).isEmpty()
        assertThat(result.missingDates).isEmpty()
    }

    @Test
    fun `3일 구간에서 첫날과 셋째 날만 있으면 둘째 날이 missingDates다`() {
        val d1 = LocalDate.parse("2026-11-01")
        val d3 = LocalDate.parse("2026-11-03")
        val to = LocalDate.parse("2026-11-04")
        every { store.findRange(pair, d1, to) } returns listOf(box(d1), box(d3))

        val result = facade.findBoxes(PremiumCriteria.FindBoxes("BTC", d1, to))

        assertThat(result.boxes.map { it.boxDate }).containsExactly(d1, d3)
        assertThat(result.missingDates).containsExactly(LocalDate.parse("2026-11-02"))
        assertThat(result.boxes[0]).isEqualTo(
            PremiumResult.Box(
                boxDate = d1,
                windowFrom = Instant.parse("2026-10-01T00:00:00Z"),
                windowTo = Instant.parse("2026-10-31T01:00:00Z"),
                entry = PremiumResult.BoxLevel(BigDecimal("0.300"), BigDecimal("1.1")),
                mid = PremiumResult.BoxLevel(BigDecimal("0.500"), BigDecimal("2.2")),
                exit = PremiumResult.BoxLevel(BigDecimal("0.800"), BigDecimal("3.3")),
                high = BigDecimal("4.4"),
                low = BigDecimal("-0.5"),
                sampleCount = 97,
                expectedCount = 101,
                computedAt = Instant.parse("2026-10-31T02:05:00Z"),
            ),
        )
    }

    @Test
    fun `잘못된 symbol은 INVALID_PREMIUM_INPUT 이고 저장소를 부르지 않는다`() {
        val day = LocalDate.parse("2026-11-01")
        assertThatThrownBy { facade.findBoxes(PremiumCriteria.FindBoxes(" ", day, day.plusDays(1))) }
            .isInstanceOfSatisfying(ApplicationException::class.java) {
                assertThat(it.error).isEqualTo(ApplicationError.INVALID_PREMIUM_INPUT)
            }
        verify(exactly = 0) { store.findRange(any(), any(), any()) }
    }

    private fun assertInvalid(from: LocalDate, to: LocalDate) {
        assertThatThrownBy { facade.findBoxes(PremiumCriteria.FindBoxes("BTC", from, to)) }
            .isInstanceOfSatisfying(ApplicationException::class.java) {
                assertThat(it.error).isEqualTo(ApplicationError.INVALID_PREMIUM_INPUT)
            }
    }

    private fun box(day: LocalDate) = PremiumBox(
        pair = pair,
        boxDate = day,
        windowFrom = Instant.parse("2026-10-01T00:00:00Z"),
        windowTo = Instant.parse("2026-10-31T01:00:00Z"),
        entry = BoxLevel(BigDecimal("0.300"), BigDecimal("1.1")),
        mid = BoxLevel(BigDecimal("0.500"), BigDecimal("2.2")),
        exit = BoxLevel(BigDecimal("0.800"), BigDecimal("3.3")),
        high = BigDecimal("4.4"),
        low = BigDecimal("-0.5"),
        sampleCount = 97,
        expectedCount = 101,
        computedAt = Instant.parse("2026-10-31T02:05:00Z"),
    )
}
