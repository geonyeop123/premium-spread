package io.premiumspread.domain.accountpnl

/**
 * 확정 손익 장부를 볼 수 있는 owner 를 정한다. 규칙은 `TradePreparationOwnerPolicy` 와 같다 —
 * 설정 표기의 공백·빈 항목만 제거하고, 비면 아무도 허가하지 않으며(fail-closed), 저장된 표기와 정확히 일치해야 한다.
 */
class AccountPnlOwnerPolicy(allowedEmails: Collection<String>) {
    val allowedEmails: Set<String> = allowedEmails.map(String::trim).filter(String::isNotEmpty).toSet()

    fun isAuthorized(email: String?): Boolean = email != null && email in allowedEmails
}
