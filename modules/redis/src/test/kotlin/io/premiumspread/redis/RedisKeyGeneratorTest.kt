package io.premiumspread.redis

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class RedisKeyGeneratorTest {

    @Test
    fun `premium v2 key는 거래소 쌍과 symbol을 포함한다`() {
        assertThat(RedisKeyGenerator.premiumV2Key("BITHUMB", "BINANCE", "BTC"))
            .isEqualTo("premium:bithumb:binance:btc")
        assertThat(RedisKeyGenerator.premiumV2SecondsKey("BITHUMB", "BINANCE", "BTC"))
            .isEqualTo("premium:bithumb:binance:btc:seconds")
    }

    @Test
    fun `premium v2 집계 key도 거래소 쌍을 포함한다`() {
        assertThat(RedisKeyGenerator.premiumV2AggregationKey("BITHUMB", "BINANCE", "BTC", "minutes"))
            .isEqualTo("premium:bithumb:binance:btc:minutes")
        assertThat(RedisKeyGenerator.premiumV2SummaryKey("BITHUMB", "BINANCE", "BTC", "1h"))
            .isEqualTo("premium:bithumb:binance:btc:summary:1h")
    }

    @Test
    fun `ticker 시계열 key는 거래소 symbol quote 를 소문자로 담는다`() {
        assertThat(RedisKeyGenerator.tickerTimeSeriesKey("minutes", "BITHUMB", "BTC", "KRW"))
            .isEqualTo("ticker:minutes:bithumb:btc:krw")
        assertThat(TickerAggregationTimeUnit.SECONDS.keyFor("BINANCE", "BTC", "USDT"))
            .isEqualTo("ticker:seconds:binance:btc:usdt")
        assertThat(TickerAggregationTimeUnit.HOURS.keyFor("upbit", "eth", "krw"))
            .isEqualTo("ticker:hours:upbit:eth:krw")
    }

    @Test
    fun `premium legacy 집계 key 형식은 key 생성기 한 곳이 소유한다`() {
        assertThat(RedisKeyGenerator.premiumLegacyAggregationKey("minutes", "BTC"))
            .isEqualTo("premium:minutes:btc")
        assertThat(AggregationTimeUnit.HOURS.keyFor("BTC"))
            .isEqualTo(RedisKeyGenerator.premiumLegacyAggregationKey("hours", "btc"))
    }
}
