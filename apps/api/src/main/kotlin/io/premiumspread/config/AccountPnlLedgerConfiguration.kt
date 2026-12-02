package io.premiumspread.config

import io.premiumspread.application.accountpnl.AccountPnlLedgerSettings
import io.premiumspread.domain.accountpnl.AccountPnlOwnerPolicy
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * 확정 손익 장부 배선 (#183 design D1·D5). 값은 [AccountPnlLedgerProperties] 가 소유하고 여기서는 Domain 값으로 옮긴다.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AccountPnlLedgerProperties::class)
class AccountPnlLedgerConfiguration {

    @Bean
    fun accountPnlOwnerPolicy(properties: AccountPnlLedgerProperties): AccountPnlOwnerPolicy = properties.toOwnerPolicy()

    @Bean
    fun accountPnlLedgerSettings(properties: AccountPnlLedgerProperties): AccountPnlLedgerSettings =
        properties.toSettings()
}
