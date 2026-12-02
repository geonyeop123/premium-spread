package io.premiumspread.config

import io.premiumspread.application.accountpnl.AccountPnlLedgerSettings
import io.premiumspread.domain.accountpnl.AccountPnlOwnerPolicy
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.runner.ApplicationContextRunner

/**
 * 장부 설정 바인딩 (#183 design D1·D5). 실제 `application.yml` 의 env 기본값 표기를 그대로 property 로 넣는다 —
 * env 가 비면 `seed-krw` 는 빈 문자열로 바인딩된다.
 */
class AccountPnlLedgerConfigurationTest {

    private val runner = ApplicationContextRunner()
        .withUserConfiguration(AccountPnlLedgerConfiguration::class.java)

    @Test
    fun `설정이 비면 허가 목록이 비고 시드는 null 이다`() {
        runner.withPropertyValues("account-pnl.owner.allowed-emails=", "account-pnl.seed-krw=").run { context ->
            assertThat(context).hasNotFailed()
            assertThat(context.getBean(AccountPnlOwnerPolicy::class.java).allowedEmails).isEmpty()
            assertThat(context.getBean(AccountPnlLedgerSettings::class.java).seed).isNull()
        }
    }

    @Test
    fun `property 가 아예 없어도 기동하며 아무도 허가하지 않는다`() {
        runner.run { context ->
            assertThat(context).hasNotFailed()
            assertThat(context.getBean(AccountPnlOwnerPolicy::class.java).isAuthorized("a@example.com")).isFalse()
            assertThat(context.getBean(AccountPnlLedgerSettings::class.java).seed).isNull()
        }
    }

    @Test
    fun `쉼표 목록과 양수 시드를 바인딩한다`() {
        runner.withPropertyValues(
            "account-pnl.owner.allowed-emails= a@example.com , b@example.com",
            "account-pnl.seed-krw=10000000",
        ).run { context ->
            assertThat(context).hasNotFailed()
            val policy = context.getBean(AccountPnlOwnerPolicy::class.java)
            assertThat(policy.isAuthorized("a@example.com")).isTrue()
            assertThat(policy.isAuthorized("b@example.com")).isTrue()
            assertThat(context.getBean(AccountPnlLedgerSettings::class.java).seed?.value).isEqualByComparingTo("10000000")
        }
    }

    @Test
    fun `시드가 0 이면 기동하지 않는다`() {
        runner.withPropertyValues("account-pnl.seed-krw=0").run { context -> assertThat(context).hasFailed() }
    }

    @Test
    fun `시드가 음수면 기동하지 않는다`() {
        runner.withPropertyValues("account-pnl.seed-krw=-1").run { context -> assertThat(context).hasFailed() }
    }

    @Test
    fun `시드가 숫자가 아니면 기동하지 않는다`() {
        runner.withPropertyValues("account-pnl.seed-krw=ten-million").run { context -> assertThat(context).hasFailed() }
    }
}
