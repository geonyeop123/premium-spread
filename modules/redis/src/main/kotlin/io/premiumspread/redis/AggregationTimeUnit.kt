package io.premiumspread.redis

import java.time.Duration

/**
 * 집계 데이터 시간 단위
 *
 * ZSet 저장/조회 시 사용되는 시간 단위별 키 생성 및 TTL 관리
 */
enum class AggregationTimeUnit(private val unit: String, val ttl: Duration) {
    SECONDS("seconds", RedisTtl.SECONDS_DATA),
    MINUTES("minutes", RedisTtl.MINUTES_DATA),
    HOURS("hours", RedisTtl.HOURS_DATA),
    DAYS("days", RedisTtl.DAYS_DATA),
    ;

    /** Legacy symbol-only key. 형식은 [RedisKeyGenerator.premiumLegacyAggregationKey]가 소유한다. */
    fun keyFor(symbol: String): String = RedisKeyGenerator.premiumLegacyAggregationKey(unit, symbol)
}
