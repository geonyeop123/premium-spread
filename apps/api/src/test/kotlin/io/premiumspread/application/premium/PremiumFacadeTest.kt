package io.premiumspread.application.premium

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.premiumspread.PremiumFixtures
import io.premiumspread.PremiumSnapshotFixtures
import io.premiumspread.application.common.ApplicationError
import io.premiumspread.application.common.ApplicationException
import io.premiumspread.domain.InvalidPremiumInputException
import io.premiumspread.domain.aggregation.AggregationZone
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.ownermarket.PremiumBoxStore
import io.premiumspread.domain.premium.PremiumAggregationSnapshot
import io.premiumspread.domain.premium.PremiumService
import io.premiumspread.domain.ticker.Symbol
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class PremiumFacadeTest {
    private lateinit var premiumService: PremiumService
    private lateinit var boxStore: PremiumBoxStore
    private lateinit var facade: PremiumFacade
    private val pair = MarketPair.default(Symbol("BTC"))
    private val utc = AggregationZone.of("UTC")

    @BeforeEach
    fun setUp() {
        premiumService = mockk()
        boxStore = mockk()
        facade = PremiumFacade(
            premiumService,
            utc,
            boxStore,
            Clock.fixed(Instant.parse("2026-11-30T00:00:00Z"), ZoneOffset.UTC),
        )
    }

    @Test
    fun `현재 스냅샷은 Current Result로 변환하고 미발견은 404 오류로 변환한다`() {
        val snapshot = PremiumSnapshotFixtures.snapshot()
        every { premiumService.findLatestSnapshot(MarketPair.default(Symbol("BTC"))) } returns snapshot
        assertThat(facade.findCurrent(PremiumCriteria.FindCurrent("BTC")).premiumRate)
            .isEqualByComparingTo(BigDecimal("1.30"))

        every { premiumService.findLatestSnapshot(MarketPair.default(Symbol("ETH"))) } returns null
        assertApplicationError(ApplicationError.PREMIUM_NOT_FOUND) {
            facade.findCurrent(PremiumCriteria.FindCurrent("ETH"))
        }
    }

    @Test
    fun `기간 조회는 Details로 감싸고 from 이 to 이상이면 400 INVALID_ARGUMENT 이며 domain 을 부르지 않는다`() {
        val from = Instant.parse("2024-01-01T00:00:00Z")
        val to = Instant.parse("2024-01-02T00:00:00Z")
        every { premiumService.findAll(pair, from, to) } returns listOf(PremiumFixtures.premium(id = 1L))

        assertThat(facade.findByPeriod(PremiumCriteria.FindHistory("BTC", from, to)).items).hasSize(1)
        assertApplicationError(ApplicationError.INVALID_ARGUMENT) {
            facade.findByPeriod(PremiumCriteria.FindHistory("BTC", to, from))
        }
        assertApplicationError(ApplicationError.INVALID_ARGUMENT) {
            facade.findByPeriod(PremiumCriteria.FindHistory("BTC", from, from))
        }
        verify(exactly = 1) { premiumService.findAll(any(), any(), any()) }
    }

    @Test
    fun `집계 조회는 criteria 범위를 그대로 domain 에 넘기고 data 만 돌려준다`() {
        val from = Instant.parse("2024-01-01T00:00:00Z")
        val to = Instant.parse("2024-01-03T00:00:00Z")
        every { premiumService.findAggregation(pair, "1m", from, to, utc) } returns listOf(
            PremiumAggregationSnapshot(
                pair = pair,
                high = BigDecimal("2"),
                low = BigDecimal.ONE,
                open = BigDecimal.ONE,
                close = BigDecimal("2"),
                avg = BigDecimal("1.5"),
                count = 2,
                observedAt = from,
            ),
        )

        val result = facade.findAggregation(PremiumCriteria.FindAggregation("BTC", "1m", from, to))

        assertThat(result.data).hasSize(1)
        verify(exactly = 1) { premiumService.findAggregation(pair, "1m", from, to, utc) }
    }

    @Test
    fun `집계 결과 타입에는 hasMore 가 없다`() {
        val names = PremiumResult.AggregationPage::class.java.declaredFields.map { it.name }

        assertThat(names).containsExactly("data")
    }

    @Test
    fun `집계 from 이 to 이상이면 400 INVALID_ARGUMENT 이며 domain 을 부르지 않는다`() {
        val at = Instant.parse("2024-01-01T00:00:00Z")
        assertApplicationError(ApplicationError.INVALID_ARGUMENT) {
            facade.findAggregation(PremiumCriteria.FindAggregation("BTC", "1m", at, at))
        }
        assertApplicationError(ApplicationError.INVALID_ARGUMENT) {
            facade.findAggregation(PremiumCriteria.FindAggregation("BTC", "1m", at.plusSeconds(60), at))
        }
        verify(exactly = 0) { premiumService.findAggregation(any(), any(), any(), any(), any()) }
    }

    /** `to - 24h`·일 경계 올림이 Instant/LocalDate 표현 범위를 넘으면 500 이 되므로 입력 단계에서 400 으로 막는다. */
    @Test
    fun `to 가 지원 범위 밖이면 history 와 집계 모두 400 INVALID_ARGUMENT 이며 domain 을 부르지 않는다`() {
        val tooEarly = Instant.MIN.plusSeconds(1)
        val tooLate = Instant.MAX

        assertApplicationError(ApplicationError.INVALID_ARGUMENT) {
            facade.findByPeriod(PremiumCriteria.FindHistory("BTC", Instant.MIN, tooEarly))
        }
        assertApplicationError(ApplicationError.INVALID_ARGUMENT) {
            facade.findAggregation(PremiumCriteria.FindAggregation("BTC", "1d", Instant.MIN, tooEarly))
        }
        assertApplicationError(ApplicationError.INVALID_ARGUMENT) {
            facade.findAggregation(PremiumCriteria.FindAggregation("BTC", "1d", tooLate.minusSeconds(60), tooLate))
        }
        verify(exactly = 0) { premiumService.findAll(any(), any(), any()) }
        verify(exactly = 0) { premiumService.findAggregation(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `domain 의 InvalidPremiumInputException 은 422 INVALID_PREMIUM_INPUT 이다`() {
        val from = Instant.parse("2024-01-01T00:00:00Z")
        val to = from.plusSeconds(3600)
        every { premiumService.findAggregation(pair, "5m", from, to, utc) } throws
            InvalidPremiumInputException("Invalid interval: 5m")

        assertApplicationError(ApplicationError.INVALID_PREMIUM_INPUT) {
            facade.findAggregation(PremiumCriteria.FindAggregation("BTC", "5m", from, to))
        }
    }

    @Test
    fun `box 는 from 이 to 이상이거나 61일이면 400 INVALID_ARGUMENT 이며 store 를 부르지 않는다`() {
        val day = LocalDate.parse("2026-10-01")
        assertApplicationError(ApplicationError.INVALID_ARGUMENT) {
            facade.findBoxes(PremiumCriteria.FindBoxes("BTC", day, day))
        }
        assertApplicationError(ApplicationError.INVALID_ARGUMENT) {
            facade.findBoxes(PremiumCriteria.FindBoxes("BTC", day.plusDays(1), day))
        }
        assertApplicationError(ApplicationError.INVALID_ARGUMENT) {
            facade.findBoxes(PremiumCriteria.FindBoxes("BTC", day, day.plusDays(61)))
        }
        verify(exactly = 0) { boxStore.findRange(any(), any(), any()) }
    }

    @Test
    fun `adapter 불변식 위반은 사용자 입력 오류로 숨기지 않는다`() {
        every { premiumService.findLatestSnapshot(MarketPair.default(Symbol("BTC"))) } throws
            IllegalArgumentException("snapshot pair mismatch")

        assertThatThrownBy { facade.findCurrent(PremiumCriteria.FindCurrent("BTC")) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .isNotInstanceOf(ApplicationException::class.java)
    }

    private fun assertApplicationError(expected: ApplicationError, block: () -> Unit) {
        assertThatThrownBy { block() }
            .isInstanceOf(ApplicationException::class.java)
            .hasFieldOrPropertyWithValue("error", expected)
    }
}
