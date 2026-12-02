package io.premiumspread.application.accountpnl

import java.time.Instant

/**
 * 확정 손익 장부 조회 입력 (#183 design D3). `memberId` 는 controller 가 인증 principal 에서 채운다.
 */
class AccountPnlLedgerCriteria private constructor() {

    /** 건 목록 한 페이지. [from]·[to] 는 `opened_at` 의 `[from, to)`, [cursor] 는 이전 응답의 `nextCursor`. */
    data class Episodes(val memberId: Long, val from: Instant?, val to: Instant?, val cursor: String?, val size: Int)

    /** 전체 기간 요약. */
    data class Summary(val memberId: Long)
}
