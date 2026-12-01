package io.premiumspread.interfaces.api.premium

import io.premiumspread.config.TestConfig
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.ownermarket.BoxLevel
import io.premiumspread.domain.ownermarket.PremiumBox
import io.premiumspread.domain.ownermarket.PremiumBoxStore
import io.premiumspread.domain.ticker.Exchange
import io.premiumspread.domain.ticker.Symbol
import io.premiumspread.testcontainers.MySqlTestContainersConfig
import io.premiumspread.testcontainers.RedisTestContainersConfig
import io.premiumspread.utils.DatabaseCleanUp
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

@Tag("integration")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(MySqlTestContainersConfig::class, RedisTestContainersConfig::class, TestConfig::class)
class PremiumBoxE2ETest @Autowired constructor(
    private val mockMvc: MockMvc,
    private val databaseCleanUp: DatabaseCleanUp,
    private val redisTemplate: StringRedisTemplate,
    private val jdbcTemplate: JdbcTemplate,
    private val boxStore: PremiumBoxStore,
) {
    @BeforeEach
    fun setUp() {
        databaseCleanUp.truncateAllTables()
        // premium_box_baseline 은 JPA entity 가 아니라 DatabaseCleanUp 이 비우지 않는다.
        jdbcTemplate.update("DELETE FROM premium_box_baseline")
        redisTemplate.execute { it.serverCommands().flushAll() }
    }

    @Test
    fun `인증 없이 box 구간을 조회하면 기본 쌍 행만 반환하고 빈 날짜는 missingDates 로 알린다`() {
        boxStore.saveIfAbsent(box(DEFAULT_PAIR, D1))
        boxStore.saveIfAbsent(box(DEFAULT_PAIR, D3))
        boxStore.saveIfAbsent(box(UPBIT_PAIR, D2))

        mockMvc.get("/api/v1/premiums/box/BTC") {
            param("from", "2026-11-01")
            param("to", "2026-11-04")
        }.andExpect {
            status { isOk() }
            jsonPath("$.boxes.length()") { value(2) }
            jsonPath("$.boxes[0].boxDate") { value("2026-11-01") }
            jsonPath("$.boxes[1].boxDate") { value("2026-11-03") }
            jsonPath("$.missingDates.length()") { value(1) }
            jsonPath("$.missingDates[0]") { value("2026-11-02") }
        }
    }

    @Test
    fun `인증 없이 today 를 조회하면 200 과 boxDate 를 반환한다`() {
        mockMvc.get("/api/v1/premiums/box/BTC/today").andExpect {
            status { isOk() }
            jsonPath("$.boxDate") { exists() }
        }
    }

    private fun box(pair: MarketPair, boxDate: LocalDate) = PremiumBox(
        pair = pair,
        boxDate = boxDate,
        windowFrom = Instant.parse("2026-10-01T00:00:00Z"),
        windowTo = Instant.parse("2026-10-31T00:00:00Z"),
        entry = BoxLevel(BigDecimal("0.300"), BigDecimal("1.000000")),
        mid = BoxLevel(BigDecimal("0.500"), BigDecimal("2.000000")),
        exit = BoxLevel(BigDecimal("0.800"), BigDecimal("3.000000")),
        high = BigDecimal("4.0000"),
        low = BigDecimal("0.5000"),
        sampleCount = 40000,
        expectedCount = 43200,
        computedAt = Instant.parse("2026-10-31T00:05:00Z"),
    )

    private companion object {
        val D1: LocalDate = LocalDate.parse("2026-11-01")
        val D2: LocalDate = LocalDate.parse("2026-11-02")
        val D3: LocalDate = LocalDate.parse("2026-11-03")
        val DEFAULT_PAIR = MarketPair.default(Symbol("BTC"))
        val UPBIT_PAIR = MarketPair(Symbol("BTC"), Exchange.UPBIT, Exchange.BINANCE)
    }
}
