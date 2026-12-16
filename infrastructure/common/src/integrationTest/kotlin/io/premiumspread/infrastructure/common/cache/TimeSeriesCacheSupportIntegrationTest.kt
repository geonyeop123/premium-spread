package io.premiumspread.infrastructure.common.cache

import io.premiumspread.redis.support.TimeSeriesCacheSupport
import io.premiumspread.testcontainers.RedisTestContainersConfig
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.data.redis.connection.RedisStandaloneConfiguration
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory
import org.springframework.data.redis.core.StringRedisTemplate
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 실제 Redis ZSet 에서 [TimeSeriesCacheSupport] 의 쓰기·범위 계약을 본다(이슈 #221 AC8).
 * mock 으로는 Lua 스크립트의 원자성과 `[from,to)` 경계를 확인할 수 없다.
 */
@Tag("integration")
class TimeSeriesCacheSupportIntegrationTest {
    private val now = Instant.parse("2026-07-15T00:10:00Z")
    private val key = "ts:it:${javaClass.simpleName}"
    private val connectionFactory = LettuceConnectionFactory(
        RedisStandaloneConfiguration(RedisTestContainersConfig.host(), RedisTestContainersConfig.port()),
    ).also { it.afterPropertiesSet() }
    private val redis = StringRedisTemplate(connectionFactory).also { it.afterPropertiesSet() }
    private val support = TimeSeriesCacheSupport(redis, Clock.fixed(now, ZoneOffset.UTC))

    @BeforeEach
    fun clear() {
        redis.delete(key)
    }

    @AfterEach
    fun close() {
        redis.delete(key)
        connectionFactory.destroy()
    }

    @Test
    fun `rewriting the same score replaces the member`() {
        support.add(key, "${now.toEpochMilli()}:1", now, TTL)
        support.add(key, "${now.toEpochMilli()}:2", now, TTL)

        assertThat(redis.opsForZSet().rangeByScore(key, score(now), score(now))).containsExactly("${now.toEpochMilli()}:2")
        assertThat(redis.opsForZSet().zCard(key)).isEqualTo(1L)
    }

    @Test
    fun `range by time includes from and excludes to`() {
        val from = now.minusSeconds(10)
        val to = now
        support.add(key, "from", from, TTL)
        support.add(key, "middle", from.plusSeconds(5), TTL)
        support.add(key, "to", to, TTL)

        val members = support.rangeByTime(key, from, to).map { it.value }

        assertThat(members).containsExactly("from", "middle")
    }

    @Test
    fun `members at or before the retention cutoff are removed on the next add`() {
        val retention = Duration.ofSeconds(300)
        support.add(key, "older", now.minus(retention).minusMillis(1), TTL, retention)
        support.add(key, "boundary", now.minus(retention), TTL, retention)
        support.add(key, "inside", now.minus(retention).plusMillis(1), TTL, retention)
        support.add(key, "now", now, TTL, retention)

        assertThat(redis.opsForZSet().range(key, 0, -1)).containsExactly("inside", "now")
    }

    @Test
    fun `key ttl is set to at most the requested ttl`() {
        support.add(key, "member", now, TTL)

        val ttlMs = redis.getExpire(key, TimeUnit.MILLISECONDS)

        assertThat(ttlMs).isPositive().isLessThanOrEqualTo(TTL.toMillis())
    }

    @Test
    fun `concurrent writers on the same score leave exactly one member`() {
        val threads = 16
        val executor = Executors.newFixedThreadPool(threads)
        val start = CountDownLatch(1)
        try {
            val futures = (0 until threads).map { index ->
                executor.submit {
                    start.await()
                    support.add(key, "${now.toEpochMilli()}:$index", now, TTL)
                }
            }
            start.countDown()
            futures.forEach { it.get(10, TimeUnit.SECONDS) }
        } finally {
            executor.shutdownNow()
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
        }

        assertThat(redis.opsForZSet().count(key, score(now), score(now))).isEqualTo(1L)
    }

    private fun score(instant: Instant) = instant.toEpochMilli().toDouble()

    private companion object {
        val TTL: Duration = Duration.ofMinutes(5)
    }
}
