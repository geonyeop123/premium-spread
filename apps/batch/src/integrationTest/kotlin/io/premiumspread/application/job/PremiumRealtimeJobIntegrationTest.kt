package io.premiumspread.application.job

import io.premiumspread.application.job.premium.PremiumRealtimeJob
import io.premiumspread.support.BatchIntegrationTestBase
import io.premiumspread.support.FixedClockTestConfig
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Import
import java.math.BigDecimal

@DisplayName("PremiumRealtimeJob 통합")
@Import(FixedClockTestConfig::class)
class PremiumRealtimeJobIntegrationTest : BatchIntegrationTestBase() {

    @Autowired
    lateinit var premiumJob: PremiumRealtimeJob

    private val nowMillis = FixedClockTestConfig.FIXED_INSTANT.toEpochMilli()

    /**
     * 선행 캐시 seed
     * - ticker:bithumb:btc = 129,555,000 KRW
     * - ticker:binance:btc = 89,277.10 USDT
     * - fx:usd:krw = 1,432.60
     */
    @BeforeEach
    fun seedCacheData() {
        // 빗썸 티커
        redisTemplate.opsForHash<String, String>().putAll(
            "ticker:bithumb:btc",
            mapOf(
                "exchange" to "BITHUMB",
                "symbol" to "BTC",
                "currency" to "KRW",
                "price" to "129555000",
                "volume" to "2345.6789",
                "timestamp" to nowMillis.toString(),
            ),
        )

        // 바이낸스 티커
        redisTemplate.opsForHash<String, String>().putAll(
            "ticker:binance:btc",
            mapOf(
                "exchange" to "BINANCE",
                "symbol" to "BTC",
                "currency" to "USDT",
                "price" to "89277.10",
                "volume" to "",
                "timestamp" to nowMillis.toString(),
            ),
        )

        // 환율
        redisTemplate.opsForHash<String, String>().putAll(
            "fx:usd:krw",
            mapOf(
                "base" to "USD",
                "quote" to "KRW",
                "rate" to "1432.60",
                "timestamp" to nowMillis.toString(),
            ),
        )
    }

    @Nested
    @DisplayName("calculatePremium")
    inner class CalculatePremium {

        @Test
        fun `실행 후 프리미엄 캐시가 저장된다`() {
            // when
            premiumJob.run()

            // then
            val hash = redisTemplate.opsForHash<String, String>().entries("premium:bithumb:binance:btc")
            assertThat(hash).isNotEmpty
            assertThat(hash["symbol"]).isEqualTo("BTC")
            assertThat(BigDecimal(hash["korea_price"])).isEqualByComparingTo(BigDecimal("129555000"))
            assertThat(BigDecimal(hash["foreign_price"])).isEqualByComparingTo(BigDecimal("89277.10"))
            assertThat(BigDecimal(hash["fx_rate"])).isEqualByComparingTo(BigDecimal("1432.60"))
            assertThat(BigDecimal(hash["rate"])).isPositive()
            assertThat(hash["observed_at"]).isNotNull()
        }

        @Test
        fun `실행 후 프리미엄 초당 ZSet에 데이터가 저장된다`() {
            // when
            premiumJob.run()

            // then
            val zsetSize = redisTemplate.opsForZSet().size("premium:bithumb:binance:btc:seconds")
            assertThat(zsetSize).isGreaterThanOrEqualTo(1)

            val members = redisTemplate.opsForZSet().rangeWithScores("premium:bithumb:binance:btc:seconds", 0, -1)
            assertThat(members).isNotEmpty
            // value format: "{epochMs}:rate:koreaPrice:foreignPrice:fxRate" — epochMs 는 score 와 같다 (#214)
            val entry = members!!.first()
            val parts = entry.value!!.split(":")
            assertThat(parts).hasSize(5)
            assertThat(parts[0].toLong()).isEqualTo(entry.score!!.toLong())
            assertThat(BigDecimal(parts[1])).isPositive() // premiumRate
        }

        @Test
        fun `실행 후 premium 히스토리 ZSet은 만들어지지 않는다`() {
            // when
            premiumJob.run()

            // then - history ZSet 은 #214 에서 제거됐다. seconds 는 저장돼야 history 부재가 실행 실패 탓이 아니다
            assertThat(redisTemplate.hasKey("premium:bithumb:binance:btc:seconds")).isTrue()
            assertThat(redisTemplate.hasKey("premium:bithumb:binance:btc:history")).isFalse()
        }

        @Test
        fun `ticker 캐시가 없으면 premium 캐시가 저장되지 않는다`() {
            // given - seedCacheData로 세팅된 ticker 캐시 제거
            redisTemplate.delete("ticker:bithumb:btc")
            redisTemplate.delete("ticker:binance:btc")

            // when
            premiumJob.run()

            // then - premium 캐시 없음
            assertThat(redisTemplate.opsForHash<String, String>().entries("premium:bithumb:binance:btc")).isEmpty()
            assertThat(redisTemplate.opsForZSet().size("premium:bithumb:binance:btc:seconds")).isEqualTo(0)
        }
    }
}
