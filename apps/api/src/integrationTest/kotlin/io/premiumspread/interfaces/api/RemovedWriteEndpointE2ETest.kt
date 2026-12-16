package io.premiumspread.interfaces.api

import com.fasterxml.jackson.databind.ObjectMapper
import io.premiumspread.config.TestConfig
import io.premiumspread.domain.ticker.Currency
import io.premiumspread.domain.ticker.Exchange
import io.premiumspread.domain.ticker.Quote
import io.premiumspread.domain.ticker.Symbol
import io.premiumspread.domain.ticker.Ticker
import io.premiumspread.domain.ticker.TickerRepository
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
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import java.math.BigDecimal
import java.time.Instant

/**
 * 이슈 #212 — 가입만 하면 누구나 부를 수 있던 티커 적재·김프 계산 POST 가 사라졌음을 고정한다.
 *
 * 공격 경로 그대로 재현한다: 공개 가입 → 로그인 → Bearer 로 POST. 응답은 404 또는 405 이고
 * `ticker`·`premium` 행 수가 변하지 않아야 한다.
 */
@Tag("integration")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(MySqlTestContainersConfig::class, RedisTestContainersConfig::class, TestConfig::class)
class RemovedWriteEndpointE2ETest @Autowired constructor(
    private val mockMvc: MockMvc,
    private val objectMapper: ObjectMapper,
    private val databaseCleanUp: DatabaseCleanUp,
    private val redisTemplate: StringRedisTemplate,
    private val tickerRepository: TickerRepository,
    private val jdbcTemplate: JdbcTemplate,
) {

    @BeforeEach
    fun setUp() {
        databaseCleanUp.truncateAllTables()
        redisTemplate.execute { it.serverCommands().flushAll() }
    }

    @Test
    fun `인증 회원의 티커 적재 POST는 404 또는 405이고 ticker 행이 생기지 않는다`() {
        val token = registerAndLogin()
        val request = mapOf(
            "exchange" to "BITHUMB",
            "baseCode" to "BTC",
            "quoteCurrency" to "KRW",
            "price" to BigDecimal("129555000"),
            "observedAt" to "2099-01-01T00:00:00Z",
        )

        val status = mockMvc.post("/api/v1/tickers") {
            header("Authorization", "Bearer $token")
            contentType = MediaType.APPLICATION_JSON
            content = objectMapper.writeValueAsString(request)
        }.andReturn().response.status

        assertThat(status).isIn(404, 405)
        assertThat(count("ticker")).isZero()
    }

    @Test
    fun `인증 회원의 김프 계산 POST는 404 또는 405이고 premium 행이 생기지 않는다`() {
        // 계산에 필요한 세 티커를 모두 준비해 둔다 — endpoint 가 살아 있으면 premium 행이 생긴다.
        saveTicker(Exchange.BITHUMB, Quote.coin(Symbol("BTC"), Currency.KRW), "129555000")
        saveTicker(Exchange.BINANCE, Quote.coin(Symbol("BTC"), Currency.USD), "89277")
        saveTicker(Exchange.FX_PROVIDER, Quote.fx(Currency.USD, Currency.KRW), "1432.6")
        val token = registerAndLogin()

        val status = mockMvc.post("/api/v1/premiums/calculate/BTC") {
            header("Authorization", "Bearer $token")
        }.andReturn().response.status

        assertThat(status).isIn(404, 405)
        assertThat(count("premium")).isZero()
    }

    @Test
    fun `OpenAPI 문서에 삭제된 두 경로가 없다`() {
        val body = mockMvc.get("/v3/api-docs").andExpect { status { isOk() } }.andReturn().response.contentAsString
        val paths = objectMapper.readTree(body).get("paths").fieldNames().asSequence().toList()

        assertThat(paths).contains("/api/v1/premiums/current/{symbol}")
        assertThat(paths).doesNotContain("/api/v1/tickers", "/api/v1/premiums/calculate/{symbol}")
    }

    private fun registerAndLogin(): String {
        val credentials = mapOf("email" to "anyone@example.com", "password" to "password123")
        mockMvc.post("/api/v1/members/register") {
            contentType = MediaType.APPLICATION_JSON
            content = objectMapper.writeValueAsString(credentials)
        }.andExpect { status { isCreated() } }
        val body = mockMvc.post("/api/v1/members/login") {
            contentType = MediaType.APPLICATION_JSON
            content = objectMapper.writeValueAsString(credentials)
        }.andExpect { status { isOk() } }.andReturn().response.contentAsString
        return objectMapper.readTree(body).get("accessToken").asText()
    }

    private fun saveTicker(exchange: Exchange, quote: Quote, price: String) {
        tickerRepository.save(
            Ticker.create(
                exchange = exchange,
                quote = quote,
                price = BigDecimal(price),
                observedAt = Instant.parse("2024-01-01T00:00:00Z"),
            ),
        )
    }

    private fun count(table: String): Int =
        requireNotNull(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM $table", Int::class.java))
}
