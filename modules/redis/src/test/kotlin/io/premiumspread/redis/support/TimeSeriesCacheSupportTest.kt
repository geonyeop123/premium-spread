package io.premiumspread.redis.support

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.data.redis.core.ZSetOperations
import org.springframework.data.redis.core.script.RedisScript
import java.time.Duration
import java.time.Instant
import java.time.Clock
import java.time.ZoneOffset

class TimeSeriesCacheSupportTest {

    private lateinit var redisTemplate: StringRedisTemplate
    private lateinit var zSetOps: ZSetOperations<String, String>
    private lateinit var sut: TimeSeriesCacheSupport

    @BeforeEach
    fun setUp() {
        redisTemplate = mockk(relaxed = true)
        zSetOps = mockk(relaxed = true)
        every { redisTemplate.opsForZSet() } returns zSetOps
        sut = TimeSeriesCacheSupport(redisTemplate, Clock.fixed(Instant.parse("2026-05-12T00:00:00Z"), ZoneOffset.UTC))
    }

    @Nested
    @DisplayName("add")
    inner class Add {

        @Test
        fun `같은 score 교체 ZADD TTL retention 을 Lua 스크립트 한 번으로 보낸다`() {
            val key = "test:key"
            val timestamp = Instant.ofEpochMilli(1_000_000L)

            sut.add(key, "test-value", timestamp, Duration.ofMinutes(5))

            // 실제 원자성·의미는 infrastructure:common TimeSeriesCacheSupportIntegrationTest 가 실제 Redis 로 검증한다.
            verify(exactly = 1) {
                redisTemplate.execute(
                    any<RedisScript<Long>>(),
                    listOf(key),
                    "1000000",
                    "test-value",
                    "300000",
                    "1778543700000",
                )
            }
            verify(exactly = 0) { redisTemplate.opsForZSet() }
            verify(exactly = 0) { redisTemplate.expire(any(), any<Duration>()) }
        }

        @Test
        fun `retentionPeriod를 별도로 지정하면 cutoff 가 그 기간으로 계산된다`() {
            sut.add("test:key", "v", Instant.ofEpochMilli(1L), Duration.ofMinutes(10), Duration.ofMinutes(5))

            verify(exactly = 1) {
                redisTemplate.execute(any<RedisScript<Long>>(), listOf("test:key"), "1", "v", "600000", "1778543700000")
            }
        }
    }

    @Nested
    @DisplayName("rangeByTime")
    inner class RangeByTime {

        @Test
        fun `시간 범위를 from inclusive to exclusive로 조회한다`() {
            // given
            val key = "test:key"
            val from = Instant.ofEpochMilli(1000L)
            val to = Instant.ofEpochMilli(2000L)
            val tuple = mockk<ZSetOperations.TypedTuple<String>>()
            every { tuple.value } returns "test-value"
            every { tuple.score } returns 1500.0
            every {
                zSetOps.rangeByScoreWithScores(key, 1000.0, Math.nextDown(2000.0))
            } returns setOf(tuple)

            // when
            val result = sut.rangeByTime(key, from, to)

            // then
            assertThat(result).hasSize(1)
            assertThat(result[0].value).isEqualTo("test-value")
        }

        @Test
        fun `조회 결과가 null이면 빈 리스트를 반환한다`() {
            // given
            val key = "test:key"
            val from = Instant.ofEpochMilli(1000L)
            val to = Instant.ofEpochMilli(2000L)
            every {
                zSetOps.rangeByScoreWithScores(key, 1000.0, Math.nextDown(2000.0))
            } returns null

            // when
            val result = sut.rangeByTime(key, from, to)

            // then
            assertThat(result).isEmpty()
        }

        @Test
        fun `빈 범위나 역전 범위를 거부한다`() {
            val at = Instant.ofEpochMilli(1000L)

            assertThatThrownBy { sut.rangeByTime("test:key", at, at) }
                .isInstanceOf(IllegalArgumentException::class.java)
                .hasMessageContaining("from < to")
            assertThatThrownBy { sut.rangeByTime("test:key", at.plusMillis(1), at) }
                .isInstanceOf(IllegalArgumentException::class.java)
                .hasMessageContaining("from < to")
        }
    }

    @Nested
    @DisplayName("extractTimestamp")
    inner class ExtractTimestamp {

        @Test
        fun `score에서 Instant를 추출한다`() {
            // given
            val tuple = mockk<ZSetOperations.TypedTuple<String>>()
            every { tuple.score } returns 1700000000000.0

            // when
            val result = sut.extractTimestamp(tuple)

            // then
            assertThat(result).isEqualTo(Instant.ofEpochMilli(1700000000000L))
        }

        @Test
        fun `score가 null이면 null을 반환한다`() {
            // given
            val tuple = mockk<ZSetOperations.TypedTuple<String>>()
            every { tuple.score } returns null

            // when
            val result = sut.extractTimestamp(tuple)

            // then
            assertThat(result).isNull()
        }
    }
}
