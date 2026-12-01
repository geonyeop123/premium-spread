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

/** `V33` — 헤지 풀림·보유 기한 상태 5열(#163). 기존 상태 행은 기본값으로 채워지고 회차 수는 음수가 될 수 없다. */
@Tag("integration")
class V33PositionGuardStateMigrationIntegrationTest {

    @Test
    fun `V32 상태의 기존 행에 latest 를 적용하면 guard 열은 기본값이고 기존 값은 그대로다`() {
        val v32 = flyway(target = MigrationVersion.fromVersion("32"))
        v32.clean()
        v32.migrate()
        assertThat(columns()).doesNotContain(*GUARD_COLUMNS)
        exec(
            "INSERT INTO account_pnl_monitor_state (id, in_episode, outage_notified, version, updated_at) " +
                "VALUES (1, TRUE, FALSE, 7, '2026-10-23 09:00:01.000000')",
        )
        val before = query(LEGACY_ROW) { it.getString(1) }
        assertThat(before).containsExactly("1|1|0|7")

        assertThat(flyway().migrate().success).isTrue()

        assertThat(appliedVersions()).contains("33")
        assertThat(columns()).contains(*GUARD_COLUMNS)
        assertThat(query(LEGACY_ROW) { it.getString(1) }).isEqualTo(before)
        assertThat(
            query(
                "SELECT CONCAT_WS('|', guard_episode_id IS NULL, guard_closed_observed_at IS NULL, " +
                    "unhedged_rounds, hedge_broken_sent, box_timeout_sent) FROM account_pnl_monitor_state",
            ) { it.getString(1) },
        ).containsExactly("1|1|0|0|0")
    }

    @Test
    fun `unhedged_rounds 에 음수를 넣으면 CHECK 위반으로 거부된다`() {
        val latest = flyway()
        latest.clean()
        latest.migrate()
        exec(
            "INSERT INTO account_pnl_monitor_state (id, in_episode, outage_notified, version, updated_at) " +
                "VALUES (1, FALSE, FALSE, 1, '2026-10-23 09:00:01.000000')",
        )

        assertThatThrownBy { exec("UPDATE account_pnl_monitor_state SET unhedged_rounds = -1") }
            .hasMessageContaining("ck_account_pnl_monitor_state_guard")
        assertThat(query("SELECT unhedged_rounds FROM account_pnl_monitor_state") { it.getInt(1) }).containsExactly(0)
    }

    private fun exec(sql: String) {
        connection().use { c -> c.createStatement().use { it.executeUpdate(sql) } }
    }

    private fun columns(): List<String> =
        query(
            "SELECT COLUMN_NAME FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() " +
                "AND TABLE_NAME = 'account_pnl_monitor_state' ORDER BY ORDINAL_POSITION",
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
        private val GUARD_COLUMNS = arrayOf(
            "guard_episode_id",
            "unhedged_rounds",
            "hedge_broken_sent",
            "box_timeout_sent",
            "guard_closed_observed_at",
        )
        private const val LEGACY_ROW =
            "SELECT CONCAT_WS('|', id, in_episode, outage_notified, version) FROM account_pnl_monitor_state"

        val mysql: TestDatabase = SharedMySqlContainer.database("premiumspread_position_guard_migration")
    }
}
