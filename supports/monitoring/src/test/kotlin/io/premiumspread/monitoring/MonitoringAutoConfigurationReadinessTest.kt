package io.premiumspread.monitoring

import com.fasterxml.jackson.databind.ObjectMapper
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.Mockito
import org.springframework.boot.actuate.health.Health
import org.springframework.boot.actuate.health.HealthIndicator
import org.springframework.boot.actuate.health.Status
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.availability.ApplicationAvailability
import org.springframework.boot.availability.ReadinessState
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.data.redis.core.RedisCallback
import org.springframework.data.redis.core.StringRedisTemplate
import java.sql.Connection
import javax.sql.DataSource

@DisplayName("MonitoringAutoConfiguration readiness 정책")
class MonitoringAutoConfigurationReadinessTest {

    private val contextRunner = ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(MonitoringAutoConfiguration::class.java))
        .withBean(ObjectMapper::class.java, { ObjectMapper() })
        .withBean(MeterRegistry::class.java, { SimpleMeterRegistry() })
        .withBean(ApplicationAvailability::class.java, { acceptingTraffic() })
        .withBean(DataSource::class.java, { validDataSource() })
        .withBean(StringRedisTemplate::class.java, { pingRedis() })

    @Test
    fun `spring application name이 없으면 기동에 실패한다`() {
        contextRunner.run { context ->
            assertThat(context).hasFailed()
            assertThat(context.startupFailure).rootCause()
                .isInstanceOf(IllegalStateException::class.java)
                .hasMessageContaining("spring.application.name")
        }
    }

    @Test
    fun `모르는 spring application name이면 기동에 실패한다`() {
        contextRunner
            .withPropertyValues("spring.application.name=other")
            .run { context ->
                assertThat(context).hasFailed()
                assertThat(context.startupFailure).rootCause()
                    .isInstanceOf(IllegalStateException::class.java)
                    .hasMessageContaining("other")
            }
    }

    @Test
    fun `readiness bean을 따로 등록해도 모르는 이름이면 기동에 실패한다`() {
        contextRunner
            .withPropertyValues("spring.application.name=other")
            .withBean("readinessStateHealthIndicator", HealthIndicator::class.java, { HealthIndicator { Health.up().build() } })
            .run { context ->
                assertThat(context).hasFailed()
                assertThat(context.startupFailure).rootCause().isInstanceOf(IllegalStateException::class.java)
            }
    }

    @Test
    fun `api 이름이면 DB와 Redis 기준 readiness를 낸다`() {
        contextRunner
            .withPropertyValues("spring.application.name=api")
            .run { context ->
                assertThat(context).hasNotFailed()
                val health = context.getBean("readinessStateHealthIndicator", HealthIndicator::class.java).health()

                assertThat(health.status).isEqualTo(Status.UP)
                assertThat(health.details["policy"]).isEqualTo("db_redis")
            }
    }

    @Test
    fun `batch 이름이면 ingestion 포함 readiness를 낸다`() {
        contextRunner
            .withPropertyValues("spring.application.name=premium-spread-batch", "batch.scheduling.enabled=false")
            .run { context ->
                assertThat(context).hasNotFailed()
                val health = context.getBean("readinessStateHealthIndicator", HealthIndicator::class.java).health()

                assertThat(health.status).isEqualTo(Status.UP)
                assertThat(health.details["policy"]).isEqualTo("db_redis_ingestion")
            }
    }

    private fun acceptingTraffic(): ApplicationAvailability {
        val availability = Mockito.mock(ApplicationAvailability::class.java)
        Mockito.`when`(availability.readinessState).thenReturn(ReadinessState.ACCEPTING_TRAFFIC)
        return availability
    }

    private fun validDataSource(): DataSource {
        val connection = Mockito.mock(Connection::class.java)
        Mockito.`when`(connection.isValid(2)).thenReturn(true)
        val dataSource = Mockito.mock(DataSource::class.java)
        Mockito.`when`(dataSource.connection).thenReturn(connection)
        return dataSource
    }

    private fun pingRedis(): StringRedisTemplate {
        val template = Mockito.mock(StringRedisTemplate::class.java)
        Mockito.`when`(template.execute(ArgumentMatchers.any<RedisCallback<String>>())).thenReturn("PONG")
        return template
    }
}
