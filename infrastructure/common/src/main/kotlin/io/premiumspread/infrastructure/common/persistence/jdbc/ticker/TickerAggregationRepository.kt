package io.premiumspread.infrastructure.common.persistence.jdbc.ticker

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.sql.Timestamp
import java.time.Clock
import java.time.Instant
import java.time.LocalDate

/**
 * Ticker 집계 데이터
 */
data class TickerAggregation(
    val exchange: String,
    val symbol: String,
    val currency: String,
    val high: BigDecimal,
    val low: BigDecimal,
    val open: BigDecimal,
    val close: BigDecimal,
    val avg: BigDecimal,
    val count: Int,
)

@Repository
class TickerAggregationRepository(private val jdbcTemplate: JdbcTemplate, private val clock: Clock) {

    /**
     * 분 집계 저장
     */
    fun saveMinute(exchange: String, symbol: String, minuteAt: Instant, agg: TickerAggregation) {
        jdbcTemplate.update(
            """
            INSERT INTO ticker_minute
            (exchange, symbol, currency, minute_at, high, low, open, close, avg, count, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
            high = VALUES(high), low = VALUES(low), open = VALUES(open),
            close = VALUES(close), avg = VALUES(avg), count = VALUES(count),
            currency = VALUES(currency)
            """.trimIndent(),
            exchange.uppercase(),
            symbol.uppercase(),
            agg.currency,
            Timestamp.from(minuteAt),
            agg.high,
            agg.low,
            agg.open,
            agg.close,
            agg.avg,
            agg.count,
            Timestamp.from(clock.instant()),
        )
    }

    /**
     * 시간 집계 저장
     */
    fun saveHour(exchange: String, symbol: String, hourAt: Instant, agg: TickerAggregation) {
        jdbcTemplate.update(
            """
            INSERT INTO ticker_hour
            (exchange, symbol, currency, hour_at, high, low, open, close, avg, count, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
            high = VALUES(high), low = VALUES(low), open = VALUES(open),
            close = VALUES(close), avg = VALUES(avg), count = VALUES(count),
            currency = VALUES(currency)
            """.trimIndent(),
            exchange.uppercase(),
            symbol.uppercase(),
            agg.currency,
            Timestamp.from(hourAt),
            agg.high,
            agg.low,
            agg.open,
            agg.close,
            agg.avg,
            agg.count,
            Timestamp.from(clock.instant()),
        )
    }

    /**
     * 일 집계 저장
     */
    fun saveDay(exchange: String, symbol: String, dayAt: LocalDate, agg: TickerAggregation) {
        jdbcTemplate.update(
            """
            INSERT INTO ticker_day
            (exchange, symbol, currency, day_at, high, low, open, close, avg, count, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
            high = VALUES(high), low = VALUES(low), open = VALUES(open),
            close = VALUES(close), avg = VALUES(avg), count = VALUES(count),
            currency = VALUES(currency)
            """.trimIndent(),
            exchange.uppercase(),
            symbol.uppercase(),
            agg.currency,
            java.sql.Date.valueOf(dayAt),
            agg.high,
            agg.low,
            agg.open,
            agg.close,
            agg.avg,
            agg.count,
            Timestamp.from(clock.instant()),
        )
    }
}
