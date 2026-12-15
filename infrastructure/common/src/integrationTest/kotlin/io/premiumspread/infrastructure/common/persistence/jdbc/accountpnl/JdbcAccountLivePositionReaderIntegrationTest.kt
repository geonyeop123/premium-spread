package io.premiumspread.infrastructure.common.persistence.jdbc.accountpnl

import io.premiumspread.domain.accountpnl.AccountCash
import io.premiumspread.domain.accountpnl.AccountHedgePosition
import io.premiumspread.domain.accountpnl.AccountNetPnl
import io.premiumspread.domain.accountpnl.AccountPnlLatest
import io.premiumspread.domain.accountpnl.ForeignLeg
import io.premiumspread.domain.accountpnl.ForeignLegObservation
import io.premiumspread.domain.accountpnl.ForeignPerpAccountSnapshot
import io.premiumspread.domain.accountpnl.ForeignPerpMarginType
import io.premiumspread.domain.accountpnl.ForeignPerpPositionSource
import io.premiumspread.domain.accountpnl.KoreaLeg
import io.premiumspread.domain.accountpnl.KoreaLegObservation
import io.premiumspread.domain.accountpnl.KoreaSpotAccountSnapshot
import io.premiumspread.domain.accountpnl.LedgerState
import io.premiumspread.domain.accountpnl.LegObservations
import io.premiumspread.domain.accountpnl.MarketQuote
import io.premiumspread.domain.accountpnl.PerpSide
import io.premiumspread.domain.accountpnl.PositionEventType
import io.premiumspread.domain.accountpnl.PositionHistoryRound
import io.premiumspread.domain.accountpnl.PositionLegs
import io.premiumspread.domain.accountpnl.PositionObservationBreakdown
import io.premiumspread.domain.accountpnl.PositionObservationKind
import io.premiumspread.domain.accountpnl.PriceLevel
import io.premiumspread.infrastructure.common.support.LatestSchemaFixture
import io.premiumspread.infrastructure.common.support.SharedMySqlContainer
import io.premiumspread.infrastructure.common.support.TestDatabase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.DriverManagerDataSource
import java.math.BigDecimal
import java.math.RoundingMode
import java.sql.Timestamp
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/**
 * #198 dod AC9 — 열린 포지션 조회 원재료를 한 스냅샷으로 조합하고, 시계열은 `[from,to)` 버킷마다 마지막 한 점이다.
 * 관측·분해·레그·사건은 실 [JdbcAccountPositionHistoryStore] 로 남기고 monitor state·latest 만 직접 넣는다.
 */
@Tag("integration")
class JdbcAccountLivePositionReaderIntegrationTest {

    private lateinit var jdbcTemplate: JdbcTemplate
    private lateinit var history: JdbcAccountPositionHistoryStore
    private lateinit var latestStore: JdbcAccountPnlLatestStore
    private lateinit var reader: JdbcAccountLivePositionReader

    @BeforeEach
    fun setUp() {
        latestSchema.reset()
        val dataSource = DriverManagerDataSource(mysql.utcJdbcUrl, mysql.username, mysql.password)
        val transactionManager = DataSourceTransactionManager(dataSource)
        jdbcTemplate = JdbcTemplate(dataSource)
        val clock = Clock.fixed(NOW, ZoneOffset.UTC)
        history = JdbcAccountPositionHistoryStore(jdbcTemplate, transactionManager, clock)
        latestStore = JdbcAccountPnlLatestStore(jdbcTemplate, clock)
        reader = JdbcAccountLivePositionReader(jdbcTemplate, transactionManager)
    }

