package io.premiumspread.infrastructure.common.persistence.jdbc.ownermarket

import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.ownermarket.BoxLevel
import io.premiumspread.domain.ownermarket.PremiumBox
import io.premiumspread.domain.ownermarket.PremiumBoxStore
import io.premiumspread.domain.ticker.Exchange
import io.premiumspread.domain.ticker.Symbol
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.Date
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.LocalDate

/**
 * PremiumBoxStore 구현 — 30일 김프 박스 기준선(premium_box_baseline, #159).
 *
 * [saveIfAbsent] 는 평범한 INSERT 후 유일키(pair + box_date) 중복만 false 로 바꾼다. `INSERT IGNORE` 는 CHECK 위반까지
 * 경고로 삼키므로 쓰지 않는다. CHECK 위반 등 그 밖의 오류는 그대로 던진다.
 * 시각은 `Timestamp.from(instant)` 로 쓰고 읽는다(JDBC 세션 시간대 UTC 규약).
 */
@Repository
class JdbcPremiumBoxStore(
    private val jdbcTemplate: JdbcTemplate,
) : PremiumBoxStore {

    override fun find(pair: MarketPair, boxDate: LocalDate): PremiumBox? =
        jdbcTemplate.query(
            "SELECT korea_exchange, foreign_exchange, symbol, box_date, window_from, window_to, " +
                "entry_percentile, entry_value, mid_percentile, mid_value, exit_percentile, exit_value, " +
                "high, low, sample_count, expected_count, computed_at " +
                "FROM premium_box_baseline " +
                "WHERE korea_exchange = ? AND foreign_exchange = ? AND symbol = ? AND box_date = ?",
            { rs, _ -> rs.toBox().also { check(it.pair == pair) { "premium box row pair does not match the requested pair." } } },
            pair.koreaExchange.name,
            pair.foreignExchange.name,
            pair.symbol.code,
            Date.valueOf(boxDate),
        ).singleOrNull()

    override fun saveIfAbsent(box: PremiumBox): Boolean = try {
        jdbcTemplate.update(
            "INSERT INTO premium_box_baseline " +
                "(korea_exchange, foreign_exchange, symbol, box_date, window_from, window_to, " +
                "entry_percentile, entry_value, mid_percentile, mid_value, exit_percentile, exit_value, " +
                "high, low, sample_count, expected_count, computed_at) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            box.pair.koreaExchange.name,
            box.pair.foreignExchange.name,
            box.pair.symbol.code,
            Date.valueOf(box.boxDate),
            Timestamp.from(box.windowFrom),
            Timestamp.from(box.windowTo),
            box.entry.percentile,
            box.entry.value,
            box.mid.percentile,
            box.mid.value,
            box.exit.percentile,
            box.exit.value,
            box.high,
            box.low,
            box.sampleCount,
            box.expectedCount,
            Timestamp.from(box.computedAt),
        )
        true
    } catch (_: DuplicateKeyException) {
        false
    }

    private fun ResultSet.toBox(): PremiumBox = PremiumBox(
        pair = MarketPair(
            symbol = Symbol(getString("symbol")),
            koreaExchange = Exchange.valueOf(getString("korea_exchange")),
            foreignExchange = Exchange.valueOf(getString("foreign_exchange")),
        ),
        boxDate = getDate("box_date").toLocalDate(),
        windowFrom = getTimestamp("window_from").toInstant(),
        windowTo = getTimestamp("window_to").toInstant(),
        entry = BoxLevel(getBigDecimal("entry_percentile"), getBigDecimal("entry_value")),
        mid = BoxLevel(getBigDecimal("mid_percentile"), getBigDecimal("mid_value")),
        exit = BoxLevel(getBigDecimal("exit_percentile"), getBigDecimal("exit_value")),
        high = getBigDecimal("high"),
        low = getBigDecimal("low"),
        sampleCount = getInt("sample_count"),
        expectedCount = getInt("expected_count"),
        computedAt = getTimestamp("computed_at").toInstant(),
    )
}
