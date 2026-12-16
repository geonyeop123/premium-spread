package io.premiumspread.infrastructure.batch.owneralert

import io.mockk.mockk
import io.premiumspread.domain.accountpnl.AccountPnlMailSender
import io.premiumspread.domain.owneralert.OwnerAlertChannels
import io.premiumspread.domain.owneralert.OwnerAlertRouting
import io.premiumspread.email.EmailSender
import io.premiumspread.infrastructure.batch.notification.DiscordWebhookSenderAdapter
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

class OwnerAlertChannelConfigurationTest {

    @Configuration(proxyBeanMethods = false)
    class Stubs {
        @Bean
        fun emailSender(): EmailSender = mockk(relaxed = true)
    }

    private val runner = ApplicationContextRunner()
        .withUserConfiguration(Stubs::class.java, OwnerAlertChannelConfiguration::class.java)

    private val webhook = "owner-alert.discord.webhook.ops=https://discord.example.test/api/webhooks/1/x"
    private val mail = arrayOf("notification.email.enabled=true", "owner-alert.email.enabled=true", "account-pnl-monitor.recipient=owner@example.test")

    private fun ApplicationContextRunner.assertNoChannelBeans() = run { ctx ->
        assertThat(ctx).hasNotFailed()
        assertThat(ctx).doesNotHaveBean(OwnerAlertRouting::class.java)
        assertThat(ctx).doesNotHaveBean(DiscordWebhookSenderAdapter::class.java)
        assertThat(ctx).doesNotHaveBean(AccountPnlMailSender::class.java)
    }

    @Test
    fun `PnL 모니터가 꺼져 있어도 Discord 채널이면 라우팅과 Discord sender 가 뜬다`() {
        runner.withPropertyValues("account-pnl-monitor.enabled=false", "owner-alert.discord.enabled=true", webhook).run { ctx ->
            assertThat(ctx).hasNotFailed()
            assertThat(ctx).hasSingleBean(DiscordWebhookSenderAdapter::class.java)
            assertThat(ctx).doesNotHaveBean(AccountPnlMailSender::class.java)
            assertThat(ctx.getBean(OwnerAlertRouting::class.java).channels)
                .isEqualTo(OwnerAlertChannels(email = false, discord = true))
        }
    }

    @Test
    fun `메일 채널만이면 메일 sender 와 라우팅`() {
        runner.withPropertyValues(*mail).run { ctx ->
            assertThat(ctx).hasNotFailed()
            assertThat(ctx).hasSingleBean(AccountPnlMailSender::class.java)
            assertThat(ctx).doesNotHaveBean(DiscordWebhookSenderAdapter::class.java)
            assertThat(ctx.getBean(OwnerAlertRouting::class.java).channels)
                .isEqualTo(OwnerAlertChannels(email = true, discord = false))
        }
    }

    @Test
    fun `SMTP 와 수신 주소만 있고 owner 메일 미설정이면 채널 bean 이 없다`() {
        runner.withPropertyValues("notification.email.enabled=true", "account-pnl-monitor.recipient=owner@example.test")
            .assertNoChannelBeans()
    }

    @Test
    fun `채널이 준비되지 않으면 bean 이 없다`() {
        runner.assertNoChannelBeans()
        runner.withPropertyValues("owner-alert.discord.enabled=true").assertNoChannelBeans()
        runner.withPropertyValues("notification.email.enabled=true").assertNoChannelBeans()
    }

    @Test
    fun `scheduling 이 꺼지면 bean 이 없다`() {
        runner.withPropertyValues(*mail, "batch.scheduling.enabled=false").assertNoChannelBeans()
    }

    /** bare `scheduling.enabled` 는 이 저장소의 키가 아니다(#220). 그 값으로는 채널을 끄지 않는다. */
    @Test
    fun `bare scheduling enabled false 는 채널을 끄지 않는다`() {
        runner.withPropertyValues(*mail, "scheduling.enabled=false").run { ctx ->
            assertThat(ctx).hasNotFailed()
            assertThat(ctx).hasSingleBean(OwnerAlertRouting::class.java)
            assertThat(ctx).hasSingleBean(AccountPnlMailSender::class.java)
        }
    }

    @Test
    fun `채널 ready 면 Discord 켜짐과 무관하게 webhook 과 override 를 검증한다`() {
        val badWebhook = "owner-alert.discord.webhook.ops=http://discord.example.test/x"
        val webhookCause = "owner-alert.discord.webhook.ops must be an https URL"
        val cases = listOf(
            arrayOf("owner-alert.discord.enabled=true", badWebhook) to webhookCause,
            arrayOf(*mail, badWebhook) to webhookCause,
            arrayOf(*mail, "owner-alert.routes.ops-recovered.push=loud") to
                "owner-alert.routes.ops-recovered.push must be silent, sound or here",
        )
        cases.forEach { (props, expectedCause) ->
            runner.withPropertyValues(*props).run { ctx ->
                assertThat(ctx).hasFailed()
                val messages = generateSequence(ctx.startupFailure) { it.cause }.mapNotNull { it.message }.toList()
                assertThat(messages).anyMatch { it.contains(expectedCause) }
                assertThat(messages).noneMatch { it.contains("discord.example.test/x") || it.contains("loud") }
            }
        }
    }
}
