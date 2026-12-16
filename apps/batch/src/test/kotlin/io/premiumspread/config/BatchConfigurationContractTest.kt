package io.premiumspread.config

import io.premiumspread.interfaces.scheduling.BatchSchedulingProperties
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.core.io.ClassPathResource
import java.time.Duration

class BatchConfigurationContractTest {
    @Test
    fun `Batch management endpoint는 application port와 분리되고 loopback에만 bind한다`() {
        val yaml = ClassPathResource("application.yml").inputStream.bufferedReader().use { it.readText() }

        assertThat(yaml).contains(
            "address: \${MANAGEMENT_ADDRESS:127.0.0.1}",
            "port: \${MANAGEMENT_PORT:9081}",
            "include: health,prometheus",
        )
    }

    @Test
    fun `scheduler와 aggregation은 동일한 명시적 zone 환경변수 계약을 사용한다`() {
        val yaml = ClassPathResource("application.yml").inputStream.bufferedReader().use { it.readText() }

        assertThat(yaml).contains(
            "zone: \${AGGREGATION_ZONE:Asia/Seoul}",
        )
        assertThat(yaml).doesNotContain("BATCH_SCHEDULING_ZONE")
    }

    @Test
    fun `잘못된 scheduler cron은 설정 binding 단계에서 거부한다`() {
        assertThatThrownBy {
            BatchSchedulingProperties.PremiumAggregation(minuteCron = "not-a-cron")
        }.isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("minuteCron")
    }

    @Test
    fun `실계정 두 Job 의 fixed-rate 가 0 이면 설정 binding 단계에서 거부한다`() {
        listOf("account-pnl-monitor", "account-realized-pnl").forEach { job ->
            ApplicationContextRunner()
                .withUserConfiguration(SchedulingPropertiesBinding::class.java)
                .withPropertyValues("batch.scheduling.$job.fixed-rate=0s")
                .run { ctx -> assertThat(ctx).describedAs(job).hasFailed() }
        }
    }

    @Test
    fun `실계정 두 Job 의 fixed-rate 기본값은 60초와 300초다`() {
        ApplicationContextRunner()
            .withUserConfiguration(SchedulingPropertiesBinding::class.java)
            .run { ctx ->
                val props = ctx.getBean(BatchSchedulingProperties::class.java)
                assertThat(props.accountPnlMonitor.fixedRate).isEqualTo(Duration.ofSeconds(60))
                assertThat(props.accountRealizedPnl.fixedRate).isEqualTo(Duration.ofSeconds(300))
            }
    }

    @EnableConfigurationProperties(BatchSchedulingProperties::class)
    class SchedulingPropertiesBinding
}
