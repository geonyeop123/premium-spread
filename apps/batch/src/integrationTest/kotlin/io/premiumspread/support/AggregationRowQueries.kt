package io.premiumspread.support

import io.premiumspread.domain.market.MarketPair
import io.premiumspread.infrastructure.common.persistence.jdbc.premium.PremiumAggregation
import io.premiumspread.infrastructure.common.persistence.jdbc.ticker.TickerAggregation
import org.springframework.jdbc.core.JdbcTemplate
import java.sql.ResultSet

/**
 * 집계 테이블의 가장 최근 row 를 읽는 테스트 전용 조회.
 *
 * 운영 코드에는 이 조회를 쓰는 곳이 없어 repository 에서 지웠다(#221). 저장 결과 확인은 테스트만 필요하다.
 */
class AggregationRowQueries(private val jdbcTemplate: JdbcTemplate) {

    fun findLatestMinute(pair: MarketPair): PremiumAggregation? = latestPremium("premium_minute", "minute_at", pair)

    fun findLatestHour(pair: MarketPair): PremiumAggregation? = latestPremium("premium_hour", "hour_at", pair)

    fun findLatestDay(pair: MarketPair): PremiumAggregation? = latestPremium("premium_day", "day_at", pair)

    fun findLatestMinute(exchange: String, symbol: String): TickerAggregation? =
        latestTicker("ticker_minute", "minute_at", exchange, symbol)

    fun findLatestHour(exchange: String, symbol: String): TickerAggregation? =
        latestTicker("ticker_hour", "hour_at", exchange, symbol)

    fun findLatestDay(exchange: String, symbol: String): TickerAggregation? =
        latestTicker("ticker_day", "day_at", exchange, symbol)

    private fun latestPremium(table: String, timeColumn: String, pair: MarketPair): PremiumAggregation? =
        jdbcTemplate.query(
            "SELECT * FROM $table WHERE korea_exchange = ? AND foreign_exchange = ? AND symbol = ? " +
                "ORDER BY $timeColumn DESC LIMIT 1",
            { rs, _ -> premium(rs) },
            pair.koreaExchange.name,
            pair.foreignExchange.name,
            pair.symbol.code,
        ).firstOrNull()

    private fun latestTicker(table: String, timeColumn: String, exchange: String, symbol: String): TickerAggregation? =
        jdbcTemplate.query(
            "SELECT * FROM $table WHERE exchange = ? AND symbol = ? ORDER BY $timeColumn DESC LIMIT 1",
            { rs, _ -> ticker(rs) },
            exchange.uppercase(),
            symbol.uppercase(),
        ).firstOrNull()

    private fun premium(rs: ResultSet) = PremiumAggregation(
        symbol = rs.getString("symbol"),
        high = rs.getBigDecimal("high"),
        low = rs.getBigDecimal("low"),
        open = rs.getBigDecimal("open"),
        close = rs.getBigDecimal("close"),
        avg = rs.getBigDecimal("avg"),
        count = rs.getInt("count"),
        fxRate = rs.getBigDecimal("fx_rate"),
    )

    private fun ticker(rs: ResultSet) = TickerAggregation(
        exchange = rs.getString("exchange"),
        symbol = rs.getString("symbol"),
        currency = rs.getString("currency"),
        high = rs.getBigDecimal("high"),
        low = rs.getBigDecimal("low"),
        open = rs.getBigDecimal("open"),
        close = rs.getBigDecimal("close"),
        avg = rs.getBigDecimal("avg"),
        count = rs.getInt("count"),
    )
}
