package io.premiumspread.infrastructure.common.migration

import io.premiumspread.infrastructure.common.support.SharedMySqlContainer
import io.premiumspread.infrastructure.common.support.TestDatabase
import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.sql.DriverManager
import java.sql.ResultSet

/** `V31` — account_pnl_latest 현금 열(#160). 기존 행은 그대로이고 새 세 열은 NULL 이다. */
@Tag("integration")
class V31AccountPnlLatestCashMigrationIntegrationTest {

    @Test
    fun `V28 상태의 기존 행에 latest 를 적용하면 기존 값은 그대로이고 현금 세 열은 NULL 이다`() {
        val v28 = flyway(target = MigrationVersion.fromVersion("28"))
        v28.clean()
        v28.migrate()
        assertThat(columns()).doesNotContain(*CASH_COLUMNS)
        exec(
            "INSERT INTO account_pnl_latest (id, has_position, net_percent, net_krw, calculated_at, updated_at) " +
                "VALUES (1, TRUE, 1.96, 12345, '2026-10-23 09:00:00.000000', '2026-10-23 09:00:01.000000')",
        )
        val before = query(LEGACY_ROW) { it.getString(1) }
        assertThat(before).containsExactly("1|1|1.96|12345|2026-10-23 09:00:00.000000|2026-10-23 09:00:01.000000")

        assertThat(flyway().migrate().success).isTrue()

        assertThat(appliedVersions()).contains("31")
        assertThat(columns()).contains(*CASH_COLUMNS)
        assertThat(query(LEGACY_ROW) { it.getString(1) }).isEqualTo(before)
        assertThat(
            query(
                "SELECT bithumb_krw_balance IS NULL AND binance_available_usdt IS NULL " +
                    "AND bithumb_usdt_price_krw IS NULL FROM account_pnl_latest",
            ) { it.getBoolean(1) },
        ).containsExactly(true)
    }

    private fun exec(sql: String) {
        connection().use { c -> c.createStatement().use { it.executeUpdate(sql) } }
    }

    private fun columns(): List<String> =
        query(
            "SELECT COLUMN_NAME FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() " +
                "AND TABLE_NAME = 'account_pnl_latest' ORDER BY ORDINAL_POSITION",
        ) { it.getString(1) }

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
        private val CASH_COLUMNS = arrayOf("bithumb_krw_balance", "binance_available_usdt", "bithumb_usdt_price_krw")
        private const val LEGACY_ROW =
            "SELECT CONCAT_WS('|', id, has_position, net_percent, net_krw, calculated_at, updated_at) FROM account_pnl_latest"

        val mysql: TestDatabase = SharedMySqlContainer.database("premiumspread_account_pnl_latest_cash_migration")
    }
}
