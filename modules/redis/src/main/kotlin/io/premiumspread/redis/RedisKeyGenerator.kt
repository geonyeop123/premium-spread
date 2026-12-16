package io.premiumspread.redis

/**
 * Redis 키 생성 유틸리티
 *
 * 키 패턴: {domain}:{sub-domain}:{identifier}:{optional-qualifier}
 */
// One namespace owner prevents incompatible key formats from being duplicated across adapters.
@Suppress("TooManyFunctions")
object RedisKeyGenerator {

    private fun canonical(value: String): String = value.trim().lowercase()

    // Ticker 키
    fun tickerKey(exchange: String, symbol: String): String =
        "ticker:${canonical(exchange)}:${canonical(symbol)}"

    // FX 키
    fun fxKey(base: String, quote: String): String =
        "fx:${canonical(base)}:${canonical(quote)}"

    // Premium 키
    fun premiumKey(symbol: String): String =
        "premium:${canonical(symbol)}"

    /** Pair-aware premium v2 key. Legacy symbol-only keys remain read-only during cutover. */
    fun premiumV2Key(koreaExchange: String, foreignExchange: String, symbol: String): String =
        "premium:${canonical(koreaExchange)}:${canonical(foreignExchange)}:${canonical(symbol)}"

    fun premiumV2SecondsKey(koreaExchange: String, foreignExchange: String, symbol: String): String =
        "${premiumV2Key(koreaExchange, foreignExchange, symbol)}:seconds"

    fun premiumV2AggregationKey(
        koreaExchange: String,
        foreignExchange: String,
        symbol: String,
        timeUnit: String,
    ): String = "${premiumV2Key(koreaExchange, foreignExchange, symbol)}:${canonical(timeUnit)}"

    fun premiumV2SummaryKey(
        koreaExchange: String,
        foreignExchange: String,
        symbol: String,
        interval: String,
    ): String = "${premiumV2Key(koreaExchange, foreignExchange, symbol)}:summary:${canonical(interval)}"

    /**
     * Ticker 시계열 ZSet key. 같은 거래소·심볼이라도 quote 가 다르면 다른 시장이므로 key 에 quote 를 담는다(#221).
     * 시간 단위 enum([TickerAggregationTimeUnit])은 단위와 TTL 만 소유하고 형식은 여기에 위임한다.
     */
    fun tickerTimeSeriesKey(unit: String, exchange: String, symbol: String, quote: String): String =
        "ticker:${canonical(unit)}:${canonical(exchange)}:${canonical(symbol)}:${canonical(quote)}"

    /** Legacy symbol-only premium 집계 ZSet key. cutover 동안 default pair 읽기 전용([AggregationTimeUnit]이 위임). */
    fun premiumLegacyAggregationKey(unit: String, symbol: String): String =
        "premium:${canonical(unit)}:${canonical(symbol)}"

    // 서머리 캐시 키 (Hash)
    fun summaryKey(interval: String, symbol: String): String =
        "summary:${canonical(interval)}:${canonical(symbol)}"

    // Batch job 마지막 실행 기록 키
    fun batchLastRunKey(job: String): String =
        "batch:last_run:$job"
}
