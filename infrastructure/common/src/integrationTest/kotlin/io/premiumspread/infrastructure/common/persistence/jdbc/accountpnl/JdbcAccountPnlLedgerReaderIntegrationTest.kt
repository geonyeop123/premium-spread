package io.premiumspread.infrastructure.common.persistence.jdbc.accountpnl

import io.premiumspread.domain.accountpnl.LedgerCursor
import io.premiumspread.domain.accountpnl.LedgerEpisodeStatus
import io.premiumspread.domain.accountpnl.LedgerState
import io.premiumspread.domain.accountpnl.SettlementFailure
import io.premiumspread.domain.accountpnl.SettlementStatus
import io.premiumspread.infrastructure.common.support.LatestSchemaFixture
import io.premiumspread.infrastructure.common.support.SharedMySqlContainer
import io.premiumspread.infrastructure.common.support.TestDatabase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import java.math.BigDecimal
import java.sql.Timestamp
import java.time.Instant

/** dod AC6 — 장부 건 목록 페이지(커서·범위)와 요약 입력 조회. */
@Tag("integration")
class JdbcAccountPnlLedgerReaderIntegrationTest {

    private lateinit var jdbcTemplate: JdbcTemplate
    private lateinit var reader: JdbcAccountPnlLedgerReader

    @BeforeEach
    fun setUp() {
        latestSchema.reset()
        jdbcTemplate = JdbcTemplate(DriverManagerDataSource(mysql.utcJdbcUrl, mysql.username, mysql.password))
        reader = JdbcAccountPnlLedgerReader(jdbcTemplate)
    }

    @Test
    fun `from 은 포함하고 to 는 제외한다`() {
        val before = closed(opened = at(9))
        val atFrom = closed(opened = at(10))
        val inside = closed(opened = at(11))
        val atTo = closed(opened = at(12))

        val page = reader.page(at(10), at(12), null, 10)

        assertThat(page.episodes.map { it.id }).containsExactly(inside, atFrom)
        assertThat(page.next).isNull()
        assertThat(page.episodes.map { it.id }).doesNotContain(before, atTo)
    }

    @Test
    fun `같은 opened_at 세 건을 size 2 로 두 페이지 읽으면 누락과 중복이 없고 마지막 next 는 null 이다`() {
        val ids = listOf(closed(opened = at(10)), closed(opened = at(10)), closed(opened = at(10)))
        val newest = closed(opened = at(11))

        val first = reader.page(null, null, null, 2)
        assertThat(first.episodes.map { it.id }).containsExactly(newest, ids[2])
        assertThat(first.next).isEqualTo(LedgerCursor(at(10), ids[2]))

        val second = reader.page(null, null, first.next, 2)
        assertThat(second.episodes.map { it.id }).containsExactly(ids[1], ids[0])
        assertThat(second.next).isNull()
    }

    @Test
    fun `마이크로초 정밀도 커서로 읽어도 누락과 중복이 없고 커서 시각이 마이크로초까지 보존된다`() {
        val micro = Instant.parse("2026-11-10T00:00:00.123456Z")
        val neighbour = Instant.parse("2026-11-10T00:00:00.123457Z")
        val a = closed(opened = micro)
        val b = closed(opened = micro)
        val c = closed(opened = neighbour)
        val d = closed(opened = Instant.parse("2026-11-10T00:00:00.123455Z"))

        val first = reader.page(null, null, null, 2)
        assertThat(first.episodes.map { it.id }).containsExactly(c, b)
        assertThat(first.next).isEqualTo(LedgerCursor(micro, b))

        val second = reader.page(null, null, first.next, 2)
        assertThat(second.episodes.map { it.id }).containsExactly(a, d)
        assertThat(second.next).isNull()
        assertThat(first.episodes.map { it.openedAt }).containsExactly(neighbour, micro)
    }

    @Test
    fun `size 와 같은 개수만 남으면 next 는 null 이다`() {
        closed(opened = at(10))
        closed(opened = at(11))

        val page = reader.page(null, null, null, 2)

        assertThat(page.episodes).hasSize(2)
        assertThat(page.next).isNull()
    }