    @Test
    fun `보유 중이면 열린 건의 최신 HOLDING 관측과 같은 키의 분해 레그 사건 monitor state 현금을 한 스냅샷으로 준다`() {
        history.record(round("0.2", "-0.2", minute(1), LEGS))
        history.record(round("0.4", "-0.4", minute(2), LEGS))
        val latestPnl = pnl("0.4", "-0.4", minute(2))
        insertMonitorState(guardEpisodeId = episodeId(), unhedgedRounds = 0, hedgeBrokenSent = false, liquidationLevel = 50)
        latestStore.record(AccountPnlLatest.computed(latestPnl))

        val snapshot = reader.live()

        assertThat(snapshot.openEpisode!!.id).isEqualTo(episodeId())
        assertThat(snapshot.openEpisode!!.openedAt).isEqualTo(minute(1))
        val observation = snapshot.holding!!
        assertThat(observation.kind).isEqualTo(PositionObservationKind.HOLDING)
        assertThat(observation.observedAt).isEqualTo(minute(2))
        assertThat(observation.netKrw).isEqualByComparingTo(latestPnl.netKrw.setScale(0, RoundingMode.HALF_UP))
        val expected = PositionObservationBreakdown.of(latestPnl)
        assertThat(snapshot.breakdown!!.koreaQuantity).isEqualByComparingTo("0.4")
        assertThat(snapshot.breakdown!!.koreaPnlKrw).isEqualByComparingTo(expected.koreaPnlKrw.setScale(4, RoundingMode.HALF_UP))
        assertThat(snapshot.breakdown!!.foreignExitFeeUsdt)
            .isEqualByComparingTo(expected.foreignExitFeeUsdt.setScale(8, RoundingMode.HALF_UP))
        assertThat(snapshot.foreignLeg!!.leverage).isEqualTo(3)
        assertThat(snapshot.foreignLeg!!.marginType).isEqualTo(ForeignPerpMarginType.ISOLATED)
        assertThat(snapshot.foreignLeg!!.liquidationPrice).isEqualByComparingTo("112345.12345678")
        assertThat(snapshot.events.map { it.seq }).containsExactly(1, 2)
        assertThat(snapshot.events.map { it.event.type }).containsExactly(PositionEventType.OPENED, PositionEventType.INCREASED)
        assertThat(snapshot.events.last().event.legs.korea.quantity).isEqualByComparingTo("0.4")
        assertThat(snapshot.events.last().event.hedged).isTrue()
        assertThat(snapshot.guard!!.episodeId).isEqualTo(episodeId())
        assertThat(snapshot.liquidation!!.side).isEqualTo(PerpSide.SHORT)
        assertThat(snapshot.liquidation!!.entryPrice).isEqualByComparingTo("83549.4")
        assertThat(snapshot.liquidation!!.level).isEqualTo(50)
        assertThat(snapshot.latest!!.cash.bithumbKrwBalance).isEqualByComparingTo("122986")
        assertThat(snapshot.reentry).isNull()
        assertThat(snapshot.lastClosed).isNull()
    }

    @Test
    fun `live 는 한 읽기 스냅샷이라 첫 SELECT 뒤 다른 커넥션이 커밋한 회차를 섞지 않는다`() {
        history.record(round("0.2", "-0.2", minute(1), LEGS))
        val dataSource = DriverManagerDataSource(mysql.utcJdbcUrl, mysql.username, mysql.password)
        // 열린 건 SELECT 직후, 같은 트랜잭션의 다음 SELECT 전에 다른 커넥션(auto-commit)이 다음 회차를 커밋한다.
        val interleaving = object : JdbcTemplate(dataSource) {
            private var fired = false

            override fun <T : Any?> query(sql: String, rowMapper: RowMapper<T>): List<T> {
                val rows = super.query(sql, rowMapper)
                if (!fired && sql.contains("status = 'OPEN'")) {
                    fired = true
                    history.record(round("0.4", "-0.4", minute(2), LEGS))
                }
                return rows
            }
        }
        val snapshotReader = JdbcAccountLivePositionReader(interleaving, DataSourceTransactionManager(dataSource))

        val snapshot = snapshotReader.live()

        assertThat(snapshot.holding!!.observedAt).isEqualTo(minute(1))
        assertThat(snapshot.breakdown!!.koreaQuantity).isEqualByComparingTo("0.2")
        assertThat(snapshot.events).hasSize(1)
        assertThat(reader.live().holding!!.observedAt).isEqualTo(minute(2)) // 커밋은 실제로 됐다
    }

    @Test
    fun `분해 행과 레그 행이 없는 HOLDING 관측은 breakdown 과 foreignLeg 가 null 이다`() {
        history.record(round("0.2", "-0.2", minute(1), LegObservations.NONE))
        jdbcTemplate.update("DELETE FROM account_pnl_observation_breakdown") // V34 이전 관측

        val snapshot = reader.live()

        assertThat(snapshot.holding).isNotNull()
        assertThat(snapshot.breakdown).isNull()
        assertThat(snapshot.foreignLeg).isNull()
        assertThat(snapshot.guard).isNull()
        assertThat(snapshot.liquidation).isNull()
        assertThat(snapshot.latest).isNull()
    }

