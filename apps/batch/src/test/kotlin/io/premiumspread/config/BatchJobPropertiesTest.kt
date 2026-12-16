package io.premiumspread.config

import io.premiumspread.application.common.DefaultJobConfigProvider
import io.premiumspread.application.common.JobConfig
import io.premiumspread.domain.job.JobId
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.boot.context.properties.bind.Bindable
import org.springframework.boot.context.properties.bind.Binder
import org.springframework.boot.context.properties.bind.PropertySourcesPlaceholdersResolver
import org.springframework.boot.context.properties.source.ConfigurationPropertySources
import org.springframework.boot.env.YamlPropertySourceLoader
import org.springframework.core.env.EnumerablePropertySource
import org.springframework.core.env.MapPropertySource
import org.springframework.core.env.MutablePropertySources
import org.springframework.core.io.ClassPathResource
import java.time.Duration

/**
 * Job lock 값의 정본은 [DefaultJobConfigProvider] 하나다(이슈 #220 D10). [BatchJobProperties] 와 yml 은 env override 만
 * 나른다. env 를 비웠을 때와 줬을 때 실효값이 변경 전과 같은지를 여기서 본다(계약 승인 조건 1).
 */
class BatchJobPropertiesTest {

    @Test
    fun `env 를 주지 않으면 yml 바인딩 결과가 20개 JobId 전부에서 DefaultJobConfigProvider 와 같다`() {
        val properties = bind(emptyMap())

        assertThat(JobId.entries).hasSize(20)
        JobId.entries.forEach { jobId ->
            assertThat(properties.get(jobId)).describedAs(jobId.name).isEqualTo(DefaultJobConfigProvider.get(jobId))
        }
        // 변경 전 yml 기본값과 같은 값이다 — 대표로 fx 를 숫자로 고정한다.
        assertThat(properties.get(JobId.FX_INGESTION))
            .isEqualTo(JobConfig(JobId.FX_INGESTION, "lock:fx", Duration.ofSeconds(35), Duration.ofSeconds(30)))
    }

    @Test
    fun `env override 는 그 필드만 바꾸고 나머지는 DefaultJobConfigProvider 값이다`() {
        val lease = bind(mapOf("FX_JOB_LEASE" to "40s")).get(JobId.FX_INGESTION)
        assertThat(lease).isEqualTo(JobConfig(JobId.FX_INGESTION, "lock:fx", Duration.ofSeconds(40), Duration.ofSeconds(30)))

        val lockKey = bind(mapOf("FX_JOB_LOCK_KEY" to "lock:fx2")).get(JobId.FX_INGESTION)
        assertThat(lockKey).isEqualTo(JobConfig(JobId.FX_INGESTION, "lock:fx2", Duration.ofSeconds(35), Duration.ofSeconds(30)))

        val both = bind(mapOf("FX_JOB_LEASE" to "40s", "FX_JOB_LOCK_KEY" to "lock:fx2"))
        assertThat(both.get(JobId.FX_INGESTION))
            .isEqualTo(JobConfig(JobId.FX_INGESTION, "lock:fx2", Duration.ofSeconds(40), Duration.ofSeconds(30)))
        JobId.entries.filter { it != JobId.FX_INGESTION }.forEach { jobId ->
            assertThat(both.get(jobId)).describedAs(jobId.name).isEqualTo(DefaultJobConfigProvider.get(jobId))
        }
    }

    @Test
    fun `빈 lock key env 는 미지정으로 본다`() {
        assertThat(
            bind(mapOf("FX_JOB_LOCK_KEY" to "", "PREMIUM_JOB_LOCK_KEY" to "  ")).let {
            listOf(it.get(JobId.FX_INGESTION), it.get(JobId.PREMIUM_REALTIME))
        },
        ).containsExactly(DefaultJobConfigProvider.get(JobId.FX_INGESTION), DefaultJobConfigProvider.get(JobId.PREMIUM_REALTIME))
    }

    @Test
    fun `override 가 기본값과 합쳐 lease 가 timeout 이하가 되면 바인딩에서 거부한다`() {
        // timeout 기본 30s 위에 lease 만 20s 로 덮으면 lease > timeout 이 깨진다.
        assertThatThrownBy { bind(mapOf("FX_JOB_LEASE" to "20s")) }.hasRootCauseInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy {
            BatchJobProperties(
                fxIngestion = BatchJobProperties.LockOverride(lease = Duration.ofSeconds(5), executionTimeout = Duration.ofSeconds(5)),
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `BatchJobProperties 와 yml batch jobs 블록에 lock 기본값이 없다`() {
        val defaults = BatchJobProperties()
        val overrides = BatchJobProperties::class.java.declaredFields
            .filter { it.type == BatchJobProperties.LockOverride::class.java }
            .onEach { it.isAccessible = true }
            .map { it.get(defaults) as BatchJobProperties.LockOverride }
        assertThat(overrides).hasSize(20).allSatisfy { assertThat(it).isEqualTo(BatchJobProperties.LockOverride()) }

        val jobValues = YamlPropertySourceLoader().load("application", ClassPathResource("application.yml"))
            .filterIsInstance<EnumerablePropertySource<*>>()
            .flatMap { source -> source.propertyNames.filter { it.startsWith("batch.jobs.") }.map { it to source.getProperty(it).toString() } }
        assertThat(jobValues).hasSize(60)
        assertThat(jobValues).allSatisfy { (key, value) ->
            assertThat(value).describedAs(key).matches("""\$\{[A-Z_]+:}""")
        }
    }

    private fun bind(env: Map<String, String>): BatchJobProperties {
        val sources = MutablePropertySources()
        if (env.isNotEmpty()) sources.addFirst(MapPropertySource("env", env))
        YamlPropertySourceLoader().load("application", ClassPathResource("application.yml")).forEach(sources::addLast)
        val binder = Binder(ConfigurationPropertySources.from(sources), PropertySourcesPlaceholdersResolver(sources))
        return binder.bind("batch.jobs", Bindable.of(BatchJobProperties::class.java)).get()
    }
}
