package io.premiumspread.interfaces.api.accountpnl

import io.premiumspread.application.accountpnl.AccountPnlLedgerCriteria
import io.premiumspread.application.accountpnl.AccountPnlLedgerFacade
import io.premiumspread.interfaces.api.auth.LoginMemberId
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.Instant

/**
 * 확정 손익 장부 REST 경계 (#183 design D2·D3).
 *
 * Criteria 변환과 Result→Response 매핑만 한다. owner 판정과 범위·size·cursor 검증은 Facade 가
 * **판정 먼저** 순서로 한다 — 여기서 검증하면 비owner 가 400 과 404 로 endpoint 동작을 가를 수 있다.
 * 형식이 틀린 Instant·정수(바인딩 실패)는 Spring 이 Facade 전에 400 으로 막는다.
 *
 * 이 경로들은 `PublicEndpointPolicy` 에 없다 — 비로그인은 Security 필터가 401 을 낸다.
 */
@RestController
@RequestMapping("/api/v1/account-pnl")
class AccountPnlLedgerController(private val accountPnlLedgerFacade: AccountPnlLedgerFacade) {

    @GetMapping("/episodes")
    fun episodes(
        @LoginMemberId memberId: Long,
        @RequestParam(required = false) from: Instant?,
        @RequestParam(required = false) to: Instant?,
        @RequestParam(defaultValue = DEFAULT_SIZE) size: Int,
        @RequestParam(required = false) cursor: String?,
    ): ResponseEntity<AccountPnlLedgerResponse.EpisodePage> {
        val criteria = AccountPnlLedgerCriteria.Episodes(memberId, from, to, cursor, size)
        return ResponseEntity.ok(AccountPnlLedgerResponse.EpisodePage.from(accountPnlLedgerFacade.episodes(criteria)))
    }

    @GetMapping("/summary")
    fun summary(@LoginMemberId memberId: Long): ResponseEntity<AccountPnlLedgerResponse.Summary> {
        val result = accountPnlLedgerFacade.summary(AccountPnlLedgerCriteria.Summary(memberId))
        return ResponseEntity.ok(AccountPnlLedgerResponse.Summary.from(result))
    }

    private companion object {
        const val DEFAULT_SIZE = "100"
    }
}
