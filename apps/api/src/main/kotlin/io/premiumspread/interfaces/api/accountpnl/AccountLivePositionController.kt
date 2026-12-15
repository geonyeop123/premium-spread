package io.premiumspread.interfaces.api.accountpnl

import io.premiumspread.application.accountpnl.AccountLivePositionCriteria
import io.premiumspread.application.accountpnl.AccountLivePositionFacade
import io.premiumspread.interfaces.api.auth.LoginMemberId
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.Instant

/**
 * 실계정 열린 포지션 REST 경계 (#198 design D1·D2).
 *
 * Criteria 변환과 Result→Response 매핑만 한다. owner 판정과 범위 검증은 Facade 가 **판정 먼저** 순서로 한다.
 * 이 경로들은 `PublicEndpointPolicy` 에 없다 — 비로그인은 Security 필터가 401 을 낸다.
 */
@RestController
@RequestMapping("/api/v1/account-pnl/live")
class AccountLivePositionController(private val accountLivePositionFacade: AccountLivePositionFacade) {

    @GetMapping
    fun live(@LoginMemberId memberId: Long): ResponseEntity<AccountLivePositionResponse.Live> {
        val result = accountLivePositionFacade.live(AccountLivePositionCriteria.Live(memberId))
        return ResponseEntity.ok(AccountLivePositionResponse.Live.from(result))
    }

    @GetMapping("/series")
    fun series(
        @LoginMemberId memberId: Long,
        @RequestParam(required = false) from: Instant?,
        @RequestParam(required = false) to: Instant?,
    ): ResponseEntity<AccountLivePositionResponse.Series> {
        val result = accountLivePositionFacade.series(AccountLivePositionCriteria.Series(memberId, from, to))
        return ResponseEntity.ok(AccountLivePositionResponse.Series.from(result))
    }
}
