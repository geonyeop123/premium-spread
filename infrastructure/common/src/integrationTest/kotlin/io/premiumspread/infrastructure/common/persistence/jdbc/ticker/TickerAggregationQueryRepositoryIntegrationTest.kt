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
import java.time.Instant

/** 최신 분 집계 조회가 요청 currency 의 row 만 돌려주는지(#239 dod AC3 a). */
@Tag("integration")
class TickerAggregationQueryRepositoryIntegrationTest {

    private lateinit var jdbcTemplate: JdbcTemplate
    private lateinit var repository: TickerAggregationQueryRepository

    @BeforeEach
    fun setUp() {
        latestSchema.reset()
        jdbcTemplate = JdbcTemplate(DriverManagerDataSource(mysql.utcJdbcUrl, mysql.username, mysql.password))
        repository = TickerAggregationQueryRepository(jdbcTemplate)
    }

    @Test
    fun `다른 currency 의 더 최근 row 가 있어도 요청 currency 의 최신 row 를 돌려준다`() {
        insertMinute(currency = "USD", minuteAt = "2026-12-18 03:00:00", close = "99")
        insertMinute(currency = "USD", minuteAt = "2026-12-18 03:01:00", close = "100")
        insertMinute(currency = "USDT", minuteAt = "2026-12-18 03:02:00", close = "200")

        val result = repository.findLatestMinute("binance", "btc", "USD")

        assertThat(result).isNotNull
        assertThat(result!!.currency).isEqualTo("USD")
        assertThat(result.close).isEqualByComparingTo("100")
        assertThat(result.observedAt).isEqualTo(Instant.parse("2026-12-18T03:01:00Z"))
    }

    @Test
    fun `요청 currency 의 row 가 없으면 다른 currency row 로 보정하지 않고 null 이다`() {
        insertMinute(currency = "USDT", minuteAt = "2026-12-18 03:02:00", close = "200")

        assertThat(repository.findLatestMinute("binance", "btc", "USD")).isNull()
    }

    private fun insertMinute(currency: String, minuteAt: String, close: String) {
        jdbcTemplate.update(
            "INSERT INTO ticker_minute (exchange, symbol, currency, minute_at, high, low, open, close, avg, count) " +
                "VALUES ('BINANCE', 'BTC', ?, ?, ?, ?, ?, ?, ?, 60)",
            currency,
            minuteAt,
            close,
            close,
            close,
            close,
            close,
        )
    }

    companion object {
        val mysql: TestDatabase = SharedMySqlContainer.database("premiumspread_ticker_aggregation_reader")
        private val latestSchema = LatestSchemaFixture(mysql)
    }
}
