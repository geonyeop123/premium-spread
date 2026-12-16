package io.premiumspread.redis.support

import org.slf4j.LoggerFactory
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.data.redis.core.ZSetOperations.TypedTuple
import org.springframework.data.redis.core.script.DefaultRedisScript
import org.springframework.data.redis.core.script.RedisScript
import org.springframework.stereotype.Component
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import java.time.Duration
import java.time.Clock
import java.time.Instant

/**
 * ZSet 기반 시계열 데이터 저장/조회 공통 유틸리티
 *
 * score = epochMilli (timestamp), value = 직렬화된 문자열.
 * 한 관측 시각(score)에는 member 가 하나만 남는다 — [add]가 같은 score 를 지우고 넣는다.
 */
@Component
@ConditionalOnMissingBean(TimeSeriesCacheSupport::class)
class TimeSeriesCacheSupport(private val redisTemplate: StringRedisTemplate, private val clock: Clock) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * ZSet에 시계열 데이터 저장 (동일 timestamp 교체)
     *
     * 같은 score 삭제 → ZADD → TTL → retention 삭제를 Lua 스크립트 한 번으로 실행한다(#221). 따로 보내면 job lease 가
     * 만료돼 writer 둘이 겹칠 때 같은 score 에 member 가 둘 남아 집계 count·avg 가 오염된다. Redis 는 스크립트를
     * 원자적으로 실행하므로 같은 key·score 동시 쓰기의 결과는 마지막에 실행된 member 하나다.
     *
     * @param key Redis ZSet 키
     * @param value 직렬화된 값
     * @param timestamp 데이터 시점
     * @param ttl ZSet 키 TTL
     * @param retentionPeriod TTL 이전 오래된 데이터 삭제 기간 (기본값 = ttl). `now - retentionPeriod` 이하 score 를 지운다
     */
    fun add(
        key: String,
        value: String,
        timestamp: Instant,
        ttl: Duration,
        retentionPeriod: Duration = ttl,
    ) {
        val score = timestamp.toEpochMilli()
        val cutoff = clock.instant().minus(retentionPeriod).toEpochMilli()
        redisTemplate.execute(
            ADD_SCRIPT,
            listOf(key),
            score.toString(),
            value,
            ttl.toMillis().toString(),
            cutoff.toString(),
        )
        log.debug("Added to ZSet: {} score={}", key, score)
    }

    /**
     * ZSet에서 시간 범위로 데이터 조회
     *
     * @param key Redis ZSet 키
     * @param from 시작 시점 (inclusive)
     * @param to 종료 시점 (exclusive)
     * @return (score, value) 튜플 리스트
     */
    fun rangeByTime(
        key: String,
        from: Instant,
        to: Instant,
    ): List<TypedTuple<String>> {
        require(from < to) { "Time-series range must satisfy from < to." }
        return redisTemplate.opsForZSet().rangeByScoreWithScores(
            key,
            from.toEpochMilli().toDouble(),
            Math.nextDown(to.toEpochMilli().toDouble()),
        )?.toList() ?: emptyList()
    }

    /**
     * TypedTuple에서 timestamp 추출
     */
    fun extractTimestamp(entry: TypedTuple<String>): Instant? = entry.score?.toLong()?.let { Instant.ofEpochMilli(it) }

    private companion object {
        /** KEYS[1]=key, ARGV = score, member, ttl ms, retention cutoff(epoch ms, 이하 삭제). */
        val ADD_SCRIPT: RedisScript<Long> = DefaultRedisScript(
            """
            redis.call('ZREMRANGEBYSCORE', KEYS[1], ARGV[1], ARGV[1])
            redis.call('ZADD', KEYS[1], ARGV[1], ARGV[2])
            redis.call('PEXPIRE', KEYS[1], ARGV[3])
            redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', ARGV[4])
            return 1
            """.trimIndent(),
            Long::class.java,
        )
    }
}
