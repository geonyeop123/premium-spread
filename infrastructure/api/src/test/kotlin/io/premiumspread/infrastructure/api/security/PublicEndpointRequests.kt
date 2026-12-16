package io.premiumspread.infrastructure.api.security

import org.springframework.http.HttpMethod
import org.springframework.mock.web.MockHttpServletRequest

/** 운영 filter chain이 받는 것과 같은 요청을 만들어 [PublicEndpointPolicy.isPublic]에 넘긴다. */
fun isPublic(method: HttpMethod, path: String): Boolean =
    PublicEndpointPolicy.isPublic(MockHttpServletRequest(method.name(), path).apply { servletPath = path })
