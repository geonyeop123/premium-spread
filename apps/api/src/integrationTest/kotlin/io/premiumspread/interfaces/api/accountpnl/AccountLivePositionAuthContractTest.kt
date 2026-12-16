package io.premiumspread.interfaces.api.accountpnl

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.springframework.test.context.NestedTestConfiguration
import org.springframework.test.context.TestPropertySource
import java.math.BigDecimal
import java.sql.Timestamp
import java.time.Instant

/**
 * #198 dod AC1 — 실계정 열린 포지션은 owner 만 본다 (design D1).
 *
 * - 토큰 없음 → 401 (Security 필터, 공개 목록에 없음)
 * - 허가 목록 밖 회원 → 404 `ACCOUNT_PNL_NOT_FOUND`, 본문에 금액이 없다
 * - 허가 목록이 비면 owner 이메일 회원도 404 ([EmptyAllowList])
 * - 같은 경로가 owner 에게 200 — 경로가 없어도 404 가 되므로 함께 본다.
 */
class AccountLivePositionAuthContractTest : AccountPnlLedgerContractTestBase() {

    private val paths = listOf(LIVE, LIVE_SERIES)

    @Test
    fun `토큰 없이 요청하면 두 endpoint 모두 401 이다`() {
        paths.forEach { path ->
            assertThat(get(path, token = null).status).describedAs(path).isEqualTo(401)
        }
    }

    @Test
    fun `허가 목록 밖 회원은 두 endpoint 모두 404 ACCOUNT_PNL_NOT_FOUND 이고 금액을 받지 않는다`() {
        seedCash()
        newMember(OTHER_EMAIL)
        val otherToken = tokenFor(OTHER_EMAIL)

        paths.forEach { path ->
            val response = get(path, otherToken)
            assertThat(response.status).describedAs(path).isEqualTo(404)
            assertThat(json(response).get("code").asText()).isEqualTo("ACCOUNT_PNL_NOT_FOUND")
            assertThat(response.contentAsString).doesNotContain("987654", "bithumbKrwBalance", "state")
        }
    }

    @Test
    fun `허가 목록의 owner 는 두 endpoint 모두 200 이다`() {
        seedCash()

        paths.forEach { path ->
            assertThat(get(path).status).describedAs(path).isEqualTo(200)
        }
        assertThat(json(get(LIVE)).get("cash").get("bithumbKrwBalance").decimalValue()).isEqualByComparingTo("987654")
    }

    /** 허가 목록이 빈 별도 컨텍스트 — 구성 이유는 [AccountPnlLedgerAuthContractTest.EmptyAllowList] 와 같다. */
    @Nested
    @NestedTestConfiguration(NestedTestConfiguration.EnclosingConfiguration.OVERRIDE)
    @TestPropertySource(properties = ["account-pnl.owner.allowed-emails="])
    inner class EmptyAllowList : AccountPnlLedgerContractTestBase() {

        @Test
        fun `허가 목록이 비면 owner 이메일 회원도 두 endpoint 모두 404 다`() {
            listOf(LIVE, LIVE_SERIES).forEach { path ->
                val response = get(path)
                assertThat(response.status).describedAs(path).isEqualTo(404)
                assertThat(json(response).get("code").asText()).isEqualTo("ACCOUNT_PNL_NOT_FOUND")
            }
        }
    }

    private fun seedCash() {
        val at = Timestamp.from(Instant.parse("2026-11-10T00:00:00Z"))
        jdbcTemplate.update(
            "INSERT INTO account_pnl_latest (id, has_position, net_percent, net_krw, bithumb_krw_balance, " +
                "binance_available_usdt, bithumb_usdt_price_krw, calculated_at, updated_at) VALUES (1, FALSE, NULL, NULL, ?, NULL, NULL, ?, ?)",
            BigDecimal("987654"),
            at,
            at,
        )
    }
}
