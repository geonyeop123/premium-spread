package io.premiumspread.infrastructure.common.persistence.jdbc.accountpnl

import io.premiumspread.domain.accountpnl.AccountPnlLedgerPolicy
import io.premiumspread.domain.accountpnl.AccountPnlMail
import io.premiumspread.domain.accountpnl.AppliedFx
import io.premiumspread.domain.accountpnl.ForeignLeg
import io.premiumspread.domain.accountpnl.ForeignPerpPositionSource
import io.premiumspread.domain.accountpnl.ForeignRealized
import io.premiumspread.domain.accountpnl.KoreaLeg
import io.premiumspread.domain.accountpnl.KoreaRealized
import io.premiumspread.domain.accountpnl.OwnerAlertRows
import io.premiumspread.domain.accountpnl.PositionLegs
import io.premiumspread.domain.accountpnl.RealizedPnlSettledContent
import io.premiumspread.domain.accountpnl.SettlementFailure
import io.premiumspread.domain.accountpnl.SettlementOutcome
import io.premiumspread.domain.accountpnl.SettlementStatus
import io.premiumspread.domain.accountpnl.SettlementTarget
import io.premiumspread.domain.owneralert.DiscordPush
import io.premiumspread.domain.owneralert.DiscordRoute
import io.premiumspread.domain.owneralert.DiscordTarget
import io.premiumspread.domain.owneralert.OwnerAlertRoute
import io.premiumspread.infrastructure.common.support.LatestSchemaFixture
import io.premiumspread.infrastructure.common.support.SharedMySqlContainer
import io.premiumspread.infrastructure.common.support.TestDatabase
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.DriverManagerDataSource
import java.math.BigDecimal
import java.sql.Timestamp
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * #183 design D7, dod AC14 — settled 기록의 UPDATE 와 정산 확정 알림 outbox INSERT 는 한 트랜잭션이다.
 *
 * INSERT 실패는 실제 DB 제약 위반으로 만든다: 테스트 안에서만 `account_pnl_mail` 에 정산 알림 DISCORD 행을 거절하는
 * CHECK 를 붙인다(도메인 `AccountPnlMail`·`OwnerAlertOutboxRows.validate` 를 통과하는 행이 DB 에서만 실패한다).
 * 붙인 제약은 테스트 끝에 떼고, 남더라도 [LatestSchemaFixture] 가 스키마 지문 차이로 다시 migrate 한다.
 */
@Tag("integration")
class JdbcAccountRealizedPnlStoreAlertIntegrationTest {

    private lateinit var jdbcTemplate: JdbcTemplate
    private lateinit var store: JdbcAccountRealizedPnlStore

    @BeforeEach
    fun setUp() {
        latestSchema.reset()
        val dataSource = DriverManagerDataSource(mysql.utcJdbcUrl, mysql.username, mysql.password)
        jdbcTemplate = JdbcTemplate(dataSource)
        store = JdbcAccountRealizedPnlStore(
            jdbcTemplate,
            DataSourceTransactionManager(dataSource),
            Clock.fixed(NOW, ZoneOffset.UTC),
        )
    }

    @Test
    fun `settled 기록과 알림을 함께 넣으면 정산이 갱신되고 그 seq 키의 outbox 행이 1개 생긴다`() {
        val episode = insertEpisode()
        val outcome = confirmed(target(episode, 2))

        assertThat(store.record(outcome, null, alerts(outcome, DISCORD_ONLY))).isTrue()

        val row = episodeRow(episode)
        assertThat(row["settled_seq"]).isEqualTo(2)
        assertThat(row["total_realized_krw"] as BigDecimal).isEqualByComparingTo("29547")
        val mail = outboxRows().single()
        assertThat(mail["event_key"]).isEqualTo("account-realized-pnl-settled-$episode-2")
        assertThat(mail["channel"]).isEqualTo("DISCORD")
        assertThat(mail["discord_target"]).isEqualTo("PNL")
        assertThat(mail["discord_push"]).isEqualTo("SILENT")
        assertThat(mail["status"]).isEqualTo("PENDING")
        assertThat(mail["attempt_count"]).isEqualTo(0)
        assertThat(mail["discord_layout"]).isNotNull()
        assertThat(instant(mail["created_at"])).isEqualTo(NOW)
    }

    @Test
    fun `outbox INSERT 가 DB 에서 실패하면 정산 기록도 롤백되어 이전 값 그대로이고 outbox 행이 없다`() {
        val episode = insertEpisode()
        // 이전 정산: seq 1, 합계 1000
        assertThat(store.record(confirmed(target(episode, 1)).copy(totalKrw = BigDecimal("1000")), null)).isTrue()
        val before = episodeRow(episode)
        val outcome = confirmed(target(episode, 2))
        // EMAIL 행이 먼저 들어간 뒤 DISCORD 행이 실패한다 — 먼저 들어간 행도 함께 롤백돼야 한다
        val rows = alerts(outcome, EMAIL_AND_DISCORD)
        assertThat(rows.map { it.channel.name }).containsExactly("EMAIL", "DISCORD")

        rejectSettledDiscordRows {
            assertThatThrownBy { store.record(outcome, null, rows) }.isInstanceOf(DataAccessException::class.java)
        }

        val after = episodeRow(episode)
        assertThat(after["settled_seq"]).isEqualTo(1)
        assertThat(after["total_realized_krw"] as BigDecimal).isEqualByComparingTo("1000")
        assertThat(after).isEqualTo(before)
        assertThat(outboxRows()).isEmpty()
    }

