package io.premiumspread.infrastructure.common.persistence.jdbc.ticker

import io.premiumspread.infrastructure.common.support.LatestSchemaFixture
import io.premiumspread.infrastructure.common.support.SharedMySqlContainer
import io.premiumspread.infrastructure.common.support.TestDatabase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Flyway 최신 스키마에서 ticker 집계 upsert 가 currency 를 identity 로 쓰는지(#239 dod AC2). */
@Tag("integration")
class TickerAggregationRepositoryIntegrationTest {

    private lateinit var jdbcTemplate: JdbcTemplate
    private lateinit var repository: TickerAggregationRepository

    @BeforeEach
    fun setUp() {
        latestSchema.reset()
        jdbcTemplate = JdbcTemplate(DriverManagerDataSource(mysql.utcJdbcUrl, mysql.username, mysql.password))
        repository = TickerAggregationRepository(jdbcTemplate, Clock.fixed(NOW, ZoneOffset.UTC))
    }

    @Test
    fun `분 집계는 같은 거래소 심볼 시각이라도 currency 별 row 로 남고 재저장은 그 currency 만 갱신한다`() {
        assertSeparatedByCurrency("ticker_minute") { currency, high ->
            repository.saveMinute("binance", "btc", AT, agg(currency, high))
        }
    }

    @Test
    fun `시간 집계는 같은 거래소 심볼 시각이라도 currency 별 row 로 남고 재저장은 그 currency 만 갱신한다`() {
        assertSeparatedByCurrency("ticker_hour") { currency, high ->
            repository.saveHour("binance", "btc", AT, agg(currency, high))
        }
    }

    @Test
    fun `일 집계는 같은 거래소 심볼 날짜라도 currency 별 row 로 남고 재저장은 그 currency 만 갱신한다`() {
        assertSeparatedByCurrency("ticker_day") { currency, high ->
            repository.saveDay("binance", "btc", DAY, agg(currency, high))
        }
    }

    private fun assertSeparatedByCurrency(table: String, save: (currency: String, high: String) -> Unit) {
        save("USD", "100")
        save("USDT", "200")

        assertThat(highByCurrency(table)).containsExactly("USD:100.00", "USDT:200.00")

        save("USD", "150")

        assertThat(highByCurrency(table)).containsExactly("USD:150.00", "USDT:200.00")
    }

    private fun highByCurrency(table: String): List<String> =
        jdbcTemplate.queryForList(
            "SELECT CONCAT(currency, ':', high) FROM $table WHERE exchange = 'BINANCE' AND symbol = 'BTC' " +
                "ORDER BY currency",
            String::class.java,
        )

    private fun agg(currency: String, high: String) = TickerAggregation(
        exchange = "BINANCE",
        symbol = "BTC",
        currency = currency,
        high = BigDecimal(high),
        low = BigDecimal("90"),
        open = BigDecimal("95"),
        close = BigDecimal("99"),
        avg = BigDecimal("97.5"),
        count = 60,
    )

    companion object {
        private val NOW = Instant.parse("2026-12-18T03:05:00Z")
        private val AT = Instant.parse("2026-12-18T03:00:00Z")
        private val DAY = LocalDate.of(2026, 12, 18)

        val mysql: TestDatabase = SharedMySqlContainer.database("premiumspread_ticker_aggregation_writer")
        private val latestSchema = LatestSchemaFixture(mysql)
    }
}
