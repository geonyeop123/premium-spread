package io.premiumspread.infrastructure.api.security

import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpMethod
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher
import org.springframework.security.web.util.matcher.RequestMatcher

data class PublicEndpoint(val method: HttpMethod, val pattern: String) {
    fun requestMatcher(): RequestMatcher = PathPatternRequestMatcher.withDefaults().matcher(method, pattern)
}

object PublicEndpointPolicy {
    val endpoints: List<PublicEndpoint> = listOf(
        PublicEndpoint(HttpMethod.POST, "/api/v1/members/register"),
        PublicEndpoint(HttpMethod.POST, "/api/v1/members/login"),
        PublicEndpoint(HttpMethod.POST, "/api/v1/auth/refresh"),
        PublicEndpoint(HttpMethod.POST, "/api/v1/auth/logout"),
        PublicEndpoint(HttpMethod.GET, "/api/v1/premiums/**"),
        PublicEndpoint(HttpMethod.GET, "/actuator/health/liveness"),
        PublicEndpoint(HttpMethod.GET, "/actuator/health/readiness"),
        // Management port는 Docker 내부/host loopback으로 제한되며 Prometheus가 인증 없이 scrape한다.
        PublicEndpoint(HttpMethod.GET, "/actuator/prometheus"),
        PublicEndpoint(HttpMethod.GET, "/swagger-ui/**"),
        PublicEndpoint(HttpMethod.GET, "/swagger-ui.html"),
        PublicEndpoint(HttpMethod.GET, "/v3/api-docs/**"),
    )

    /** 운영 filter chain(`ApiSecurityConfiguration`)과 같은 matcher로 판정한다. */
    fun isPublic(request: HttpServletRequest): Boolean = endpoints.any { it.requestMatcher().matches(request) }
}
