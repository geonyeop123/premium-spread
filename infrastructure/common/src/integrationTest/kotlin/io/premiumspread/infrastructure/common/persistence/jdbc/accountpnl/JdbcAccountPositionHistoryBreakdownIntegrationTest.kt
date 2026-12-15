package io.premiumspread.infrastructure.common.persistence.jdbc.accountpnl

import io.premiumspread.domain.accountpnl.AccountHedgePosition
import io.premiumspread.domain.accountpnl.AccountNetPnl
import io.premiumspread.domain.accountpnl.ForeignLeg
import io.premiumspread.domain.accountpnl.ForeignPerpAccountSnapshot
import io.premiumspread.domain.accountpnl.ForeignPerpPositionSource
import io.premiumspread.domain.accountpnl.KoreaLeg
import io.premiumspread.domain.accountpnl.KoreaSpotAccountSnapshot
import io.premiumspread.domain.accountpnl.MarketQuote
import io.premiumspread.domain.accountpnl.PositionHistoryRound
import io.premiumspread.domain.accountpnl.PositionLegs
import io.premiumspread.domain.accountpnl.PositionObservationBreakdown
import io.premiumspread.domain.accountpnl.PriceLevel
import io.premiumspread.infrastructure.common.support.LatestSchemaFixture
import io.premiumspread.infrastructure.common.support.SharedMySqlContainer
import io.premiumspread.infrastructure.common.support.TestDatabase
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.dao.DataAccessResourceFailureException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.DriverManagerDataSource
import java.math.BigDecimal
import java.math.RoundingMode
import java.sql.Timestamp
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import javax.sql.DataSource

/**
 * #198 dod AC7 — HOLDING 회차의 손익 분해 행(V34)이 관측과 같은 트랜잭션·같은 키로 저장된다.
 *
 * 평단·진입가는 소수 자리가 열 scale 을 넘게 잡아 DB 반올림(HALF_UP)까지 round-trip 으로 확인한다.
 */
@Tag("integration")
class JdbcAccountPositionHistoryBreakdownIntegrationTest {

    private lateinit var dataSource: DataSource
    private lateinit var transactionManager: DataSourceTransactionManager
    private lateinit var jdbcTemplate: JdbcTemplate
    private lateinit var store: JdbcAccountPositionHistoryStore

    @BeforeEach
    fun setUp() {
        latestSchema.reset()
        dataSource = DriverManagerDataSource(mysql.utcJdbcUrl, mysql.username, mysql.password)
        transactionManager = DataSourceTransactionManager(dataSource)
        jdbcTemplate = JdbcTemplate(dataSource)
        store = newStore(jdbcTemplate)
    }

    private fun newStore(template: JdbcTemplate) =
        JdbcAccountPositionHistoryStore(template, transactionManager, Clock.fixed(NOW, ZoneOffset.UTC))

    @Test
    fun `HOLDING 회차는 관측과 같은 키로 breakdown 1행을 쓰고 값은 도메인 분해를 열 scale 로 반올림한 값이다`() {
        val pnl = pnl(minute(1))
        store.record(hedgedRound(pnl, minute(1)))

        val observation = jdbcTemplate.queryForMap("SELECT episode_id, observed_at FROM account_pnl_observation")
        val row = breakdowns().single()
        assertThat(row["episode_id"]).isEqualTo(observation["episode_id"])
        assertThat(instant(row["observed_at"])).isEqualTo(minute(1))

        val expected = PositionObservationBreakdown.of(pnl)
        assertDecimal(row, "korea_quantity", expected.koreaQuantity, 8)
        assertDecimal(row, "korea_average_price", expected.koreaAveragePrice, 8)
        assertDecimal(row, "foreign_quantity", expected.foreignQuantity, 8)
        assertDecimal(row, "foreign_entry_price", expected.foreignEntryPrice, 8)
        assertDecimal(row, "korea_pnl_krw", expected.koreaPnlKrw, 4)
        assertDecimal(row, "foreign_pnl_usdt", expected.foreignPnlUsdt, 8)
        assertDecimal(row, "korea_entry_fee_krw", expected.koreaEntryFeeKrw!!, 4)
        assertDecimal(row, "foreign_entry_fee_usdt", expected.foreignEntryFeeUsdt!!, 8)
        assertDecimal(row, "korea_exit_fee_krw", expected.koreaExitFeeKrw, 4)
        assertDecimal(row, "foreign_exit_fee_usdt", expected.foreignExitFeeUsdt, 8)
        assertDecimal(row, "funding_usdt", expected.fundingUsdt!!, 8)
        // 열 scale 을 넘는 입력이라 실제로 반올림이 일어났다
        assertThat(expected.koreaAveragePrice.scale()).isGreaterThan(8)
    }

    @Test
    fun `미확보 진입 수수료와 펀딩은 NULL 로 저장된다`() {
        store.record(hedgedRound(pnl(minute(1), koreaEntryFee = null, foreignEntryFee = null, funding = null), minute(1)))

        val row = breakdowns().single()
        assertThat(row["korea_entry_fee_krw"]).isNull()
        assertThat(row["foreign_entry_fee_usdt"]).isNull()
        assertThat(row["funding_usdt"]).isNull()
        assertThat(row["korea_exit_fee_krw"]).isNotNull()
    }

    @Test
    fun `FLAT 회차와 pnl 없는 회차에는 breakdown 행이 없다`() {
        store.record(hedgedRound(pnl(minute(1)), minute(1)))
        store.record(round(EMPTY_LEGS, null, minute(2))) // 정리 → FLAT 관측
        store.record(round(EMPTY_LEGS, null, minute(3))) // FLAT 관측
        store.record(round(LEGS, null, minute(4))) // 다시 열렸지만 pnl 없음 → 관측 0행

        assertThat(jdbcTemplate.queryForList("SELECT kind FROM account_pnl_observation ORDER BY observed_at", String::class.java))
            .containsExactly("HOLDING", "FLAT", "FLAT")
        assertThat(breakdowns().map { instant(it["observed_at"]) }).containsExactly(minute(1))
    }

