package io.premiumspread.infrastructure.common.persistence.jdbc.premium

import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.ticker.Exchange
import io.premiumspread.domain.ticker.Symbol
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
import java.sql.Timestamp
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@Tag("integration")
class PremiumMinuteInsertIfAbsentIntegrationTest {

    private lateinit var jdbcTemplate: JdbcTemplate
    private lateinit var repository: PremiumAggregationRepository

    @BeforeEach
    fun setUp() {
        latestSchema.reset()
        jdbcTemplate = JdbcTemplate(DriverManagerDataSource(jdbcUrl, mysql.username, mysql.password))
        repository = PremiumAggregationRepository(jdbcTemplate, Clock.fixed(NOW, ZoneOffset.UTC))
    }

    @Test
    fun `없는 분만 넣고 이미 있는 분은 값과 count를 그대로 둔다`() {
        repository.saveMinute(PAIR, M1, aggregation("0.5000", count = 57))

        val inserted = repository.insertMinutesIfAbsent(
            PAIR,
            listOf(M0 to aggregation("1.0000"), M1 to aggregation("2.0000"), M2 to aggregation("3.0000")),
        )

        assertThat(inserted).containsExactly(M0, M2)
        assertThat(rows(PAIR)).containsExactly(
            Row(M0, "1.0000", 4),
            Row(M1, "0.5000", 57),
            Row(M2, "3.0000", 4),
        )
    }

    @Test
    fun `다시 넣으면 아무것도 넣지 않는다`() {
        val minutes = listOf(M0 to aggregation("1.0000"), M1 to aggregation("2.0000"))
        assertThat(repository.insertMinutesIfAbsent(PAIR, minutes)).containsExactly(M0, M1)

        val again = repository.insertMinutesIfAbsent(PAIR, listOf(M0 to aggregation("9.0000")))

        assertThat(again).isEmpty()
        assertThat(rows(PAIR).map { it.close }).containsExactly("1.0000", "2.0000")
    }

    @Test
    fun `다른 pair의 같은 분은 별개 행이다`() {
        repository.saveMinute(OTHER_PAIR, M0, aggregation("7.0000", count = 60))

        val inserted = repository.insertMinutesIfAbsent(PAIR, listOf(M0 to aggregation("1.0000")))

        assertThat(inserted).containsExactly(M0)
        assertThat(rows(PAIR)).containsExactly(Row(M0, "1.0000", 4))
        assertThat(rows(OTHER_PAIR)).containsExactly(Row(M0, "7.0000", 60))
    }

    @Test
    fun `fx_rate와 네 값이 그대로 저장된다`() {
        assertThat(repository.insertMinutesIfAbsent(PAIR, listOf(M0 to aggregation("1.2345", fx = "1449.8766"))))
            .containsExactly(M0)

        val stored = jdbcTemplate.queryForMap(
            "SELECT high, low, open, close, avg, count, fx_rate FROM premium_minute WHERE minute_at = ?",
            Timestamp.from(M0),
        )
        assertThat(stored["high"] as BigDecimal).isEqualByComparingTo("1.3345")
        assertThat(stored["low"] as BigDecimal).isEqualByComparingTo("1.1345")
        assertThat(stored["open"] as BigDecimal).isEqualByComparingTo("1.2000")
        assertThat(stored["avg"] as BigDecimal).isEqualByComparingTo("1.2245")
        assertThat(stored["fx_rate"] as BigDecimal).isEqualByComparingTo("1449.8766")
    }

    private data class Row(val minuteAt: Instant, val close: String, val count: Int)

    private fun rows(pair: MarketPair): List<Row> = jdbcTemplate.query(
        "SELECT minute_at, close, count FROM premium_minute " +
            "WHERE korea_exchange = ? AND foreign_exchange = ? AND symbol = ? ORDER BY minute_at",
        { rs, _ -> Row(rs.getTimestamp("minute_at").toInstant(), rs.getBigDecimal("close").toPlainString(), rs.getInt("count")) },
        pair.koreaExchange.name,
        pair.foreignExchange.name,
        pair.symbol.code,
    )

    private fun aggregation(close: String, count: Int = 4, fx: String? = "1450.0000"): PremiumAggregation {
        val c = BigDecimal(close)
        return PremiumAggregation(
            symbol = "BTC",
            high = c + BigDecimal("0.1"),
            low = c - BigDecimal("0.1"),
            open = BigDecimal("1.2000"),
            close = c,
            avg = c - BigDecimal("0.01"),
            count = count,
            fxRate = fx?.let(::BigDecimal),
        )
    }

    private val jdbcUrl: String
        get() = mysql.jdbcUrl + "?sslMode=DISABLED&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true"

    companion object {
        private val PAIR = MarketPair(Symbol("BTC"), Exchange.BITHUMB, Exchange.BINANCE)
        private val OTHER_PAIR = MarketPair(Symbol("BTC"), Exchange.UPBIT, Exchange.BINANCE)
        private val M0 = Instant.parse("2026-12-10T00:00:00Z")
        private val M1 = Instant.parse("2026-12-10T00:01:00Z")
        private val M2 = Instant.parse("2026-12-10T00:02:00Z")
        private val NOW = Instant.parse("2026-12-18T00:00:00Z")

        val mysql: TestDatabase = SharedMySqlContainer.database("premiumspread_premium_minute_insert")
        private val latestSchema = LatestSchemaFixture(mysql)
    }
}
