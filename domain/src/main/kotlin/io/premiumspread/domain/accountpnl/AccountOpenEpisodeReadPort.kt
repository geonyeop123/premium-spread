package io.premiumspread.domain.accountpnl

/** 열린 포지션 에피소드 읽기 포트 (#163 design L5). */
fun interface AccountOpenEpisodeReadPort {
    /** `OPEN` 상태 건 하나. 없으면 null. 잠금을 잡지 않는 단순 조회다. */
    fun findOpenEpisode(): OpenEpisodeRef?
}
