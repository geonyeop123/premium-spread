package io.premiumspread.monitoring

import com.fasterxml.jackson.databind.ObjectMapper
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.availability.ApplicationAvailability
import org.springframework.boot.availability.ApplicationAvailabilityBean
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.core.env.MapPropertySource

@DisplayName("MonitoringAutoConfiguration AlertService 선택")
class MonitoringAutoConfigurationAlertServiceTest {

    private val contextRunner = ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(MonitoringAutoConfiguration::class.java))
        // readiness 정책은 앱 이름이 없으면 기동 실패다. 실제 앱 이름을 선언한다.
        .withPropertyValues("spring.application.name=api")
        .withBean(ObjectMapper::class.java, { ObjectMapper() })
        .withBean(MeterRegistry::class.java, { SimpleMeterRegistry() })
        .withBean(ApplicationAvailability::class.java, { ApplicationAvailabilityBean() })

    @Test
    fun `webhook 설정이 없으면 LogAlertService를 쓴다`() {
        contextRunner.run { context ->
            assertThat(context).hasNotFailed()
            assertThat(context).hasSingleBean(AlertService::class.java)
            assertThat(context.getBean(AlertService::class.java)).isInstanceOf(LogAlertService::class.java)
        }
    }

    @Test
    fun `webhook이 빈 문자열이면 LogAlertService를 쓴다`() {
        contextRunner
            .withPropertyValues("alert.slack.webhook-url=")
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context).hasSingleBean(AlertService::class.java)
                assertThat(context.getBean(AlertService::class.java)).isInstanceOf(LogAlertService::class.java)
            }
    }

    @Test
    fun `webhook이 공백뿐이면 LogAlertService를 쓴다`() {
        contextRunner
            .withPropertyValues("alert.slack.webhook-url=   ")
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context).hasSingleBean(AlertService::class.java)
                assertThat(context.getBean(AlertService::class.java)).isInstanceOf(LogAlertService::class.java)
            }
    }

    @Test
    fun `webhook에 값이 있으면 SlackAlertService를 쓴다`() {
        contextRunner
            .withPropertyValues("alert.slack.webhook-url=http://localhost:1/webhook")
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context).hasSingleBean(AlertService::class.java)
                assertThat(context.getBean(AlertService::class.java)).isInstanceOf(SlackAlertService::class.java)
            }
    }

    @Test
    fun `prd 프로필처럼 SLACK_WEBHOOK_URL이 비어 있어도 컨텍스트가 뜨고 LogAlertService를 쓴다`() {
        // apps/api·apps/batch application-prd.yml 의 `webhook-url: ${SLACK_WEBHOOK_URL:}` 를 그대로 재현한다.
        contextRunner
            .withInitializer { context ->
                context.environment.setActiveProfiles("prd")
                context.environment.propertySources.addFirst(
                    MapPropertySource("systemEnvironment-stub", mapOf("SLACK_WEBHOOK_URL" to "")),
                )
            }
            .withPropertyValues("alert.slack.webhook-url=\${SLACK_WEBHOOK_URL:}")
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context.environment.activeProfiles).containsExactly("prd")
                assertThat(context.getBean(AlertService::class.java)).isInstanceOf(LogAlertService::class.java)
            }
    }
}
