package io.premiumspread.interfaces.api.premium

import com.fasterxml.jackson.databind.ObjectMapper
import io.premiumspread.config.TestConfig
import io.premiumspread.domain.premium.Premium
import io.premiumspread.domain.premium.PremiumRepository
import io.premiumspread.domain.ticker.Currency
import io.premiumspread.domain.ticker.Exchange
import io.premiumspread.domain.ticker.Quote
import io.premiumspread.domain.ticker.Symbol
import io.premiumspread.domain.ticker.Ticker
import io.premiumspread.domain.ticker.TickerRepository
import io.premiumspread.redis.RedisKeyGenerator
import io.premiumspread.testcontainers.MySqlTestContainersConfig
import io.premiumspread.testcontainers.RedisTestContainersConfig
import io.premiumspread.utils.DatabaseCleanUp
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import java.math.BigDecimal
import java.time.Instant

@Tag("integration")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(MySqlTestContainersConfig::class, RedisTestContainersConfig::class, TestConfig::class)
class PremiumControllerE2ETest @Autowired constructor(
    private val mockMvc: MockMvc,
    private val objectMapper: ObjectMapper,
    private val databaseCleanUp: DatabaseCleanUp,
    private val redisTemplate: StringRedisTemplate,
    private val tickerRepository: TickerRepository,
    private val premiumRepository: PremiumRepository,
) {

    @BeforeEach
    fun setUp() {
        databaseCleanUp.truncateAllTables()
        redisTemplate.execute { it.serverCommands().flushAll() }
    }

    // -- 데이터 준비 헬퍼 --

    private fun saveKoreaTicker(
        symbol: String = "BTC",
        price: BigDecimal = BigDecimal("129555000"),
        observedAt: Instant = Instant.parse("2024-01-01T00:00:00Z"),
    ): Ticker = tickerRepository.save(
        Ticker.create(
            exchange = Exchange.BITHUMB,
            quote = Quote.coin(Symbol(symbol), Currency.KRW),
            price = price,
            observedAt = observedAt,
        ),
    )

    private fun saveForeignTicker(
        symbol: String = "BTC",
        price: BigDecimal = BigDecimal("89277"),
        observedAt: Instant = Instant.parse("2024-01-01T00:00:00Z"),
    ): Ticker = tickerRepository.save(
        Ticker.create(
            exchange = Exchange.BINANCE,
            quote = Quote.coin(Symbol(symbol), Currency.USD),
            price = price,
            observedAt = observedAt,
        ),
    )

    private fun saveFxTicker(
        price: BigDecimal = BigDecimal("1432.6"),
        observedAt: Instant = Instant.parse("2024-01-01T00:00:00Z"),
    ): Ticker = tickerRepository.save(
        Ticker.create(
            exchange = Exchange.FX_PROVIDER,
            quote = Quote.fx(Currency.USD, Currency.KRW),
            price = price,
            observedAt = observedAt,
        ),
    )

    private fun saveAllTickersAndPremium(
        symbol: String = "BTC",
        koreaPrice: BigDecimal = BigDecimal("129555000"),
        foreignPrice: BigDecimal = BigDecimal("89277"),
        fxRate: BigDecimal = BigDecimal("1432.6"),
        observedAt: Instant = Instant.parse("2024-01-01T00:00:00Z"),
    ): Premium {
        val koreaTicker = saveKoreaTicker(symbol, koreaPrice, observedAt)
        val foreignTicker = saveForeignTicker(symbol, foreignPrice, observedAt)
        val fxTicker = saveFxTicker(fxRate, observedAt)
        return premiumRepository.save(Premium.create(koreaTicker, foreignTicker, fxTicker))
    }

    // -- findLatestSnapshot (캐시 우선 → DB fallback) --

    @Test
    fun `캐시 hit - 4자리 Redis rate를 API 표시 2자리로 정규화한다`() {
        // given: Redis에 premium:btc 해시 저장 (DB에는 데이터 없음)
        val key = RedisKeyGenerator.premiumKey("btc")
        val cacheData = mapOf(
            "symbol" to "BTC",
            "rate" to "1.2350",
            "korea_price" to "129555000",
            "foreign_price" to "89277",
            "foreign_price_krw" to "127884000.2",
            "fx_rate" to "1432.6",
            "observed_at" to Instant.parse("2024-01-01T00:00:00Z").toEpochMilli().toString(),
        )
        redisTemplate.opsForHash<String, String>().putAll(key, cacheData)

        // when & then
        mockMvc.get("/api/v1/premiums/current/BTC").andExpect {
            status { isOk() }
            jsonPath("$.symbol") { value("BTC") }
            jsonPath("$.premiumRate") { value(1.24) }
            jsonPath("$.koreaPrice") { value(129555000) }
        }
    }

    @Test
    fun `캐시 miss + DB hit - DB fallback 반환`() {
        // given: Redis 비어 있음, DB에 premium 1건 준비
        val savedPremium = saveAllTickersAndPremium()

        // when & then
        mockMvc.get("/api/v1/premiums/current/BTC").andExpect {
            status { isOk() }
            jsonPath("$.symbol") { value("BTC") }
            jsonPath("$.premiumRate") { value(savedPremium.premiumRate.toDouble()) }
        }.also {
            // DB premium rate와 동일한지 추가 검증
            assertThat(savedPremium.premiumRate).isNotNull()
        }
    }

    @Test
    fun `캐시 miss + DB miss - 404 반환`() {
        // given: Redis, DB 모두 비어 있음

        // when & then
        mockMvc.get("/api/v1/premiums/current/BTC").andExpect {
            status { isNotFound() }
        }
    }

    // -- history: 24시간 상한, [from,to) --

    @Test
    fun `history 는 요청 범위가 24시간을 넘으면 to 기준 최근 24시간만 오름차순으로 준다`() {
        // given: to 기준 25시간 전(상한 밖), 23시간 전, 1초 전
        listOf(HISTORY_TO.minusSeconds(25 * 3600), HISTORY_TO.minusSeconds(23 * 3600), HISTORY_TO.minusSeconds(1))
            .forEach { saveAllTickersAndPremium(observedAt = it) }

        // when & then: 48시간을 요청해도 상한 밖 1건은 빠진다
        mockMvc.get("/api/v1/premiums/history/BTC") {
            param("from", HISTORY_TO.minusSeconds(48 * 3600).toString())
            param("to", HISTORY_TO.toString())
        }.andExpect {
            status { isOk() }
            jsonPath("$.length()") { value(2) }
            jsonPath("$[0].observedAt") { value(HISTORY_TO.minusSeconds(23 * 3600).toString()) }
            jsonPath("$[1].observedAt") { value(HISTORY_TO.minusSeconds(1).toString()) }
        }
    }

    @Test
    fun `history 의 from 과 to 가 같으면 400 INVALID_ARGUMENT 다`() {
        mockMvc.get("/api/v1/premiums/history/BTC") {
            param("from", HISTORY_TO.toString())
            param("to", HISTORY_TO.toString())
        }.andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("INVALID_ARGUMENT") }
        }
    }

    @Test
    fun `기간 내 데이터 없으면 빈 배열 반환`() {
        // given: 조회 범위보다 이른 데이터만 존재
        saveAllTickersAndPremium(observedAt = HISTORY_TO.minusSeconds(30 * 3600))

        // when & then
        mockMvc.get("/api/v1/premiums/history/BTC") {
            param("from", HISTORY_TO.minusSeconds(3600).toString())
            param("to", HISTORY_TO.toString())
        }.andExpect {
            status { isOk() }
            jsonPath("$.length()") { value(0) }
        }
    }

    private companion object {
        val HISTORY_TO: Instant = Instant.parse("2024-01-02T00:00:00Z")
    }
}
