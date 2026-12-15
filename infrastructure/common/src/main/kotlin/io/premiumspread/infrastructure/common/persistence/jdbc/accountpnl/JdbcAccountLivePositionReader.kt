package io.premiumspread.infrastructure.common.persistence.jdbc.accountpnl

import io.premiumspread.domain.accountpnl.AccountCash
import io.premiumspread.domain.accountpnl.AccountLivePoint
import io.premiumspread.domain.accountpnl.AccountLivePositionReadPort
import io.premiumspread.domain.accountpnl.AccountLiveSnapshot
import io.premiumspread.domain.accountpnl.AccountPnlLatest
import io.premiumspread.domain.accountpnl.ForeignLeg
import io.premiumspread.domain.accountpnl.ForeignLegObservation
import io.premiumspread.domain.accountpnl.ForeignPerpMarginType
import io.premiumspread.domain.accountpnl.ForeignPerpPositionSource
import io.premiumspread.domain.accountpnl.KoreaLeg
import io.premiumspread.domain.accountpnl.LedgerEpisode
import io.premiumspread.domain.accountpnl.LiquidationProximityState
import io.premiumspread.domain.accountpnl.OpenEpisodeRef
import io.premiumspread.domain.accountpnl.PerpSide
import io.premiumspread.domain.accountpnl.PositionEvent
import io.premiumspread.domain.accountpnl.PositionEventType
import io.premiumspread.domain.accountpnl.PositionGuardState
import io.premiumspread.domain.accountpnl.PositionLegs
import io.premiumspread.domain.accountpnl.PositionObservation
import io.premiumspread.domain.accountpnl.PositionObservationBreakdown
import io.premiumspread.domain.accountpnl.PositionObservationKind
import io.premiumspread.domain.accountpnl.RecordedPositionEvent
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.math.BigDecimal
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant

/**
 * 실계정 열린 포지션 조회 (#198 design D2·D6). 읽기 전용이다.
 *
 * [live] 의 SELECT 들은 **읽기 전용·REPEATABLE READ 트랜잭션 하나**에서 실행한다 — InnoDB 일관 스냅샷이라
 * 모니터 회차 저장과 겹쳐도 열린 건·관측·분해·사건·마지막 정리 건이 서로 다른 회차로 섞이지 않는다.
 *
 * - 보유 중: 열린 건의 최신 HOLDING 관측 + 같은 키의 분해(V34)·바이낸스 레그(V28) 행(LEFT JOIN, 없으면 null), 사건, monitor state.
 * - 보유 없음: 최신 FLAT 관측, 마지막 CLOSED 건(`closed_at DESC, id DESC`, 장부 열).
 * - 현금은 `account_pnl_latest`. 금액은 로그·예외 메시지에 넣지 않는다.
 */
