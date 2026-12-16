package io.premiumspread.interfaces.api

import io.premiumspread.interfaces.api.accountpnl.AccountPnlLedgerContractTestBase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/**
 * 같은 입력 오류는 endpoint 가 달라도 같은 status·code 로 답한다 (#219 dod AC2, design D6).
 *
 * 범위 계약 위반(`from > to`, `from == to`, box 61일)은 모두 400 `INVALID_ARGUMENT` 다. 값 자체가 도메인에서 거절되는
 * 입력(알 수 없는 interval)은 422 `INVALID_PREMIUM_INPUT` 로 남는다 — 둘을 같은 실행에서 비교해 매핑이 섞이지 않았음을 본다.
 *
 * account-pnl `/episodes` 는 owner 만 부를 수 있어 owner 로그인을 갖춘 장부 계약 base 를 쓴다. premiums 는 공개라
 * 같은 토큰을 실어도 결과가 달라지지 않는다.
 */
class RangeErrorContractE2ETest : AccountPnlLedgerContractTestBase() {

    @Test
    fun `범위 계약 위반은 endpoint 와 무관하게 400 INVALID_ARGUMENT 다`() {
        val paths = listOf(
            "$HISTORY?from=$T1&to=$T0",
            "$HISTORY?from=$T0&to=$T0",
            "$AGGREGATION?interval=1m&from=$T1&to=$T0",
            "$AGGREGATION?interval=1m&from=$T0&to=$T0",
            "$BOX?from=2026-11-02&to=2026-11-01",
            "$BOX?from=2026-11-01&to=2026-11-01",
            "$BOX?from=2026-11-01&to=2027-01-01",
            "$EPISODES?from=$T1&to=$T0",
            "$EPISODES?from=$T0&to=$T0",
        )

        paths.forEach { path ->
            val response = get(path)

            assertThat(response.status).describedAs(path).isEqualTo(400)
            assertThat(json(response).get("code").asText()).describedAs(path).isEqualTo("INVALID_ARGUMENT")
        }
    }

    @Test
    fun `알 수 없는 interval 은 422 INVALID_PREMIUM_INPUT 이다`() {
        val path = "$AGGREGATION?interval=5m&from=$T0&to=$T1"

        val response = get(path)

        assertThat(response.status).isEqualTo(422)
        assertThat(json(response).get("code").asText()).isEqualTo("INVALID_PREMIUM_INPUT")
    }

    private companion object {
        const val HISTORY = "/api/v1/premiums/history/BTC"
        const val AGGREGATION = "/api/v1/premiums/aggregation/BTC"
        const val BOX = "/api/v1/premiums/box/BTC"
        const val T0 = "2026-11-01T00:00:00Z"
        const val T1 = "2026-11-01T01:00:00Z"
    }
}