    @Test
    fun `NULL 열은 null 로 DECIMAL 은 BigDecimal 로 매핑한다`() {
        val bare = open(opened = at(10))
        val full = closed(opened = at(11))
        jdbcTemplate.update(
            """
            UPDATE account_position_episode SET korea_settlement='CONFIRMED', foreign_settlement='MANUAL',
                settlement_failure='FX', settled_seq=3, settled_at=?, korea_realized_krw=1234.5600,
                foreign_realized_pnl_usdt=1.50000000, foreign_commission_usdt=0.10000000, foreign_funding_usdt=-0.02000000,
                fx_rate=1400.12345678, fx_observed_at=?, total_realized_krw=2000 WHERE id=?
            """.trimIndent(),
            Timestamp.from(at(12)),
            Timestamp.from(at(11)),
            full,
        )

        val episodes = reader.page(null, null, null, 10).episodes.associateBy { it.id }

        val b = episodes.getValue(bare)
        assertThat(b.status).isEqualTo(LedgerEpisodeStatus.OPEN)
        assertThat(b.closedAt).isNull()
        assertThat(b.koreaSettlement).isNull()
        assertThat(b.settledSeq).isNull()
        assertThat(b.totalRealizedKrw).isNull()
        assertThat(b.fxRate).isNull()
        val f = episodes.getValue(full)
        assertThat(f.status).isEqualTo(LedgerEpisodeStatus.CLOSED)
        assertThat(f.closedAt).isEqualTo(at(11).plusSeconds(60))
        assertThat(f.koreaSettlement).isEqualTo(SettlementStatus.CONFIRMED)
        assertThat(f.foreignSettlement).isEqualTo(SettlementStatus.MANUAL)
        assertThat(f.settlementFailure).isEqualTo(SettlementFailure.FX)
        assertThat(f.settledSeq).isEqualTo(3)
        assertThat(f.settledAt).isEqualTo(at(12))
        assertThat(f.koreaRealizedKrw).isEqualByComparingTo(BigDecimal("1234.56"))
        assertThat(f.foreignRealizedPnlUsdt).isEqualByComparingTo(BigDecimal("1.5"))
        assertThat(f.foreignCommissionUsdt).isEqualByComparingTo(BigDecimal("0.1"))
        assertThat(f.foreignFundingUsdt).isEqualByComparingTo(BigDecimal("-0.02"))
        assertThat(f.fxRate).isEqualByComparingTo(BigDecimal("1400.12345678"))
        assertThat(f.fxObservedAt).isEqualTo(at(11))
        assertThat(f.totalRealizedKrw).isEqualByComparingTo(BigDecimal("2000"))
        assertThat(f.ledgerState).isEqualTo(LedgerState.CONFIRMED)
    }

    @Test
    fun `summaryInputs 는 NONE 건을 제외하고 확정 seq 와 미정산 건을 포함한다`() {
        val none = open(opened = at(9))
        val settled = closed(opened = at(10))
        update("settled_seq=2, settled_at=?", settled, Timestamp.from(at(11)))
        val closedUnsettled = closed(opened = at(13))

        val ids = reader.summaryInputs().map { it.id }

        assertThat(ids).containsExactlyInAnyOrder(settled, closedUnsettled)
        assertThat(ids).doesNotContain(none)
    }

    @Test
    fun `summaryInputs 는 열린 건의 한쪽 PENDING 을 포함한다`() {
        val open = open(opened = at(9))
        update("korea_settlement='PENDING'", open)
        assertThat(reader.summaryInputs().map { it.id }).containsExactly(open)

        update("korea_settlement='CONFIRMED', foreign_settlement='PENDING'", open)
        assertThat(reader.summaryInputs().map { it.id }).containsExactly(open)

        update("foreign_settlement='CONFIRMED'", open)
        assertThat(reader.summaryInputs()).isEmpty()
    }

    private fun update(assignments: String, id: Long, vararg args: Any) {
        jdbcTemplate.update("UPDATE account_position_episode SET $assignments WHERE id=?", *args, id)
    }

    private fun open(opened: Instant): Long = insert("OPEN", opened, null)

    private fun closed(opened: Instant): Long = insert("CLOSED", opened, opened.plusSeconds(60))

    private fun insert(status: String, opened: Instant, closed: Instant?): Long {
        jdbcTemplate.update(
            """
            INSERT INTO account_position_episode (status, opened_at, closed_at, korea_quantity, korea_average_price,
                foreign_signed_quantity, foreign_entry_price, position_source, event_count, created_at, updated_at)
            VALUES (?, ?, ?, '0', '0', '0', '0', 'EXCHANGE_API', 1, ?, ?)
            """.trimIndent(),
            status,
            Timestamp.from(opened),
            closed?.let(Timestamp::from),
            Timestamp.from(BASE),
            Timestamp.from(BASE),
        )
        return jdbcTemplate.queryForObject("SELECT MAX(id) FROM account_position_episode", Long::class.java)!!
    }

    private fun at(hour: Long): Instant = BASE.plusSeconds(3600 * hour)

    companion object {
        private val BASE = Instant.parse("2026-11-10T00:00:00Z")

        val mysql: TestDatabase = SharedMySqlContainer.database("premiumspread_account_pnl_ledger_reader")
        private val latestSchema = LatestSchemaFixture(mysql)
    }
}
