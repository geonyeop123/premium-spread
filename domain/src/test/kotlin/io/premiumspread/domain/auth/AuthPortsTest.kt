package io.premiumspread.domain.auth

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class AuthPortsTest {
    @Test
    fun `회전 결과는 동시 요청과 재사용 및 이전 로그인 family를 구분한다`() {
        assertThat(RefreshRotationResult.entries).containsExactly(
            RefreshRotationResult.ROTATED,
            RefreshRotationResult.CONCURRENT_LOSER,
            RefreshRotationResult.REUSED_AND_FAMILY_REVOKED,
            RefreshRotationResult.STALE_LOGIN_FAMILY,
            RefreshRotationResult.SESSION_NOT_FOUND,
            RefreshRotationResult.INVALID_SESSION,
        )
    }

    @Test
    fun `refresh cookie 이름과 property key는 단일 계약이다`() {
        assertThat(RefreshCookieConfiguration.NAME_PROPERTY).isEqualTo("auth.cookie.name")
        assertThat(RefreshCookieConfiguration.DEFAULT_NAME).isEqualTo("refresh_token")
        assertThat(RefreshCookieConfiguration.NAME_PLACEHOLDER).isEqualTo("\${auth.cookie.name:refresh_token}")
    }
}
