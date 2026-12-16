package io.premiumspread.config

import io.premiumspread.support.BatchIntegrationTestBase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.actuate.health.HealthIndicator
import org.springframework.boot.actuate.health.Status
import org.springframework.core.env.Environment

/** 실제 앱 이름으로 뜬 batch context가 readiness 정책을 이름으로 고르고 UP을 낸다. */
class BatchReadinessIntegrationTest : BatchIntegrationTestBase() {

    @Autowired
    lateinit var environment: Environment

    @Autowired
    @Qualifier("readinessStateHealthIndicator")
    lateinit var readiness: HealthIndicator

    @Test
    fun `batch 앱 이름으로 뜬 context의 readiness는 DB Redis 기준 UP이다`() {
        val health = readiness.health()

        assertThat(environment.getProperty("spring.application.name")).isEqualTo("premium-spread-batch")
        assertThat(health.status).isEqualTo(Status.UP)
        assertThat(health.details["policy"]).isEqualTo("db_redis_ingestion")
    }
}