@Repository
class JdbcAccountLivePositionReader(private val jdbcTemplate: JdbcTemplate, transactionManager: PlatformTransactionManager) :
    AccountLivePositionReadPort {

    private val readTransaction = TransactionTemplate(transactionManager).apply {
        isReadOnly = true
        isolationLevel = TransactionDefinition.ISOLATION_REPEATABLE_READ
    }

    override fun live(): AccountLiveSnapshot = checkNotNull(readTransaction.execute { readSnapshot() })

    override fun series(episodeId: Long, from: Instant, to: Instant, bucketSeconds: Long): List<AccountLivePoint> {
        require(bucketSeconds > 0) { "bucketSeconds must be positive." }
        if (!to.isAfter(from)) return emptyList()
        val fromTs = Timestamp.from(from)
        return jdbcTemplate.query(
            SERIES_SQL,
            { rs, _ ->
                AccountLivePoint(
                    observedAt = rs.getTimestamp("observed_at").toInstant(),
                    netKrw = rs.getBigDecimal("net_krw"),
                    netPercent = rs.getBigDecimal("net_percent"),
                    premiumGapPercentPoint = rs.getBigDecimal("premium_gap_percent_point"),
                )
            },
            fromTs,
            bucketSeconds,
            episodeId,
            fromTs,
            Timestamp.from(to),
        )
    }

    private fun readSnapshot(): AccountLiveSnapshot {
        val open = openEpisode()
        val latest = latest()
        if (open == null) {
            return AccountLiveSnapshot(
                openEpisode = null,
                holding = null,
                breakdown = null,
                foreignLeg = null,
                events = emptyList(),
                guard = null,
                liquidation = null,
                latest = latest,
                reentry = latestFlatObservation(),
                lastClosed = lastClosedEpisode(),
            )
        }
        val holding = latestHolding(open.id)
        val monitor = monitorState()
        return AccountLiveSnapshot(
            openEpisode = open,
            holding = holding?.observation,
            breakdown = holding?.breakdown,
            foreignLeg = holding?.foreignLeg,
            events = events(open.id),
            guard = monitor?.guard,
            liquidation = monitor?.liquidation,
            latest = latest,
            reentry = null,
            lastClosed = null,
        )
    }

    private fun openEpisode(): OpenEpisodeRef? =
        jdbcTemplate.query("SELECT id, opened_at FROM account_position_episode WHERE status = 'OPEN'") { rs, _ ->
            OpenEpisodeRef(rs.getLong("id"), rs.getTimestamp("opened_at").toInstant())
        }.singleOrNull()

    private fun latestHolding(episodeId: Long): HoldingRow? =
        jdbcTemplate.query(LATEST_HOLDING_SQL, { rs, _ -> rs.toHoldingRow() }, episodeId).singleOrNull()

    private fun latestFlatObservation(): PositionObservation? =
        jdbcTemplate.query(LATEST_FLAT_SQL) { rs, _ -> rs.toObservation() }.singleOrNull()

    private fun lastClosedEpisode(): LedgerEpisode? =
        jdbcTemplate.query(
            "SELECT $LEDGER_EPISODE_COLUMNS FROM account_position_episode " +
                "WHERE status = 'CLOSED' ORDER BY closed_at DESC, id DESC LIMIT 1",
        ) { rs, _ -> rs.toLedgerEpisode() }.singleOrNull()

    private fun events(episodeId: Long): List<RecordedPositionEvent> =
        jdbcTemplate.query(
            """
            SELECT seq, event_type, occurred_at, korea_quantity, korea_average_price,
                   foreign_signed_quantity, foreign_entry_price, hedged, position_source
            FROM account_position_event
            WHERE episode_id = ?
            ORDER BY seq
            """.trimIndent(),
            { rs, _ ->
                RecordedPositionEvent(
                    seq = rs.getInt("seq"),
                    event = PositionEvent(
                        type = PositionEventType.valueOf(rs.getString("event_type")),
                        legs = PositionLegs(
                            KoreaLeg.of(rs.text("korea_quantity"), rs.text("korea_average_price")),
                            ForeignLeg.of(rs.text("foreign_signed_quantity"), rs.text("foreign_entry_price")),
                        ),
                        hedged = rs.getBoolean("hedged"),
                        source = ForeignPerpPositionSource.valueOf(rs.getString("position_source")),
                        occurredAt = rs.getTimestamp("occurred_at").toInstant(),
                    ),
                )
            },
            episodeId,
        )

    private fun monitorState(): MonitorRow? =
        jdbcTemplate.query(
            """
            SELECT guard_episode_id, unhedged_rounds, hedge_broken_sent, box_timeout_sent, guard_closed_observed_at,
                   liquidation_side, liquidation_entry_price, liquidation_level
            FROM account_pnl_monitor_state
            WHERE id = 1
            """.trimIndent(),
        ) { rs, _ ->
            MonitorRow(
                guard = PositionGuardState(
                    episodeId = rs.getLong("guard_episode_id").takeUnless { rs.wasNull() },
                    unhedgedRounds = rs.getInt("unhedged_rounds"),
                    hedgeBrokenSent = rs.getBoolean("hedge_broken_sent"),
                    boxTimeoutSent = rs.getBoolean("box_timeout_sent"),
                    closedObservedAt = rs.getTimestamp("guard_closed_observed_at")?.toInstant(),
                ),
                liquidation = rs.toLiquidation(),
            )
        }.singleOrNull()

    private fun latest(): AccountPnlLatest? =
        jdbcTemplate.query(
            "SELECT has_position, net_percent, net_krw, bithumb_krw_balance, binance_available_usdt, " +
                "bithumb_usdt_price_krw, calculated_at FROM account_pnl_latest WHERE id = 1",
        ) { rs, _ ->
            AccountPnlLatest(
                position = rs.getBoolean("has_position"),
                netPercent = rs.getBigDecimal("net_percent"),
                netKrw = rs.getBigDecimal("net_krw"),
                calculatedAt = rs.getTimestamp("calculated_at").toInstant(),
                cash = AccountCash(
                    bithumbKrwBalance = rs.getBigDecimal("bithumb_krw_balance"),
                    binanceAvailableUsdt = rs.getBigDecimal("binance_available_usdt"),
                    bithumbUsdtPriceKrw = rs.getBigDecimal("bithumb_usdt_price_krw"),
                ),
            )
        }.singleOrNull()

    private fun ResultSet.toHoldingRow(): HoldingRow = HoldingRow(
        observation = toObservation(),
        breakdown = toBreakdown(),
        foreignLeg = toForeignLeg(),
    )

    private fun ResultSet.toObservation(): PositionObservation = PositionObservation(
        kind = PositionObservationKind.valueOf(getString("kind")),
        observedAt = getTimestamp("observed_at").toInstant(),
        netPercent = getBigDecimal("net_percent"),
        netKrw = getBigDecimal("net_krw"),
        currentPremiumPercent = getBigDecimal("current_premium_percent"),
        entryPremiumPercent = getBigDecimal("entry_premium_percent"),
        premiumGapPercentPoint = getBigDecimal("premium_gap_percent_point"),
        fxRate = getBigDecimal("fx_rate"),
        koreaExitPrice = getBigDecimal("korea_exit_price"),
        foreignExitPrice = getBigDecimal("foreign_exit_price"),
    )

    /** LEFT JOIN 이라 분해 행이 없으면(V34 이전 관측) NOT NULL 열인 `b_korea_quantity` 가 NULL 이다. */
    private fun ResultSet.toBreakdown(): PositionObservationBreakdown? {
        val koreaQuantity = getBigDecimal("b_korea_quantity") ?: return null
        return PositionObservationBreakdown(
            koreaQuantity = koreaQuantity,
            koreaAveragePrice = getBigDecimal("b_korea_average_price"),
            foreignQuantity = getBigDecimal("b_foreign_quantity"),
            foreignEntryPrice = getBigDecimal("b_foreign_entry_price"),
            koreaPnlKrw = getBigDecimal("b_korea_pnl_krw"),
            foreignPnlUsdt = getBigDecimal("b_foreign_pnl_usdt"),
            koreaEntryFeeKrw = getBigDecimal("b_korea_entry_fee_krw"),
            foreignEntryFeeUsdt = getBigDecimal("b_foreign_entry_fee_usdt"),
            koreaExitFeeKrw = getBigDecimal("b_korea_exit_fee_krw"),
            foreignExitFeeUsdt = getBigDecimal("b_foreign_exit_fee_usdt"),
            fundingUsdt = getBigDecimal("b_funding_usdt"),
        )
    }

    /** LEFT JOIN 이라 레그 행이 없으면(수동 모드 등) PK 열 `f_observed_at` 이 NULL 이다. */
    private fun ResultSet.toForeignLeg(): ForeignLegObservation? {
        getTimestamp("f_observed_at") ?: return null
        return ForeignLegObservation(
            leverage = getInt("f_leverage").takeUnless { wasNull() },
            marginType = getString("f_margin_type")?.let(ForeignPerpMarginType::valueOf),
            liquidationPrice = getBigDecimal("f_liquidation_price"),
            markPrice = getBigDecimal("f_mark_price"),
            isolatedMargin = getBigDecimal("f_isolated_margin"),
            maintMargin = getBigDecimal("f_maint_margin"),
            entryCommissionUsdt = getBigDecimal("f_entry_commission_usdt"),
            fundingUsdt = getBigDecimal("f_funding_usdt"),
        )
    }

    private fun ResultSet.text(column: String): BigDecimal = BigDecimal(getString(column))

    private class HoldingRow(
        val observation: PositionObservation,
        val breakdown: PositionObservationBreakdown?,
        val foreignLeg: ForeignLegObservation?,
    )

    private class MonitorRow(val guard: PositionGuardState, val liquidation: LiquidationProximityState)

    /** V27 3열은 DB CHECK 로 전부 NULL 이거나 전부 값이 있다 — 진입가는 문자열로 읽어 표시 관측과 compareTo 한다. */
    private fun ResultSet.toLiquidation(): LiquidationProximityState {
        val side = getString("liquidation_side") ?: return LiquidationProximityState.INITIAL
        return LiquidationProximityState(
            PerpSide.valueOf(side),
            BigDecimal(getString("liquidation_entry_price")),
            getInt("liquidation_level"),
        )
    }

    private companion object {
        const val OBSERVATION_COLUMNS =
            "o.kind, o.observed_at, o.net_percent, o.net_krw, o.current_premium_percent, o.entry_premium_percent, " +
                "o.premium_gap_percent_point, o.fx_rate, o.korea_exit_price, o.foreign_exit_price"

        val LATEST_HOLDING_SQL = """
            SELECT $OBSERVATION_COLUMNS,
                   b.korea_quantity AS b_korea_quantity, b.korea_average_price AS b_korea_average_price,
                   b.foreign_quantity AS b_foreign_quantity, b.foreign_entry_price AS b_foreign_entry_price,
                   b.korea_pnl_krw AS b_korea_pnl_krw, b.foreign_pnl_usdt AS b_foreign_pnl_usdt,
                   b.korea_entry_fee_krw AS b_korea_entry_fee_krw, b.foreign_entry_fee_usdt AS b_foreign_entry_fee_usdt,
                   b.korea_exit_fee_krw AS b_korea_exit_fee_krw, b.foreign_exit_fee_usdt AS b_foreign_exit_fee_usdt,
                   b.funding_usdt AS b_funding_usdt,
                   f.observed_at AS f_observed_at, f.leverage AS f_leverage, f.margin_type AS f_margin_type,
                   f.liquidation_price AS f_liquidation_price, f.mark_price AS f_mark_price,
                   f.isolated_margin AS f_isolated_margin, f.maint_margin AS f_maint_margin,
                   f.entry_commission_usdt AS f_entry_commission_usdt, f.funding_usdt AS f_funding_usdt
            FROM account_pnl_observation o
            LEFT JOIN account_pnl_observation_breakdown b
                   ON b.episode_id = o.episode_id AND b.observed_at = o.observed_at
            LEFT JOIN account_foreign_leg_observation f
                   ON f.episode_id = o.episode_id AND f.observed_at = o.observed_at
            WHERE o.episode_id = ? AND o.kind = 'HOLDING'
            ORDER BY o.observed_at DESC
            LIMIT 1
        """.trimIndent()

        val LATEST_FLAT_SQL = """
            SELECT $OBSERVATION_COLUMNS
            FROM account_pnl_observation o
            WHERE o.kind = 'FLAT'
            ORDER BY o.observed_at DESC, o.id DESC
            LIMIT 1
        """.trimIndent()

        /** `from` 기준 버킷(`TIMESTAMPDIFF(SECOND) DIV bucket`)마다 마지막 관측 한 점 (design D2). MySQL 8 윈도 함수. */
        val SERIES_SQL = """
            SELECT observed_at, net_krw, net_percent, premium_gap_percent_point
            FROM (
                SELECT o.observed_at, o.net_krw, o.net_percent, o.premium_gap_percent_point,
                       ROW_NUMBER() OVER (
                           PARTITION BY TIMESTAMPDIFF(SECOND, ?, o.observed_at) DIV ?
                           ORDER BY o.observed_at DESC
                       ) AS rn
                FROM account_pnl_observation o
                WHERE o.episode_id = ? AND o.kind = 'HOLDING' AND o.observed_at >= ? AND o.observed_at < ?
            ) bucketed
            WHERE rn = 1
            ORDER BY observed_at
        """.trimIndent()
    }
}
