package io.premiumspread.application.accountpnl

import io.premiumspread.domain.accountpnl.SeedKrw

/**
 * 장부 조회 설정 (#183 design D5). [seed] 가 null 이면 시드 미설정이라 `seedKrw`·`returnPercent` 가 null 이다.
 * nullable bean 을 직접 주입하지 않으려고 둔 작은 holder 다.
 */
data class AccountPnlLedgerSettings(val seed: SeedKrw?) {
    override fun toString(): String = "AccountPnlLedgerSettings(seedConfigured=${seed != null})"
}
