package io.premiumspread.monitoring

import org.springframework.boot.autoconfigure.condition.ConditionOutcome
import org.springframework.boot.autoconfigure.condition.SpringBootCondition
import org.springframework.context.annotation.ConditionContext
import org.springframework.core.type.AnnotatedTypeMetadata

/**
 * `alert.slack.webhook-url` 이 공백이 아닌 값일 때만 일치한다.
 *
 * `@ConditionalOnProperty` 는 빈 문자열도 설정된 값으로 본다. prd 프로필의 `${SLACK_WEBHOOK_URL:}` 처럼
 * 환경 변수가 없어 빈 값이 되면 Slack 대신 [LogAlertService] 로 fallback 해야 하므로 blank 를 따로 거른다.
 */
class OnSlackWebhookConfiguredCondition : SpringBootCondition() {

    override fun getMatchOutcome(context: ConditionContext, metadata: AnnotatedTypeMetadata): ConditionOutcome {
        val webhookUrl = context.environment.getProperty(PROPERTY)
        return if (webhookUrl.isNullOrBlank()) {
            ConditionOutcome.noMatch("$PROPERTY is not set or blank")
        } else {
            ConditionOutcome.match("$PROPERTY is set")
        }
    }

    companion object {
        const val PROPERTY = "alert.slack.webhook-url"
    }
}
