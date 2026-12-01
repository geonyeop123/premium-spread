package io.premiumspread.infrastructure.common.persistence.jdbc.accountpnl

import io.premiumspread.domain.accountpnl.OpenEpisodeRef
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
import java.sql.Timestamp
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@Tag("integration")
class JdbcAccountOpenEpisodeReadIntegrationTest {

    private lateinit var jdbcTemplate: JdbcTemplate
    private lateinit var store: JdbcAccountPositionHistoryStore

    @BeforeEach
    fun setUp() {
        latestSchema.reset()
        val dataSource = DriverManagerDataSource(mysql.utcJdbcUrl, mysql.username, mysql.password)
        jdbcTemplate = JdbcTemplate(dataSource)
        store = JdbcAccountPositionHistoryStore(
            jdbcTemplate,
            DataSourceTransactionManager(dataSource),
            Clock.fixed(NOW, ZoneOffset.UTC),
        )
    }

    @Test
    fun `OPEN 건이 있으면 그 id 와 opened_at 을 낸다`() {
        insertEpisode("CLOSED", OPENED_AT.minusSeconds(3600), closedAt = OPENED_AT.minusSeconds(60))
        val openId = insertEpisode("OPEN", OPENED_AT, closedAt = null)

        assertThat(store.findOpenEpisode()).isEqualTo(OpenEpisodeRef(openId, OPENED_AT))
    }

    @Test
    fun `닫힌 건만 있으면 null 이다`() {
        insertEpisode("CLOSED", OPENED_AT.minusSeconds(3600), closedAt = OPENED_AT)

        assertThat(store.findOpenEpisode()).isNull()
    }

    @Test
    fun `건이 없으면 null 이다`() {
        assertThat(store.findOpenEpisode()).isNull()
    }

    private fun insertEpisode(status: String, openedAt: Instant, closedAt: Instant?): Long {
        jdbcTemplate.update(
            """
            INSERT INTO account_position_episode (
                status, opened_at, closed_at, korea_quantity, korea_average_price,
                foreign_signed_quantity, foreign_entry_price, position_source, event_count, created_at, updated_at
            ) VALUES (?, ?, ?, '1', '100', '-1', '70', 'EXCHANGE_API', 1, ?, ?)
            """.trimIndent(),
            status,
            Timestamp.from(openedAt),
            closedAt?.let { Timestamp.from(it) },
            Timestamp.from(NOW),
            Timestamp.from(NOW),
        )
        return requireNotNull(jdbcTemplate.queryForObject("SELECT MAX(id) FROM account_position_episode", Long::class.java))
    }

    companion object {
        private val NOW = Instant.parse("2026-11-10T00:30:00Z")
        private val OPENED_AT = Instant.parse("2026-10-01T00:00:00.123456Z")

        val mysql: TestDatabase = SharedMySqlContainer.database("premiumspread_open_episode_read")
        private val latestSchema = LatestSchemaFixture(mysql)
    }
}
