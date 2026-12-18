package io.premiumspread.infrastructure.common.migration

import io.premiumspread.infrastructure.common.support.SharedMySqlContainer
import io.premiumspread.infrastructure.common.support.TestDatabase
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.sql.DriverManager
import java.sql.ResultSet
import java.sql.SQLIntegrityConstraintViolationException

/** `V35` — ticker 분·시·일 집계 unique key에 currency 포함(#239 dod AC1). 빈 DB·V34→최신 두 경로. */
@Tag("integration")
class V35TickerAggregateCurrencyKeyMigrationIntegrationTest {

    @Test
    fun `빈 DB 에 최신을 적용하면 세 집계 테이블의 unique key 가 exchange symbol currency 시각이다`() {
        val latest = flyway()
        latest.clean()
        assertThat(latest.migrate().success).isTrue()

        TABLES.forEach { (table, timeColumn) ->
            assertThat(uniqueKeys(table)).containsExactly("exchange,symbol,currency,$timeColumn")
            assertThat(indexNames(table)).doesNotContain(LEGACY_KEYS.getValue(table))
        }
        assertThat(appliedVersions()).contains("35")
    }

    @Test
    fun `V34 상태의 집계 row 는 최신 적용 뒤 그대로이고 다른 currency 는 같은 시각에 따로 들어간다`() {
        val v34 = flyway(target = MigrationVersion.fromVersion("34"))
        v34.clean()
        v34.migrate()
        TABLES.forEach { (table, timeColumn) -> exec(insert(table, timeColumn, currency = "USD", high = "100")) }
        val before = TABLES.associate { (table, _) -> table to query(rowsOf(table)) { it.getString(1) } }

        assertThat(flyway().migrate().success).isTrue()

        TABLES.forEach { (table, timeColumn) ->
            assertThat(query(rowsOf(table)) { it.getString(1) }).isEqualTo(before.getValue(table))

            exec(insert(table, timeColumn, currency = "USDT", high = "101"))
            assertThat(query("SELECT COUNT(*) FROM $table") { it.getInt(1) }).containsExactly(2)

            assertThatThrownBy { exec(insert(table, timeColumn, currency = "USD", high = "102")) }
                .isInstanceOf(SQLIntegrityConstraintViolationException::class.java)
        }
        assertThat(appliedVersions()).contains("35")
    }

    private fun insert(table: String, timeColumn: String, currency: String, high: String): String {
        val at = if (timeColumn == "day_at") "'2026-12-18'" else "'2026-12-18 03:00:00'"
        return "INSERT INTO $table (exchange, symbol, currency, $timeColumn, high, low, open, close, avg, count) " +
            "VALUES ('BINANCE', 'BTC', '$currency', $at, $high, 90, 95, 99, 97.5, 60)"
    }

    private fun rowsOf(table: String): String =
        "SELECT CONCAT_WS('|', id, exchange, symbol, currency, high, low, open, close, avg, count) FROM $table ORDER BY id"

    private fun uniqueKeys(table: String): List<String> =
        query(
            "SELECT GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) FROM information_schema.STATISTICS " +
                "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = '$table' AND NON_UNIQUE = 0 " +
                "AND INDEX_NAME <> 'PRIMARY' GROUP BY INDEX_NAME",
        ) { it.getString(1) }

    private fun indexNames(table: String): List<String> =
        query(
            "SELECT DISTINCT INDEX_NAME FROM information_schema.STATISTICS " +
                "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = '$table'",
        ) { it.getString(1) }

    private fun exec(sql: String) {
        connection().use { c -> c.createStatement().use { it.executeUpdate(sql) } }
    }

    private fun <T> query(sql: String, map: (ResultSet) -> T): List<T> =
        connection().use { c ->
            c.createStatement().use { s ->
                s.executeQuery(sql).use { r -> buildList { while (r.next()) add(map(r)) } }
            }
        }

    private fun flyway(target: MigrationVersion? = null): Flyway {
        val configuration = Flyway.configure()
            .dataSource(jdbcUrl, mysql.username, mysql.password)
            .locations("classpath:db/migration")
            .cleanDisabled(false)
        if (target != null) configuration.target(target)
        return configuration.load()
    }

    private fun appliedVersions(): List<String> =
        query("SELECT version FROM flyway_schema_history WHERE success = 1 ORDER BY installed_rank") { it.getString(1) }

    private fun connection() = DriverManager.getConnection(jdbcUrl, mysql.username, mysql.password)

    private val jdbcUrl: String
        get() = mysql.jdbcUrl + if (mysql.jdbcUrl.contains('?')) "&sslMode=DISABLED" else "?sslMode=DISABLED"

    companion object {
        private val TABLES = listOf(
            "ticker_minute" to "minute_at",
            "ticker_hour" to "hour_at",
            "ticker_day" to "day_at",
        )
        private val LEGACY_KEYS = mapOf(
            "ticker_minute" to "uk_exchange_symbol_minute",
            "ticker_hour" to "uk_exchange_symbol_hour",
            "ticker_day" to "uk_exchange_symbol_day",
        )

        val mysql: TestDatabase = SharedMySqlContainer.database("premiumspread_ticker_currency_key_migration")
    }
}
