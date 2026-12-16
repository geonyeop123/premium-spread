package io.premiumspread.monitoring

import com.fasterxml.jackson.databind.ObjectMapper
import io.micrometer.core.instrument.config.MeterFilter
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.actuate.autoconfigure.availability.AvailabilityHealthContributorAutoConfiguration
import org.springframework.boot.availability.ApplicationAvailability
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Conditional
import org.springframework.core.env.Environment
import org.springframework.data.redis.core.StringRedisTemplate
import javax.sql.DataSource

/**
 * 모니터링 자동 설정
 */
@AutoConfiguration(before = [AvailabilityHealthContributorAutoConfiguration::class])
@EnableConfigurationProperties(SlackAlertProperties::class)
class MonitoringAutoConfiguration {

    /**
     * readiness 정책은 앱 이름으로 한 번 정한다. 모르는 이름이면 기동을 멈춘다.
     * readiness bean 재정의와 무관하게 항상 만들어지므로 검증을 건너뛸 수 없다.
     */
    @Bean
    fun dependencyReadinessPolicy(environment: Environment): DependencyReadinessHealthIndicator.ApplicationPolicy =
        DependencyReadinessHealthIndicator.ApplicationPolicy.fromApplicationName(
            environment.getProperty("spring.application.name"),
        )

    @Bean
    @ConditionalOnMissingBean(name = ["readinessStateHealthIndicator"])
    fun readinessStateHealthIndicator(
        availability: ApplicationAvailability,
        policy: DependencyReadinessHealthIndicator.ApplicationPolicy,
        environment: Environment,
        dataSources: ObjectProvider<DataSource>,
        redisTemplates: ObjectProvider<StringRedisTemplate>,
        ingestionHealth: ObjectProvider<CriticalIngestionHealth>,
    ) = DependencyReadinessHealthIndicator(
        availability,
        policy,
        environment,
        dataSources,
        redisTemplates,
        ingestionHealth,
    )

    @Bean
    fun boundedMetricTagFilter(): MeterFilter = BoundedMetricTagFilter()

    @Bean
    fun httpUriCardinalityFilter(): MeterFilter = MeterFilter.maximumAllowableTags(
        OperationalMetricPolicy.Names.HTTP_REQUESTS,
        "uri",
        100,
        MeterFilter.deny(),
    )

    @Bean
    @Conditional(OnSlackWebhookConfiguredCondition::class)
    fun slackAlertService(
        properties: SlackAlertProperties,
        objectMapper: ObjectMapper,
    ): AlertService = SlackAlertService(properties, objectMapper)

    @Bean
    @ConditionalOnMissingBean(AlertService::class)
    fun logAlertService(): AlertService = LogAlertService()

    @Bean
    fun applicationHealthIndicator(): ApplicationHealthIndicator = ApplicationHealthIndicator()
}
