package io.premiumspread.infrastructure.common.persistence.jdbc.premium

import io.premiumspread.domain.market.MarketPair
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.sql.Timestamp
import java.time.Clock
import java.time.Instant
import java.time.LocalDate

/**
 * 프리미엄 집계 데이터
 */
data class PremiumAggregation(
    val symbol: String,
    val high: BigDecimal,
    val low: BigDecimal,
    val open: BigDecimal,
    val close: BigDecimal,
    val avg: BigDecimal,
    val count: Int,
    val fxRate: BigDecimal? = null,
)

@Repository
class PremiumAggregationRepository(private val jdbcTemplate: JdbcTemplate, private val clock: Clock) {

    /**
     * 분 집계 저장
     */
    fun saveMinute(pair: MarketPair, minuteAt: Instant, agg: PremiumAggregation) {
        jdbcTemplate.update(
            """
            INSERT INTO premium_minute
            (korea_exchange, foreign_exchange, symbol, minute_at, high, low, open, close, avg, count, fx_rate, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
            high = VALUES(high), low = VALUES(low), open = VALUES(open),
            close = VALUES(close), avg = VALUES(avg), count = VALUES(count),
            fx_rate = VALUES(fx_rate)
            """.trimIndent(),
            pair.koreaExchange.name,
            pair.foreignExchange.name,
            pair.symbol.code,
            Timestamp.from(minuteAt),
            agg.high,
            agg.low,
            agg.open,
            agg.close,
            agg.avg,
            agg.count,
            agg.fxRate,
            Timestamp.from(clock.instant()),
        )
    }

    /**
     * 없는 분만 넣는다. 이미 있는 분(실시간 집계가 쓴 행 포함)은 건드리지 않는다.
     * 동시에 같은 분을 넣으면 유니크 키 충돌을 "넣지 않음"으로 본다. 새로 넣은 분을 돌려준다.
     */
    fun insertMinutesIfAbsent(pair: MarketPair, minutes: List<Pair<Instant, PremiumAggregation>>): List<Instant> {
        val createdAt = Timestamp.from(clock.instant())
        return minutes.filter { (minuteAt, agg) ->
            try {
                jdbcTemplate.update(
                    """
                    INSERT INTO premium_minute
                    (korea_exchange, foreign_exchange, symbol, minute_at, high, low, open, close, avg, count, fx_rate, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """.trimIndent(),
                    pair.koreaExchange.name,
                    pair.foreignExchange.name,
                    pair.symbol.code,
                    Timestamp.from(minuteAt),
                    agg.high,
                    agg.low,
                    agg.open,
                    agg.close,
                    agg.avg,
                    agg.count,
                    agg.fxRate,
                    createdAt,
                )
                true
            } catch (_: DuplicateKeyException) {
                false
            }
        }.map { it.first }
    }

    /**
     * 시간 집계 저장
     */
    fun saveHour(pair: MarketPair, hourAt: Instant, agg: PremiumAggregation) {
        jdbcTemplate.update(
            """
            INSERT INTO premium_hour
            (korea_exchange, foreign_exchange, symbol, hour_at, high, low, open, close, avg, count, fx_rate, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
            high = VALUES(high), low = VALUES(low), open = VALUES(open),
            close = VALUES(close), avg = VALUES(avg), count = VALUES(count),
            fx_rate = VALUES(fx_rate)
            """.trimIndent(),
            pair.koreaExchange.name,
            pair.foreignExchange.name,
            pair.symbol.code,
            Timestamp.from(hourAt),
            agg.high,
            agg.low,
            agg.open,
            agg.close,
            agg.avg,
            agg.count,
            agg.fxRate,
            Timestamp.from(clock.instant()),
        )
    }

    /**
     * 일 집계 저장
     */
    fun saveDay(pair: MarketPair, dayAt: LocalDate, agg: PremiumAggregation) {
        jdbcTemplate.update(
            """
            INSERT INTO premium_day
            (korea_exchange, foreign_exchange, symbol, day_at, high, low, open, close, avg, count, fx_rate, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
            high = VALUES(high), low = VALUES(low), open = VALUES(open),
            close = VALUES(close), avg = VALUES(avg), count = VALUES(count),
            fx_rate = VALUES(fx_rate)
            """.trimIndent(),
            pair.koreaExchange.name,
            pair.foreignExchange.name,
            pair.symbol.code,
            java.sql.Date.valueOf(dayAt),
            agg.high,
            agg.low,
            agg.open,
            agg.close,
            agg.avg,
            agg.count,
            agg.fxRate,
            Timestamp.from(clock.instant()),
        )
    }
}