    @Test
    fun `열린 건에 HOLDING 관측이 아직 없으면 holding 은 null 이고 사건은 준다`() {
        history.record(round("0.2", "-0.2", minute(1), LEGS, withPnl = false))

        val snapshot = reader.live()

        assertThat(snapshot.openEpisode).isNotNull()
        assertThat(snapshot.holding).isNull()
        assertThat(snapshot.events).hasSize(1)
    }

    @Test
    fun `열린 건이 없으면 최신 FLAT 관측과 closed_at 이 가장 늦은 CLOSED 건을 장부 열로 준다`() {
        history.record(round("0.2", "-0.2", minute(1), LEGS))
        history.record(emptyRound(minute(2)))
        history.record(round("0.3", "-0.3", minute(3), LEGS))
        history.record(emptyRound(minute(4)))
        history.record(emptyRound(minute(5)))
        val lastId = jdbcTemplate.queryForObject("SELECT MAX(id) FROM account_position_episode", Long::class.java)!!
        jdbcTemplate.update(
            "UPDATE account_position_episode SET korea_settlement = 'CONFIRMED', foreign_settlement = 'CONFIRMED', " +
                "settled_seq = 2, settled_at = ?, korea_realized_krw = -512300.4, foreign_realized_pnl_usdt = 725.6, " +
                "foreign_commission_usdt = 40.1, foreign_funding_usdt = -3.5, fx_rate = 1328.3, fx_observed_at = ?, " +
                "total_realized_krw = 393383 WHERE id = ?",
            Timestamp.from(minute(4)),
            Timestamp.from(minute(4)),
            lastId,
        )
        latestStore.record(AccountPnlLatest.noPosition(minute(5), AccountCash(BigDecimal("122986"), null, null)))

        val snapshot = reader.live()

        assertThat(snapshot.openEpisode).isNull()
        assertThat(snapshot.holding).isNull()
        assertThat(snapshot.events).isEmpty()
        assertThat(snapshot.reentry!!.kind).isEqualTo(PositionObservationKind.FLAT)
        assertThat(snapshot.reentry!!.observedAt).isEqualTo(minute(5))
        val closed = snapshot.lastClosed!!
        assertThat(closed.id).isEqualTo(lastId)
        assertThat(closed.closedAt).isEqualTo(minute(4))
        assertThat(closed.ledgerState).isEqualTo(LedgerState.CONFIRMED)
        assertThat(closed.totalRealizedKrw).isEqualByComparingTo("393383")
        assertThat(closed.koreaRealizedKrw).isEqualByComparingTo("-512300.4")
        assertThat(snapshot.latest!!.position).isFalse()
    }

    @Test
    fun `시계열은 열린 건의 HOLDING 관측만 from 이상 to 미만에서 버킷마다 마지막 한 점을 시각 순으로 준다`() {
        (1L..7L).forEach { history.record(round("0.2", "-0.2", minute(it), LegObservations.NONE)) }
        val episode = episodeId()

        // from = 1분, 버킷 120초 → [1,3) [3,5) [5,7) 의 마지막: 2분, 4분, 6분. to = 7분은 제외
        val points = reader.series(episode, minute(1), minute(7), 120)

        assertThat(points.map { it.observedAt }).containsExactly(minute(2), minute(4), minute(6))
        assertThat(points).allSatisfy { assertThat(it.netKrw).isNotNull() }
        assertThat(reader.series(episode, minute(1), minute(1), 60)).isEmpty()
        assertThat(reader.series(episode + 1, minute(1), minute(9), 60)).isEmpty()
    }

    @Test
    fun `시계열은 다른 건의 관측과 FLAT 관측을 섞지 않는다`() {
        history.record(round("0.2", "-0.2", minute(1), LegObservations.NONE))
        history.record(emptyRound(minute(2))) // FLAT 관측(닫힌 건)
        val closedEpisode = episodeId()
        history.record(round("0.3", "-0.3", minute(3), LegObservations.NONE))
        val openEpisode = episodeId()

        assertThat(reader.series(closedEpisode, minute(0), minute(10), 60).map { it.observedAt }).containsExactly(minute(1))
        assertThat(reader.series(openEpisode, minute(0), minute(10), 60).map { it.observedAt }).containsExactly(minute(3))
    }

