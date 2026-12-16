package io.premiumspread.redis

import io.premiumspread.redis.support.TimeSeriesCacheSupport
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.core.io.support.PathMatchingResourcePatternResolver
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.util.ClassUtils
import java.time.Clock

class RedisFoundationAutoConfigurationTest {
    @Test
    fun `foundation owns time-series beans without component scanning`() {
        ApplicationContextRunner()
            .withConfiguration(
                AutoConfigurations.of(
                    RedisFoundationAutoConfiguration::class.java,
                    RedisTimeSeriesAutoConfiguration::class.java,
                ),
            )
            .withPropertyValues("redis.enabled=true")
            .withBean(StringRedisTemplate::class.java, { mock(StringRedisTemplate::class.java) })
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context).hasSingleBean(RedisFoundationAutoConfiguration::class.java)
                assertThat(context).hasSingleBean(TimeSeriesCacheSupport::class.java)
                assertThat(context).hasSingleBean(Clock::class.java)
                assertThat(context.beanDefinitionNames.toList()).noneMatch { it.contains("redisson", ignoreCase = true) }
            }
    }

    @Test
    fun `Redisson and the distributed lock manager are not on the classpath`() {
        // 이슈 #221: 운영에서 쓰지 않던 Redisson 분산 락을 제거했다. job lock 은 StringRedisTemplate owner token 이다.
        assertThat(ClassUtils.isPresent("org.redisson.api.RedissonClient", null)).isFalse()
        assertThat(ClassUtils.isPresent("io.premiumspread.redis.DistributedLockManager", null)).isFalse()
        assertThat(ClassUtils.isPresent("io.premiumspread.redis.RedissonConfig", null)).isFalse()
        assertThat(ClassUtils.isPresent("io.premiumspread.redis.RedissonClientProperties", null)).isFalse()
    }

    @Test
    fun `foundation is published as a Boot auto-configuration`() {
        val imports = PathMatchingResourcePatternResolver()
            .getResources("classpath*:$AUTO_CONFIGURATION_IMPORTS")
            .flatMap { resource -> resource.inputStream.bufferedReader().use { it.readLines() } }

        assertThat(imports).contains(
            RedisFoundationAutoConfiguration::class.java.name,
            RedisTimeSeriesAutoConfiguration::class.java.name,
        )
    }

    @Test
    fun `redis disabled context does not create custom Redis infrastructure`() {
        ApplicationContextRunner()
            .withConfiguration(
                AutoConfigurations.of(
                    RedisFoundationAutoConfiguration::class.java,
                    RedisTimeSeriesAutoConfiguration::class.java,
                ),
            )
            .withPropertyValues("redis.enabled=false")
            .run { context ->
                assertThat(context).doesNotHaveBean(StringRedisTemplate::class.java)
                assertThat(context).doesNotHaveBean(TimeSeriesCacheSupport::class.java)
            }
    }

    private companion object {
        const val AUTO_CONFIGURATION_IMPORTS =
            "META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports"
    }
}
