package io.premiumspread.infrastructure.api.security

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.http.HttpMethod

/**
 * 확정 손익 장부 조회는 실계정 손익이라 공개 목록에 들어가면 안 된다 (#183 design D2, dod AC2).
 *
 * premiums·tickers 가 GET 을 wildcard 로 공개하는 선례가 있어 같은 처리가 새어 들어오기 쉽다.
 * 두 경로를 문자 그대로 못 박는다 — 공개되면 owner 판정(Facade)에 닿기 전에 인증이 사라진다.
 */
class AccountPnlEndpointNotPublicTest {

    @Test
    fun `장부 건 목록 GET 은 공개가 아니다`() {
        assertThat(PublicEndpointPolicy.isPublic(HttpMethod.GET, "/api/v1/account-pnl/episodes")).isFalse()
    }

    @Test
    fun `장부 요약 GET 은 공개가 아니다`() {
        assertThat(PublicEndpointPolicy.isPublic(HttpMethod.GET, "/api/v1/account-pnl/summary")).isFalse()
    }
}