    private fun insertMonitorState(guardEpisodeId: Long, unhedgedRounds: Int, hedgeBrokenSent: Boolean, liquidationLevel: Int) {
        jdbcTemplate.update(
            """
            INSERT INTO account_pnl_monitor_state (id, in_episode, outage_notified, version, updated_at,
                liquidation_side, liquidation_entry_price, liquidation_level,
                guard_episode_id, unhedged_rounds, hedge_broken_sent)
            VALUES (1, TRUE, FALSE, 1, ?, 'SHORT', '83549.4', ?, ?, ?, ?)
            """.trimIndent(),
            Timestamp.from(NOW),
            liquidationLevel,
            guardEpisodeId,
            unhedgedRounds,
            hedgeBrokenSent,
        )
    }

    private fun episodeId(): Long =
        jdbcTemplate.queryForObject("SELECT MAX(id) FROM account_position_episode", Long::class.java)!!

    private fun round(
        koreaQuantity: String,
        foreignSigned: String,
        at: Instant,
        legs: LegObservations,
        withPnl: Boolean = true,
    ) = PositionHistoryRound(
        PositionLegs(
            KoreaLeg.of(BigDecimal(koreaQuantity), BigDecimal(KOREA_PRICE)),
            ForeignLeg.of(BigDecimal(foreignSigned), BigDecimal(FOREIGN_PRICE)),
        ),
        ForeignPerpPositionSource.EXCHANGE_API,
        if (withPnl) pnl(koreaQuantity, foreignSigned, at) else null,
        MARKET,
        at,
        legs,
    )

    private fun emptyRound(at: Instant) = PositionHistoryRound(
        PositionLegs(KoreaLeg.EMPTY, ForeignLeg.FLAT),
        ForeignPerpPositionSource.EXCHANGE_API,
        null,
        MARKET,
        at,
    )

    private fun pnl(koreaQuantity: String, foreignSigned: String, at: Instant): AccountNetPnl {
        val korea = KoreaSpotAccountSnapshot(
            quantity = BigDecimal(koreaQuantity),
            averageBuyPrice = BigDecimal(KOREA_PRICE),
            averageBuyPriceModified = false,
            entryFeeKrw = BigDecimal("12000"),
            sellFeeRate = BigDecimal("0.0004"),
            bidLevels = KOREA_BIDS,
            lastPrice = BigDecimal("109575000"),
            bidObservedAt = at,
            krwBalance = BigDecimal("122986"),
        )
        val foreign = ForeignPerpAccountSnapshot(
            signedQuantity = BigDecimal(foreignSigned),
            entryPrice = BigDecimal(FOREIGN_PRICE),
            entryCommissionUsdt = BigDecimal("8.9"),
            fundingUsdt = BigDecimal("3.2"),
            takerFeeRate = BigDecimal("0.0005"),
            askLevels = FOREIGN_ASKS,
            lastPrice = BigDecimal("81577"),
            askObservedAt = at,
        )
        return AccountNetPnl.calculate(AccountHedgePosition(korea, foreign), FX, at, at)
    }

    private fun minute(n: Long): Instant = BASE.plusSeconds(60 * n)

    companion object {
        private val NOW = Instant.parse("2026-11-10T00:30:00Z")
        private val BASE = Instant.parse("2026-11-10T00:00:00Z")
        private const val KOREA_PRICE = "113016278"
        private const val FOREIGN_PRICE = "83549.4"
        private val FX = BigDecimal("1328.5")
        private val KOREA_BIDS = listOf(PriceLevel(BigDecimal("109500000"), BigDecimal("10.0")))
        private val FOREIGN_ASKS = listOf(PriceLevel(BigDecimal("81580"), BigDecimal("50.0")))
        private val MARKET = MarketQuote(KOREA_BIDS, FOREIGN_ASKS, FX)
        private val LEGS = LegObservations(
            korea = KoreaLegObservation(BigDecimal("12000")),
            foreign = ForeignLegObservation(
                leverage = 3,
                marginType = ForeignPerpMarginType.ISOLATED,
                liquidationPrice = BigDecimal("112345.12345678"),
                markPrice = BigDecimal("83550.1"),
                isolatedMargin = BigDecimal("5570.25"),
                maintMargin = BigDecimal("66.84"),
                entryCommissionUsdt = BigDecimal("8.9"),
                fundingUsdt = BigDecimal("3.2"),
            ),
        )

        val mysql: TestDatabase = SharedMySqlContainer.database("premiumspread_account_live_position_reader")
        private val latestSchema = LatestSchemaFixture(mysql)
    }
}
