package io.premiumspread.interfaces.api.premium

import com.ninjasquad.springmockk.MockkBean
import io.mockk.every
import io.premiumspread.application.common.ApplicationError
import io.premiumspread.application.common.ApplicationException
import io.premiumspread.application.premium.PremiumCriteria
import io.premiumspread.application.premium.PremiumFacade
import io.premiumspread.application.premium.PremiumResult
import org.hamcrest.Matchers.hasKey
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath as jp
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

@WebMvcTest(PremiumController::class)
@AutoConfigureMockMvc(addFilters = false)
class PremiumControllerTest {
    @Autowired lateinit var mockMvc: MockMvc

    @MockkBean lateinit var facade: PremiumFacade
    private val from = Instant.parse("2024-01-01T00:00:00Z")
    private val to = Instant.parse("2024-01-01T01:00:00Z")

    @Test
    fun `calculate는 기존 200 계약을 유지한다`() {
        every { facade.calculateAndSave(PremiumCriteria.Create("BTC")) } returns detail()
        mockMvc.post("/api/v1/premiums/calculate/BTC").andExpect {
            status { isOk() }
            jsonPath("$.symbol") { value("BTC") }
        }
    }

    @Test
    fun `current 미발견은 안정된 404 envelope를 반환한다`() {
        every { facade.findCurrent(PremiumCriteria.FindCurrent("BTC")) } throws
            ApplicationException(ApplicationError.PREMIUM_NOT_FOUND)
        mockMvc.get("/api/v1/premiums/current/BTC").andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("PREMIUM_NOT_FOUND") }
        }
    }

    @Test
    fun `aggregation은 Facade의 data와 hasMore Result만 Response로 옮긴다`() {
        every { facade.findAggregation(PremiumCriteria.FindAggregation("BTC", "1m", from, to)) } returns
            PremiumResult.AggregationPage(emptyList(), true)
        mockMvc.get("/api/v1/premiums/aggregation/BTC") {
            param("interval", "1m")
            param("from", from.toString())
            param("to", to.toString())
        }.andExpect {
            status { isOk() }
            jsonPath("$.data") { isArray() }
            jsonPath("$.hasMore") { value(true) }
        }
    }

    @Test
    fun `semantic 범위 오류는 422다`() {
        every { facade.findByPeriod(any()) } throws ApplicationException(ApplicationError.INVALID_PREMIUM_INPUT)
        mockMvc.get("/api/v1/premiums/history/BTC") {
            param("from", to.toString())
            param("to", from.toString())
        }.andExpect { status { isUnprocessableEntity() } }
    }

    @Test
    fun `box 구간 조회는 boxDate와 missingDates를 ISO 문자열로 직렬화한다`() {
        val criteria = PremiumCriteria.FindBoxes(
            "BTC",
            LocalDate.parse("2026-11-01"),
            LocalDate.parse("2026-11-03"),
        )
        every { facade.findBoxes(criteria) } returns
            PremiumResult.BoxRange(listOf(box()), listOf(LocalDate.parse("2026-11-02")))
        mockMvc.get("/api/v1/premiums/box/BTC") {
            param("from", "2026-11-01")
            param("to", "2026-11-03")
        }.andExpect {
            status { isOk() }
            jsonPath("$.boxes[0].boxDate") { value("2026-11-01") }
            jsonPath("$.boxes[0].windowFrom") { value("2026-10-31T15:00:00Z") }
            jsonPath("$.boxes[0].windowTo") { value("2026-11-01T16:00:00Z") }
            jsonPath("$.boxes[0].entry.percentile") { value(0.2) }
            jsonPath("$.boxes[0].entry.value") { value(1.1) }
            jsonPath("$.boxes[0].mid.percentile") { value(0.5) }
            jsonPath("$.boxes[0].mid.value") { value(1.4) }
            jsonPath("$.boxes[0].exit.percentile") { value(0.8) }
            jsonPath("$.boxes[0].exit.value") { value(1.8) }
            jsonPath("$.boxes[0].high") { value(2.2) }
            jsonPath("$.boxes[0].low") { value(0.7) }
            jsonPath("$.boxes[0].sampleCount") { value(97) }
            jsonPath("$.boxes[0].expectedCount") { value(120) }
            jsonPath("$.boxes[0].computedAt") { value("2026-11-01T17:05:00Z") }
            jsonPath("$.missingDates[0]") { value("2026-11-02") }
        }
    }

    @Test
    fun `box today 데이터 없음은 box current position 키가 존재하며 null이다`() {
        every { facade.findTodayBox(PremiumCriteria.FindTodayBox("BTC")) } returns
            PremiumResult.BoxToday(LocalDate.parse("2026-12-02"), null, null, null, null, null)
        mockMvc.get("/api/v1/premiums/box/BTC/today").andExpect {
            status { isOk() }
            jsonPath("$.boxDate") { value("2026-12-02") }
            for (k in listOf("box", "current", "position", "distanceToEntry", "distanceToExit")) {
                match(jp("$", hasKey(k)))
                jsonPath("$.$k") { value(nullValue()) }
            }
        }
    }

    @Test
    fun `box today 전체 필드를 직렬화한다`() {
        every { facade.findTodayBox(PremiumCriteria.FindTodayBox("BTC")) } returns
            PremiumResult.BoxToday(
                LocalDate.parse("2026-12-02"),
                box(),
                PremiumResult.BoxCurrent(BigDecimal("1.5"), from, true),
                PremiumResult.BoxPosition("WITHIN", 55),
                BigDecimal("0.3"),
                BigDecimal("-0.2"),
            )
        mockMvc.get("/api/v1/premiums/box/BTC/today").andExpect {
            status { isOk() }
            jsonPath("$.box.boxDate") { value("2026-11-01") }
            jsonPath("$.current.fresh") { value(true) }
            jsonPath("$.current.rate") { value(1.5) }
            jsonPath("$.position.kind") { value("WITHIN") }
            jsonPath("$.position.percentile") { value(55) }
            jsonPath("$.distanceToEntry") { value(0.3) }
            jsonPath("$.distanceToExit") { value(-0.2) }
        }
    }

    @Test
    fun `box 입력 오류는 422 INVALID_PREMIUM_INPUT이다`() {
        every { facade.findBoxes(any()) } throws ApplicationException(ApplicationError.INVALID_PREMIUM_INPUT)
        mockMvc.get("/api/v1/premiums/box/BTC") {
            param("from", "2026-11-03")
            param("to", "2026-11-01")
        }.andExpect {
            status { isUnprocessableEntity() }
            jsonPath("$.code") { value("INVALID_PREMIUM_INPUT") }
        }
    }

    @Test
    fun `box 날짜 형식 오류는 400 INVALID_ARGUMENT다`() {
        mockMvc.get("/api/v1/premiums/box/BTC") {
            param("from", "2026-13-01")
            param("to", "2026-11-01")
        }.andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("INVALID_ARGUMENT") }
        }
    }

    @Test
    fun `box from 누락은 400 INVALID_ARGUMENT다`() {
        mockMvc.get("/api/v1/premiums/box/BTC") { param("to", "2026-11-01") }.andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("INVALID_ARGUMENT") }
        }
    }

    private fun box() = PremiumResult.Box(
        boxDate = LocalDate.parse("2026-11-01"),
        windowFrom = Instant.parse("2026-10-31T15:00:00Z"),
        windowTo = Instant.parse("2026-11-01T16:00:00Z"),
        entry = PremiumResult.BoxLevel(BigDecimal("0.2"), BigDecimal("1.1")),
        mid = PremiumResult.BoxLevel(BigDecimal("0.5"), BigDecimal("1.4")),
        exit = PremiumResult.BoxLevel(BigDecimal("0.8"), BigDecimal("1.8")),
        high = BigDecimal("2.2"),
        low = BigDecimal("0.7"),
        sampleCount = 97,
        expectedCount = 120,
        computedAt = Instant.parse("2026-11-01T17:05:00Z"),
    )

    private fun detail() = PremiumResult.Detail(
        1L,
        "BTC",
        1L,
        2L,
        3L,
        BigDecimal("1.3"),
        from,
    )
}