    @Test
    fun `같은 회차를 다시 기록해도 breakdown 행은 늘지 않는다`() {
        val same = hedgedRound(pnl(minute(1)), minute(1))
        store.record(same)
        newStore(jdbcTemplate).record(same)

        assertThat(breakdowns()).hasSize(1)
    }

    @Test
    fun `breakdown INSERT 가 실패하면 같은 회차의 관측 건 사건도 롤백된다`() {
        val failingStore = newStore(BreakdownFailingJdbcTemplate(dataSource))

        assertThatThrownBy { failingStore.record(hedgedRound(pnl(minute(1)), minute(1))) }
            .isInstanceOf(DataAccessResourceFailureException::class.java)
        assertThat(count("account_position_episode")).isZero()
        assertThat(count("account_position_event")).isZero()
        assertThat(count("account_pnl_observation")).isZero()
        assertThat(count("account_pnl_observation_breakdown")).isZero()

        store.record(hedgedRound(pnl(minute(2)), minute(2)))

        assertThat(count("account_pnl_observation")).isEqualTo(1)
        assertThat(count("account_pnl_observation_breakdown")).isEqualTo(1)
    }

    /** breakdown INSERT 만 실패시키는 위임 래퍼. 같은 DataSource 라 트랜잭션 연결을 공유한다. */
    private class BreakdownFailingJdbcTemplate(dataSource: DataSource) : JdbcTemplate(dataSource) {
        override fun update(sql: String, vararg args: Any?): Int {
            if (sql.contains("INSERT INTO account_pnl_observation_breakdown")) {
                throw DataAccessResourceFailureException("injected breakdown failure")
            }
            return super.update(sql, *args)
        }
    }

    private fun assertDecimal(row: Map<String, Any?>, column: String, domain: BigDecimal, scale: Int) {
        assertThat(row[column] as BigDecimal).describedAs(column)
            .isEqualByComparingTo(domain.setScale(scale, RoundingMode.HALF_UP))
    }

    private fun hedgedRound(pnl: AccountNetPnl, at: Instant) = round(LEGS, pnl, at)

    private fun round(legs: PositionLegs, pnl: AccountNetPnl?, at: Instant) =
        PositionHistoryRound(legs, ForeignPerpPositionSource.EXCHANGE_API, pnl, MARKET, at)

    private fun pnl(
        at: Instant,
        koreaEntryFee: BigDecimal? = BigDecimal("12000.123456"),
        foreignEntryFee: BigDecimal? = BigDecimal("8.123456789"),
        funding: BigDecimal? = BigDecimal("-1.2345678912"),
    ): AccountNetPnl {
        val korea = KoreaSpotAccountSnapshot(
            BigDecimal(KOREA_QTY),
            BigDecimal(KOREA_PRICE),
            false,
            koreaEntryFee,
            BigDecimal("0.0004"),
            KOREA_BIDS,
            BigDecimal("109575000"),
            at,
        )
        val foreign = ForeignPerpAccountSnapshot(
            BigDecimal("-$FOREIGN_QTY"),
            BigDecimal(FOREIGN_PRICE),
            foreignEntryFee,
            funding,
            BigDecimal("0.0005"),
            FOREIGN_ASKS,
            BigDecimal("81577"),
            at,
        )
        return AccountNetPnl.calculate(AccountHedgePosition(korea, foreign), FX, at, at)
    }

    private fun breakdowns() =
        jdbcTemplate.queryForList("SELECT * FROM account_pnl_observation_breakdown ORDER BY episode_id, observed_at")

    private fun count(table: String): Int = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM $table", Int::class.java)!!

    private fun instant(value: Any?): Instant = when (value) {
        is Timestamp -> value.toInstant()
        is java.time.LocalDateTime -> value.toInstant(ZoneOffset.UTC)
        else -> error("not a timestamp: ${value?.javaClass}")
    }

    private fun minute(n: Long): Instant = BASE.plusSeconds(60 * n)

    companion object {
        private val NOW = Instant.parse("2026-11-10T00:30:00Z")
        private val BASE = Instant.parse("2026-11-10T00:00:00Z")
        private const val KOREA_QTY = "0.26612345"
        private const val FOREIGN_QTY = "0.266"
        private const val KOREA_PRICE = "113016278.123456789012"
        private const val FOREIGN_PRICE = "83549.428536842105263"
        private val FX = BigDecimal("1328.5")
        private val LEGS = PositionLegs(
            KoreaLeg.of(BigDecimal(KOREA_QTY), BigDecimal(KOREA_PRICE)),
            ForeignLeg.of(BigDecimal("-$FOREIGN_QTY"), BigDecimal(FOREIGN_PRICE)),
        )
        private val EMPTY_LEGS = PositionLegs(KoreaLeg.EMPTY, ForeignLeg.FLAT)
        private val KOREA_BIDS = listOf(PriceLevel(BigDecimal("109500000"), BigDecimal("10.0")))
        private val FOREIGN_ASKS = listOf(PriceLevel(BigDecimal("81580"), BigDecimal("50.0")))
        private val MARKET = MarketQuote(KOREA_BIDS, FOREIGN_ASKS, FX)

        val mysql: TestDatabase = SharedMySqlContainer.database("premiumspread_account_pnl_breakdown_store")
        private val latestSchema = LatestSchemaFixture(mysql)
    }
}
