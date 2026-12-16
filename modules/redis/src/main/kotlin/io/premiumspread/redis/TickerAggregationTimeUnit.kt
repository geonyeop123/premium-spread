package io.premiumspread.redis

import java.time.Duration

/**
 * Ticker 집계 데이터 시간 단위
 *
 * ZSet 저장/조회 시 사용되는 시간 단위별 키 생성 및 TTL 관리
 */
enum class TickerAggregationTimeUnit(private val unit: String, val ttl: Duration) {
    SECONDS("seconds", RedisTtl.SECONDS_DATA),
    MINUTES("minutes", RedisTtl.MINUTES_DATA),
    HOURS("hours", RedisTtl.HOURS_DATA),
    ;

    /** 형식은 [RedisKeyGenerator.tickerTimeSeriesKey]가 소유한다. */
    fun keyFor(exchange: String, symbol: String, quote: String): String =
        RedisKeyGenerator.tickerTimeSeriesKey(unit, exchange, symbol, quote)
}
