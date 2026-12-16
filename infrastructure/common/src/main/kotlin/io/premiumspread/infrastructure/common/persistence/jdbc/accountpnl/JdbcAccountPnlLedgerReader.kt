package io.premiumspread.infrastructure.common.persistence.jdbc.accountpnl

import io.premiumspread.domain.accountpnl.AccountPnlLedgerReadPort
import io.premiumspread.domain.accountpnl.LedgerCursor
import io.premiumspread.domain.accountpnl.LedgerEpisode
import io.premiumspread.domain.accountpnl.LedgerEpisodeStatus
import io.premiumspread.domain.accountpnl.LedgerPage
import io.premiumspread.domain.accountpnl.SettlementFailure
import io.premiumspread.domain.accountpnl.SettlementStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant

/**
 * 확정 손익 장부 조회 (#183, design D4). 읽기 전용이다.
 *
 * - [page]: `[from, to)`, 정렬 `(opened_at DESC, id DESC)`, 커서 뒤(엄격)부터 size+1 행을 읽어 다음 페이지 유무를 안다.
 * - [summaryInputs]: 확정 seq 가 있거나 정산할 사건이 남은 건.
 * - 금액은 로그·예외 메시지에 넣지 않는다.
 */
@Repository
class JdbcAccountPnlLedgerReader(private val jdbcTemplate: JdbcTemplate) : AccountPnlLedgerReadPort {

    override fun page(from: Instant?, to: Instant?, cursor: LedgerCursor?, size: Int): LedgerPage {
        require(size > 0) { "size must be positive" }
        val fromTs = from?.let(Timestamp::from)
        val toTs = to?.let(Timestamp::from)
        val cursorTs = cursor?.let { Timestamp.from(it.openedAt) }
        val rows = jdbcTemplate.query(
            """
            SELECT $LEDGER_EPISODE_COLUMNS FROM account_position_episode
            WHERE (? IS NULL OR opened_at >= ?)
              AND (? IS NULL OR opened_at < ?)
              AND (? IS NULL OR opened_at < ? OR (opened_at = ? AND id < ?))
            ORDER BY opened_at DESC, id DESC
            LIMIT ?
            """.trimIndent(),
            { rs, _ -> rs.toLedgerEpisode() },
            fromTs,
            fromTs,
            toTs,
            toTs,
            cursorTs,
            cursorTs,
            cursorTs,
            cursor?.id,
            size + 1,
        )
        if (rows.size <= size) return LedgerPage(rows, null)
        val episodes = rows.subList(0, size).toList()
        val last = episodes.last()
        return LedgerPage(episodes, LedgerCursor(last.openedAt, last.id))
    }

    override fun summaryInputs(): List<LedgerEpisode> =
        jdbcTemplate.query(
            """
            SELECT $LEDGER_EPISODE_COLUMNS FROM account_position_episode
            WHERE settled_seq IS NOT NULL
               OR korea_settlement = 'PENDING'
               OR foreign_settlement = 'PENDING'
               OR (status = 'CLOSED' AND settled_seq IS NULL)
            ORDER BY opened_at ASC, id ASC
            """.trimIndent(),
        ) { rs, _ -> rs.toLedgerEpisode() }
}

/** 장부 건 한 행의 열. 열린 포지션 조회([JdbcAccountLivePositionReader])도 같은 열·매핑으로 마지막 정리 건을 읽는다. */
internal const val LEDGER_EPISODE_COLUMNS =
    "id, status, opened_at, closed_at, korea_settlement, foreign_settlement, settlement_failure, " +
        "settled_seq, settled_at, korea_realized_krw, foreign_realized_pnl_usdt, foreign_commission_usdt, " +
        "foreign_funding_usdt, fx_rate, fx_observed_at, total_realized_krw"

internal fun ResultSet.toLedgerEpisode(): LedgerEpisode = LedgerEpisode(
    id = getLong("id"),
    status = LedgerEpisodeStatus.valueOf(getString("status")),
    openedAt = instant("opened_at")!!,
    closedAt = instant("closed_at"),
    koreaSettlement = getString("korea_settlement")?.let(SettlementStatus::valueOf),
    foreignSettlement = getString("foreign_settlement")?.let(SettlementStatus::valueOf),
    settlementFailure = getString("settlement_failure")?.let(SettlementFailure::valueOf),
    settledSeq = getInt("settled_seq").takeUnless { wasNull() },
    settledAt = instant("settled_at"),
    koreaRealizedKrw = getBigDecimal("korea_realized_krw"),
    foreignRealizedPnlUsdt = getBigDecimal("foreign_realized_pnl_usdt"),
    foreignCommissionUsdt = getBigDecimal("foreign_commission_usdt"),
    foreignFundingUsdt = getBigDecimal("foreign_funding_usdt"),
    fxRate = getBigDecimal("fx_rate"),
    fxObservedAt = instant("fx_observed_at"),
    totalRealizedKrw = getBigDecimal("total_realized_krw"),
)

private fun ResultSet.instant(column: String): Instant? = getTimestamp(column)?.toInstant()
