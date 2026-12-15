package io.premiumspread.application.accountpnl

import java.time.Instant

/** 실계정 열린 포지션 조회 입력 (#198 design D1·D2). `memberId` 는 controller 가 인증 principal 에서 채운다. */
class AccountLivePositionCriteria private constructor() {

    /** 지금 상태 한 장. */
    data class Live(val memberId: Long)

    /** 열린 건 관측 시계열. [from]·[to] 는 `[from, to)`, 둘 다 선택(기본: 열린 시각 ~ 지금). */
    data class Series(val memberId: Long, val from: Instant?, val to: Instant?)
}
