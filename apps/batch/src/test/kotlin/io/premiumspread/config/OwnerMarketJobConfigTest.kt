package io.premiumspread.config

import io.premiumspread.application.common.DefaultJobConfigProvider
import io.premiumspread.application.common.JobConfig
import io.premiumspread.application.job.ownerops.OwnerOpsSignalJob
import io.premiumspread.domain.job.JobId
import io.premiumspread.interfaces.scheduling.BatchSchedulingProperties
import io.premiumspread.interfaces.scheduling.OwnerMarketSignalScheduler
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.boot.context.properties.bind.Bindable
import org.springframework.boot.context.properties.bind.Binder
import org.springframework.boot.context.properties.bind.PropertySourcesPlaceholdersResolver
import org.springframework.boot.context.properties.source.ConfigurationPropertySources
import org.springframework.boot.env.YamlPropertySourceLoader
import org.springframework.core.env.MutablePropertySources
import org.springframework.core.io.ClassPathResource
import org.springframework.scheduling.annotation.Scheduled
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.time.Duration

/** owner 시장 신호 Job 의 lock·주기 설정을 고정한다 (dod AC13). */
class OwnerMarketJobConfigTest {

    @Test
    fun `시장 신호 Job 의 lock 은 설계 값이다`() {
        assertThat(DefaultJobConfigProvider.get(JobId.OWNER_MARKET_SIGNAL)).isEqualTo(MARKET_SIGNAL)
        assertThat(BatchJobProperties().get(JobId.OWNER_MARKET_SIGNAL)).isEqualTo(MARKET_SIGNAL)
    }

    @Test
    fun `yml 바인딩도 같은 값과 30초 주기`() {
        val sources = MutablePropertySources()
        YamlPropertySourceLoader().load("application", ClassPathResource("application.yml"))
            .forEach(sources::addLast)
        val binder = Binder(ConfigurationPropertySources.from(sources), PropertySourcesPlaceholdersResolver(sources))

        val jobs = binder.bind("batch.jobs", Bindable.of(BatchJobProperties::class.java)).get()
        val scheduling = binder.bind("batch.scheduling", Bindable.of(BatchSchedulingProperties::class.java)).get()

        assertThat(jobs.get(JobId.OWNER_MARKET_SIGNAL)).isEqualTo(MARKET_SIGNAL)
        assertThat(scheduling.ownerMarketSignal.fixedRate).isEqualTo(Duration.ofSeconds(30))
        assertThat(scheduling.ownerMarketSignal.startupDelay).isEqualTo(Duration.ofSeconds(10))
    }

    @Test
    fun `시장 신호 기동 지연 기본값은 10초다`() {
        assertThat(BatchSchedulingProperties().ownerMarketSignal.startupDelay).isEqualTo(Duration.ofSeconds(10))
    }

    @Test
    fun `기동 지연이 음수면 생성을 거부한다`() {
        assertThatThrownBy { BatchSchedulingProperties.OwnerMarketSignal(startupDelay = Duration.ofSeconds(-1)) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("ownerMarketSignal.startupDelay")
    }

    @Test
    fun `시장 신호 스케줄러는 기동 지연 설정을 쓴다`() {
        val scheduled = OwnerMarketSignalScheduler::class.java.getMethod("evaluate").getAnnotation(Scheduled::class.java)
        assertThat(scheduled.initialDelayString).isEqualTo("\${batch.scheduling.owner-market-signal.startup-delay:10000}")
    }

    @Test
    fun `runbook 은 박스 정시 보고의 현재 김프 대기와 기동 지연 env 를 적는다`() {
        val text = Files.readString(repoRoot().resolve("docs/runbooks/owner-market-alert.md"))
        assertThat(text).contains("OWNER_MARKET_SIGNAL_STARTUP_DELAY").contains("Box hourly deferred")
    }

    private fun repoRoot(): Path {
        var dir: Path? = Paths.get(System.getProperty("user.dir")).toAbsolutePath()
        while (dir != null && !Files.exists(dir.resolve("docs/runbooks/owner-market-alert.md"))) dir = dir.parent
        return requireNotNull(dir) { "repo root not found from user.dir" }
    }

    @Test
    fun `운영 신호 Job 이 시장 신호 Job 을 감시한다`() {
        assertThat(OwnerOpsSignalJob.MONITORED_JOBS).contains(JobId.OWNER_MARKET_SIGNAL)
    }

    private companion object {
        val MARKET_SIGNAL = JobConfig(
            JobId.OWNER_MARKET_SIGNAL,
            "lock:owner-market:signal",
            Duration.ofSeconds(20),
            Duration.ofSeconds(10),
        )
    }
}
