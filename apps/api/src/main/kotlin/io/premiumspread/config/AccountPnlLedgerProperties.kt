package io.premiumspread.config

import io.premiumspread.application.accountpnl.AccountPnlLedgerSettings
import io.premiumspread.domain.accountpnl.AccountPnlOwnerPolicy
import io.premiumspread.domain.accountpnl.SeedKrw
import org.springframework.boot.context.properties.ConfigurationProperties
import java.math.BigDecimal

/**
 * 확정 손익 장부 설정 (#183 design D1·D5).
 *
 * - `owner.allowed-emails`: 장부를 볼 수 있는 회원 이메일. 기본값은 거래 준비 허가 목록 env 이고, 둘 다 비면
 *   아무도 볼 수 없다(fail-closed, 판정은 [AccountPnlOwnerPolicy]).
 * - `seed-krw`: 수익률 분모. env 가 비면 빈 문자열이 null 로 바인딩돼 시드 미설정이다. 숫자가 아니면 바인딩이,
 *   0 이하면 [SeedKrw] 생성이 실패해 **기동하지 않는다** — 잘못된 시드로 틀린 수익률을 내느니 띄우지 않는다.
 */
@ConfigurationProperties(prefix = "account-pnl")
data class AccountPnlLedgerProperties(val owner: Owner = Owner(), val seedKrw: BigDecimal? = null) {
    private val seed: SeedKrw? = seedKrw?.let(::SeedKrw)

    data class Owner(val allowedEmails: Set<String> = emptySet())

    fun toOwnerPolicy(): AccountPnlOwnerPolicy = AccountPnlOwnerPolicy(owner.allowedEmails)

    fun toSettings(): AccountPnlLedgerSettings = AccountPnlLedgerSettings(seed)

    override fun toString(): String =
        "AccountPnlLedgerProperties(allowedEmailCount=${owner.allowedEmails.size}, seedConfigured=${seed != null})"
}
