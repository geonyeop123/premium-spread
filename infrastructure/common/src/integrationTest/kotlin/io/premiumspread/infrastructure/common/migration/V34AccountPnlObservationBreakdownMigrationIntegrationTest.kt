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

/** `V34` — HOLDING 관측 손익 분해 테이블(#198 dod AC3). 빈 DB·V33→최신 두 경로. */
@Tag("integration")
class V34AccountPnlObservationBreakdownMigrationIntegrationTest {

    @Test
    fun `빈 DB 에 최신을 적용하면 breakdown 테이블이 design D3 의 열과 PK FK 로 생긴다`() {
        val latest = flyway()
        latest.clean()
        assertThat(latest.migrate().success).isTrue()

        assertThat(appliedVersions()).contains("34")
        assertThat(columns()).containsExactly(*EXPECTED_COLUMNS)
        assertThat(constraints()).containsExactlyInAnyOrder(
            "pk:PRIMARY KEY",
            "fk_account_pnl_observation_breakdown_round:FOREIGN KEY",
            "ck_account_pnl_observation_breakdown_quantity:CHECK",
        )
        assertThat(
            query(
                "SELECT CONCAT(COLUMN_NAME, '>', REFERENCED_COLUMN_NAME) FROM information_schema.KEY_COLUMN_USAGE " +
                    "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'account_pnl_observation_breakdown' " +
                    "AND REFERENCED_TABLE_NAME = 'account_pnl_observation' ORDER BY ORDINAL_POSITION",
            ) { it.getString(1) },
        ).containsExactly("episode_id>episode_id", "observed_at>observed_at")
    }

    @Test
    fun `V33 상태의 HOLDING 관측 행에 최신을 적용하면 그 행은 그대로이고 breakdown 은 0행이다`() {
        val v33 = flyway(target = MigrationVersion.fromVersion("33"))
        v33.clean()
        v33.migrate()
        assertThat(tables()).doesNotContain(TABLE)
        exec(
            "INSERT INTO account_position_episode (id, status, opened_at, korea_quantity, korea_average_price, " +
                "foreign_signed_quantity, foreign_entry_price, position_source, event_count, created_at, updated_at) " +
                "VALUES (7, 'OPEN', '2026-12-01 00:00:00.000000', '0.2', '100', '-0.2', '70', 'EXCHANGE_API', 1, " +
                "'2026-12-01 00:00:00.000000', '2026-12-01 00:00:00.000000')",
        )
        exec(
            "INSERT INTO account_pnl_observation (episode_id, kind, observed_at, net_percent, net_krw, " +
                "current_premium_percent, entry_premium_percent, premium_gap_percent_point, fx_rate, " +
                "korea_exit_price, foreign_exit_price, created_at) VALUES (7, 'HOLDING', '2026-12-01 00:01:00.000000', " +
                "0.14, 37722, 1.62, 1.30, 0.32, 1328.4, 61533641, 45485.56, '2026-12-01 00:01:01.000000')",
        )
        val before = query(LEGACY_ROW) { it.getString(1) }

        assertThat(flyway().migrate().success).isTrue()

        assertThat(appliedVersions()).contains("34")
        assertThat(tables()).contains(TABLE)
        assertThat(query(LEGACY_ROW) { it.getString(1) }).isEqualTo(before)
        assertThat(query("SELECT COUNT(*) FROM $TABLE") { it.getInt(1) }).containsExactly(0)
    }

    private fun exec(sql: String) {
        connection().use { c -> c.createStatement().use { it.executeUpdate(sql) } }
    }

    private fun tables(): List<String> =
        query("SELECT TABLE_NAME FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE()") { it.getString(1) }

    private fun columns(): List<String> =
        query(
            "SELECT CONCAT(COLUMN_NAME, ':', COLUMN_TYPE, ':', IS_NULLABLE) FROM information_schema.COLUMNS " +
                "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = '$TABLE' ORDER BY ORDINAL_POSITION",
        ) { it.getString(1) }

    private fun constraints(): List<String> =
        query(
            "SELECT CONCAT(IF(CONSTRAINT_TYPE = 'PRIMARY KEY', 'pk', CONSTRAINT_NAME), ':', CONSTRAINT_TYPE) " +
                "FROM information_schema.TABLE_CONSTRAINTS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = '$TABLE'",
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
        private const val TABLE = "account_pnl_observation_breakdown"
        private val EXPECTED_COLUMNS = arrayOf(
            "episode_id:bigint:NO",
            "observed_at:datetime(6):NO",
            "korea_quantity:decimal(30,8):NO",
            "korea_average_price:decimal(30,8):NO",
            "foreign_quantity:decimal(30,8):NO",
            "foreign_entry_price:decimal(30,8):NO",
            "korea_pnl_krw:decimal(24,4):NO",
            "foreign_pnl_usdt:decimal(30,8):NO",
            "korea_entry_fee_krw:decimal(24,4):YES",
            "foreign_entry_fee_usdt:decimal(30,8):YES",
            "korea_exit_fee_krw:decimal(24,4):NO",
            "foreign_exit_fee_usdt:decimal(30,8):NO",
            "funding_usdt:decimal(30,8):YES",
            "created_at:datetime(6):NO",
        )
        private const val LEGACY_ROW =
            "SELECT CONCAT_WS('|', episode_id, kind, observed_at, net_percent, net_krw, current_premium_percent, " +
                "entry_premium_percent, premium_gap_percent_point, fx_rate, korea_exit_price, foreign_exit_price) " +
                "FROM account_pnl_observation"

        val mysql: TestDatabase = SharedMySqlContainer.database("premiumspread_account_pnl_breakdown_migration")
    }
}
