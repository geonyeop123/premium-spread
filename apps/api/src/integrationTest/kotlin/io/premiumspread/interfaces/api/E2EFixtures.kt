package io.premiumspread.interfaces.api

import com.fasterxml.jackson.databind.ObjectMapper
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.ownermarket.BoxLevel
import io.premiumspread.domain.ownermarket.PremiumBox
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.post
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/**
 * E2E 테스트가 함께 쓰는 fixture.
 *
 * integrationTest source set 은 unit test 출력을 보지 못한다. 그래서 E2E 쪽 공용 helper 는 이 파일 하나에 둔다
 * — 로그인 helper 가 테스트마다 따로 있으면 로그인 계약이 바뀔 때 한 곳만 고쳐지고 나머지가 조용히 어긋난다.
 */
object E2EFixtures {

    /** 로그인해 access token 을 받는다. 로그인 자체가 200 이 아니면 그 자리에서 실패한다. */
    fun login(mockMvc: MockMvc, objectMapper: ObjectMapper, email: String, password: String): String {
        val body = mockMvc.post("/api/v1/members/login") {
            contentType = MediaType.APPLICATION_JSON
            content = objectMapper.writeValueAsString(mapOf("email" to email, "password" to password))
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        return objectMapper.readTree(body).get("accessToken").asText()
    }

    fun premiumBox(pair: MarketPair, boxDate: LocalDate) = PremiumBox(
        pair = pair,
        boxDate = boxDate,
        windowFrom = Instant.parse("2026-10-01T00:00:00Z"),
        windowTo = Instant.parse("2026-10-31T00:00:00Z"),
        entry = BoxLevel(BigDecimal("0.300"), BigDecimal("1.000000")),
        mid = BoxLevel(BigDecimal("0.500"), BigDecimal("2.000000")),
        exit = BoxLevel(BigDecimal("0.800"), BigDecimal("3.000000")),
        high = BigDecimal("4.0000"),
        low = BigDecimal("0.5000"),
        sampleCount = 40000,
        expectedCount = 43200,
        computedAt = Instant.parse("2026-10-31T00:05:00Z"),
    )
}