    @Test
    fun `단조 조건에 막힌 settled 기록은 false 이고 outbox 행을 만들지 않는다`() {
        val episode = insertEpisode()
        assertThat(store.record(confirmed(target(episode, 3)), null)).isTrue()
        val before = episodeRow(episode)
        val stale = confirmed(target(episode, 2))

        assertThat(store.record(stale, null, alerts(stale, DISCORD_ONLY))).isFalse()

        assertThat(episodeRow(episode)).isEqualTo(before)
        assertThat(outboxRows()).isEmpty()
    }

    @Test
    fun `같은 seq 를 다시 기록하면 단조 조건에 막혀 outbox 행이 1개 그대로다`() {
        val episode = insertEpisode()
        val outcome = confirmed(target(episode, 2))
        assertThat(store.record(outcome, null, alerts(outcome, DISCORD_ONLY))).isTrue()

        assertThat(store.record(outcome, null, alerts(outcome, DISCORD_ONLY))).isFalse()

        assertThat(outboxRows()).hasSize(1)
    }

    @Test
    fun `미확정 기록에 알림을 넘기면 IllegalArgumentException 이고 DB 가 변하지 않는다`() {
        val episode = insertEpisode()
        val settled = confirmed(target(episode, 2))
        val pending = settled.copy(
            foreignStatus = SettlementStatus.PENDING,
            fx = null,
            totalKrw = null,
            failure = SettlementFailure.FX,
        )
        val before = episodeRow(episode)

        assertThatThrownBy { store.record(pending, NOW.plusSeconds(300), alerts(settled, DISCORD_ONLY)) }
            .isInstanceOf(IllegalArgumentException::class.java)

        assertThat(episodeRow(episode)).isEqualTo(before)
        assertThat(outboxRows()).isEmpty()
    }

    // ---------------------------------------------------------------- fixture

    /** 테스트 동안만 정산 알림 DISCORD 행을 거절하는 CHECK 를 붙인다. */
    private fun rejectSettledDiscordRows(block: () -> Unit) {
        jdbcTemplate.execute(
            "ALTER TABLE account_pnl_mail ADD CONSTRAINT ck_test_reject_settled_discord " +
                "CHECK (NOT (event_key LIKE 'account-realized-pnl-settled-%' AND channel = 'DISCORD'))",
        )
        try {
            block()
        } finally {
            jdbcTemplate.execute("ALTER TABLE account_pnl_mail DROP CHECK ck_test_reject_settled_discord")
        }
    }

    private fun alerts(outcome: SettlementOutcome, route: OwnerAlertRoute): List<AccountPnlMail> =
        OwnerAlertRows.expand(RealizedPnlSettledContent.message(outcome, AccountPnlLedgerPolicy.ZONE), route)

    private fun target(episode: Long, seq: Int) = SettlementTarget(
        episodeId = episode,
        seq = seq,
        occurredAt = NOW.minusSeconds(1200),
        legs = PositionLegs(KoreaLeg.EMPTY, ForeignLeg.FLAT),
        source = ForeignPerpPositionSource.EXCHANGE_API,
        lowerExclusive = NOW.minusSeconds(5400),
        attempts = 0,
    )

    private fun confirmed(target: SettlementTarget) = SettlementOutcome(
        target = target,
        koreaStatus = SettlementStatus.CONFIRMED,
        korea = KoreaRealized(BigDecimal("15000.1234")),
        foreignStatus = SettlementStatus.CONFIRMED,
        foreign = ForeignRealized(BigDecimal("12.5"), BigDecimal("1.25"), BigDecimal("-0.5")),
        fx = AppliedFx(BigDecimal("1385.5"), NOW.minusSeconds(1200)),
        totalKrw = BigDecimal("29547"),
        failure = null,
        decidedAt = NOW,
    )

    private fun insertEpisode(): Long {
        jdbcTemplate.update(
            """
            INSERT INTO account_position_episode (status, opened_at, closed_at, korea_quantity, korea_average_price,
                foreign_signed_quantity, foreign_entry_price, position_source, event_count, created_at, updated_at)
            VALUES ('CLOSED', ?, ?, '0', '0', '0', '0', 'EXCHANGE_API', 1, ?, ?)
            """.trimIndent(),
            Timestamp.from(NOW.minusSeconds(1800)),
            Timestamp.from(NOW.minusSeconds(1200)),
            Timestamp.from(NOW),
            Timestamp.from(NOW),
        )
        return jdbcTemplate.queryForObject("SELECT MAX(id) FROM account_position_episode", Long::class.java)!!
    }

    private fun episodeRow(id: Long): Map<String, Any?> =
        jdbcTemplate.queryForMap("SELECT * FROM account_position_episode WHERE id = ?", id)

    private fun instant(value: Any?): Instant = when (value) {
        is Timestamp -> value.toInstant()
        is LocalDateTime -> value.toInstant(ZoneOffset.UTC)
        else -> error("not a timestamp: ${value?.javaClass}")
    }

    private fun outboxRows(): List<Map<String, Any?>> = jdbcTemplate.queryForList("SELECT * FROM account_pnl_mail ORDER BY id")

    companion object {
        private val NOW = Instant.parse("2026-11-10T00:30:00Z")
        private val PNL_SILENT = DiscordRoute(DiscordTarget.PNL, DiscordPush.SILENT)
        private val DISCORD_ONLY = OwnerAlertRoute(email = false, discord = PNL_SILENT)
        private val EMAIL_AND_DISCORD = OwnerAlertRoute(email = true, discord = PNL_SILENT)

        val mysql: TestDatabase = SharedMySqlContainer.database("premiumspread_account_realized_pnl_alert")
        private val latestSchema = LatestSchemaFixture(mysql)
    }
}
