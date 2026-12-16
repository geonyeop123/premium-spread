package io.premiumspread.interfaces.api.accountpnl

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.springframework.test.context.NestedTestConfiguration
import org.springframework.test.context.TestPropertySource

/**
 * AC1 — 실계정 손익은 owner 만 본다 (#183 design D1·D2).
 *
 * - 토큰 없음 → 401 (Security 필터, 공개 목록에 없음)
 * - 허가 목록 밖 회원 → 404 `ACCOUNT_PNL_NOT_FOUND`, 본문에 금액이 없다
 * - 허가 목록이 비면 owner 이메일 회원도 404 ([EmptyAllowList])
 * - 허가 목록에 그 이메일만 있으면 같은 회원이 200
 *
 * 404 판정만으로는 부족하다 — 경로가 없어도 404 가 된다. 그래서 같은 경로가 owner 에게 200 임을 함께 본다.
 */
class AccountPnlLedgerAuthContractTest : AccountPnlLedgerContractTestBase() {

    private val paths = listOf(EPISODES, SUMMARY)

    @Test
    fun `토큰 없이 요청하면 두 endpoint 모두 401 이다`() {
        paths.forEach { path ->
            assertThat(get(path, token = null).status).describedAs(path).isEqualTo(401)
        }
    }

    @Test
    fun `허가 목록 밖 회원은 두 endpoint 모두 404 ACCOUNT_PNL_NOT_FOUND 이고 금액을 받지 않는다`() {
        seedConfirmedEpisode()
        newMember(OTHER_EMAIL)
        val otherToken = tokenFor(OTHER_EMAIL)

        paths.forEach { path ->
            val response = get(path, otherToken)
            assertThat(response.status).describedAs(path).isEqualTo(404)
            assertThat(json(response).get("code").asText()).isEqualTo("ACCOUNT_PNL_NOT_FOUND")
            assertThat(json(response).get("message").asText()).isEqualTo("손익 장부를 찾을 수 없습니다.")
            assertThat(response.contentAsString).doesNotContain("123456", "confirmedTotalKrw", "episodes")
        }
    }

    @Test
    fun `허가 목록의 owner 는 두 endpoint 모두 200 이다`() {
        seedConfirmedEpisode()

        paths.forEach { path ->
            assertThat(get(path).status).describedAs(path).isEqualTo(200)
        }
        assertThat(json(get(SUMMARY)).get("confirmedTotalKrw").decimalValue()).isEqualByComparingTo("123456")
    }

    /**
     * 허가 목록이 빈 별도 컨텍스트. 바깥 클래스의 주입 필드를 쓰면 바깥 컨텍스트로 요청이 가서 속성 override 가 효과가 없다 —
     * 그래서 base 를 직접 상속해 이 클래스 인스턴스가 자기 컨텍스트의 MockMvc 를 주입받게 하고,
     * `OVERRIDE` 로 바깥 클래스 설정과 섞이지 않게 한다. `@Nested` 여야 dod 의 `--tests <바깥 FQN>` 필터에 포함된다.
     */
    @Nested
    @NestedTestConfiguration(NestedTestConfiguration.EnclosingConfiguration.OVERRIDE)
    @TestPropertySource(properties = ["account-pnl.owner.allowed-emails="])
    inner class EmptyAllowList : AccountPnlLedgerContractTestBase() {

        @Test
        fun `허가 목록이 비면 owner 이메일 회원도 두 endpoint 모두 404 다`() {
            seedConfirmedEpisode()

            listOf(EPISODES, SUMMARY).forEach { path ->
                val response = get(path)
                assertThat(response.status).describedAs(path).isEqualTo(404)
                assertThat(json(response).get("code").asText()).isEqualTo("ACCOUNT_PNL_NOT_FOUND")
            }
        }
    }
}
