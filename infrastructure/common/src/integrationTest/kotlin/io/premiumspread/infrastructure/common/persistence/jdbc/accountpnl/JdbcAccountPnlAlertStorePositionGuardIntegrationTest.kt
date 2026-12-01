package io.premiumspread.infrastructure.common.persistence.jdbc.accountpnl

import io.premiumspread.domain.accountpnl.AccountAlertState
import io.premiumspread.domain.accountpnl.AccountPnlMail
import io.premiumspread.domain.accountpnl.AccountPnlMonitorState
import io.premiumspread.domain.accountpnl.OutageState
import io.premiumspread.domain.accountpnl.PnlAlertState
import io.premiumspread.domain.accountpnl.PositionGuardState
import io.premiumspread.infrastructure.common.support.LatestSchemaFixture
import io.premiumspread.infrastructure.common.support.SharedMySqlContainer
import io.premiumspread.infrastructure.common.support.TestDatabase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.DriverManagerDataSource
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@Tag("integration")
class JdbcAccountPnlAlertStorePositionGuardIntegrationTest {

    private lateinit var jdbcTemplate: JdbcTemplate
    private lateinit var store: JdbcAccountPnlAlertStore

    @BeforeEach
    fun setUp() {
        latestSchema.reset()
        val dataSource = DriverManagerDataSource(mysql.utcJdbcUrl, mysql.username, mysql.password)
        jdbcTemplate = JdbcTemplate(dataSource)
        store = JdbcAccountPnlAlertStore(
            jdbcTemplate,
            DataSourceTransactionManager(dataSource),
            Clock.fixed(NOW, ZoneOffset.UTC),
        )
    }

    @Test
    fun `guard 5필드를 저장하고 같은 값으로 읽는다`() {
        assertThat(store.save(0, state(GUARD), listOf(mail("guard-1")))).isTrue()

        assertThat(store.load().account.guard).isEqualTo(GUARD)
        assertThat(store.load().version).isEqualTo(1)

        // 갱신 경로(UPDATE)도 왕복한다 — INITIAL 로 되돌렸다가 다른 값으로 바꾼다
        assertThat(store.save(1, state(PositionGuardState.INITIAL), emptyList())).isTrue()
        assertThat(store.load().account.guard).isEqualTo(PositionGuardState.INITIAL)

        val updated = GUARD.copy(episodeId = 99, unhedgedRounds = 5, boxTimeoutSent = false, closedObservedAt = null)
        assertThat(store.save(2, state(updated), emptyList())).isTrue()
        assertThat(store.load().account.guard).isEqualTo(updated)
    }

    @Test
    fun `version 이 다르면 guard 열도 outbox 행도 호출 전과 같다`() {
        assertThat(store.save(0, state(GUARD), listOf(mail("first")))).isTrue()
        val changed = GUARD.copy(episodeId = 2, unhedgedRounds = 9, hedgeBrokenSent = false, boxTimeoutSent = false)

        assertThat(store.save(5, state(changed), listOf(mail("stale")))).isFalse()

        assertThat(store.load().account.guard).isEqualTo(GUARD)
        assertThat(store.load().version).isEqualTo(1)
        assertThat(jdbcTemplate.queryForList("SELECT event_key FROM account_pnl_mail").map { it["event_key"] })
            .containsExactly("first")
    }

    private fun state(guard: PositionGuardState) = AccountPnlMonitorState(
        PnlAlertState.INITIAL,
        OutageState.INITIAL,
        0,
        AccountAlertState.INITIAL.copy(guard = guard),
    )

    private fun mail(eventKey: String) = AccountPnlMail(eventKey, "subject $eventKey", "body $eventKey")

    companion object {
        private val NOW = Instant.parse("2026-11-10T00:30:00Z")
        private val GUARD = PositionGuardState(
            episodeId = 42,
            unhedgedRounds = 3,
            hedgeBrokenSent = true,
            boxTimeoutSent = true,
            closedObservedAt = Instant.parse("2026-09-01T01:02:03.456789Z"),
        )

        val mysql: TestDatabase = SharedMySqlContainer.database("premiumspread_position_guard_store")
        private val latestSchema = LatestSchemaFixture(mysql)
    }
}
