package io.premiumspread.infrastructure.api.security

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.http.HttpMethod

class PublicEndpointPolicyTest {
    @Test
    fun `premium은 GET만 공개한다`() {
        assertThat(isPublic(HttpMethod.GET, "/api/v1/premiums/current/BTC")).isTrue()
        assertThat(isPublic(HttpMethod.POST, "/api/v1/premiums/current/BTC")).isFalse()
    }

    @Test
    fun `존재하지 않는 tickers 경로는 공개하지 않는다`() {
        assertThat(isPublic(HttpMethod.GET, "/api/v1/tickers/BTC")).isFalse()
        assertThat(isPublic(HttpMethod.POST, "/api/v1/tickers")).isFalse()
    }

    @Test
    fun `운영 filter chain과 같은 PathPattern matcher로 판정한다`() {
        // AntPathMatcher 는 빈 segment 를 무시해 이 경로를 공개로 보지만, 운영 PathPatternRequestMatcher 는 공개로 보지 않는다.
        assertThat(isPublic(HttpMethod.GET, "/api/v1//premiums/current/BTC")).isFalse()
    }

    @Test
    fun `박스 구간과 오늘 위치 조회는 GET으로 공개한다`() {
        assertThat(isPublic(HttpMethod.GET, "/api/v1/premiums/box/BTC")).isTrue()
        assertThat(isPublic(HttpMethod.GET, "/api/v1/premiums/box/BTC/today")).isTrue()
    }

    @Test
    fun `설정된 Swagger 진입 경로는 GET만 공개한다`() {
        assertThat(isPublic(HttpMethod.GET, "/swagger-ui.html")).isTrue()
        assertThat(isPublic(HttpMethod.POST, "/swagger-ui.html")).isFalse()
    }

    @Test
    fun `내부 management Prometheus scrape는 GET만 허용한다`() {
        assertThat(isPublic(HttpMethod.GET, "/actuator/prometheus")).isTrue()
        assertThat(isPublic(HttpMethod.POST, "/actuator/prometheus")).isFalse()
    }
}
