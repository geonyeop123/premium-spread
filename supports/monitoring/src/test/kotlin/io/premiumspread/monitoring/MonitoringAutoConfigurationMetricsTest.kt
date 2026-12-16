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

@DisplayName("MonitoringAutoConfiguration metric 등록")
class MonitoringAutoConfigurationMetricsTest {

    private val contextRunner = ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(MonitoringAutoConfiguration::class.java))
        .withPropertyValues("spring.application.name=api")
        .withBean(ObjectMapper::class.java, { ObjectMapper() })
        .withBean(MeterRegistry::class.java, { SimpleMeterRegistry() })
        .withBean(ApplicationAvailability::class.java, { ApplicationAvailabilityBean() })

    @Test
    fun `갱신 경로가 없는 premium ticker fx gauge를 등록하지 않는다`() {
        contextRunner.run { context ->
            assertThat(context).hasNotFailed()
            val registry = context.getBean(MeterRegistry::class.java)
            val names = registry.meters.map { meter -> meter.id.name }

            assertThat(names).doesNotContain("premium.rate.current", "ticker.price.current", "fx.rate.current")
            assertThat(context).doesNotHaveBean("metricsConfig")
            assertThat(context).doesNotHaveBean("premiumMetrics")
        }
    }
}
