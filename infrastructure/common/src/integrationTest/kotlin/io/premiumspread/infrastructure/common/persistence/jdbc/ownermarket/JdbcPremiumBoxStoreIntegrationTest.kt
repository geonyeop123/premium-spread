package io.premiumspread.infrastructure.common.persistence.jdbc.ownermarket

import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.ownermarket.BoxLevel
import io.premiumspread.domain.ownermarket.PremiumBox
import io.premiumspread.domain.ticker.Exchange
import io.premiumspread.domain.ticker.Symbol
import io.premiumspread.infrastructure.common.support.LatestSchemaFixture
import io.premiumspread.infrastructure.common.support.SharedMySqlContainer
import io.premiumspread.infrastructure.common.support.TestDatabase
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.jdbc.UncategorizedSQLException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import java.math.BigDecimal
import java.sql.Date
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@Tag("integration")
class JdbcPremiumBoxStoreIntegrationTest {

    private lateinit var jdbcTemplate: JdbcTemplate
    private lateinit var store: JdbcPremiumBoxStore

    @BeforeEach
    fun setUp() {
        latestSchema.reset()
        jdbcTemplate = JdbcTemplate(DriverManagerDataSource(jdbcUrl, mysql.username, mysql.password))
        store = JdbcPremiumBoxStore(jdbcTemplate)
    }

    @Test
    fun `second save of same pair and date returns false and keeps first row`() {
        val first = box()
        val second = box(high = BigDecimal("9.0000"), computedAt = Instant.parse("2026-11-01T00:30:00Z"))

        assertThat(store.saveIfAbsent(first)).isTrue()
        assertThat(store.saveIfAbsent(second)).isFalse()

        assertThat(rowCount()).isEqualTo(1)
        val stored = store.find(PAIR, DAY)!!
        assertThat(stored.high).isEqualByComparingTo(first.high)
        assertThat(stored.computedAt).isEqualTo(first.computedAt)
    }

    @Test
    fun `concurrent saves leave exactly one row`() {
        val executor = Executors.newFixedThreadPool(2)
        try {
            val ready = CountDownLatch(2)
            val go = CountDownLatch(1)
            val futures = (1..2).map { n ->
                executor.submit<Boolean> {
                    ready.countDown()
                    go.await()
                    store.saveIfAbsent(box(computedAt = COMPUTED_AT.plusSeconds(n.toLong())))
                }
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue()
            go.countDown()
            val results = futures.map { it.get(30, TimeUnit.SECONDS) }

            assertThat(results.count { it }).isEqualTo(1)
            assertThat(results.count { !it }).isEqualTo(1)
            assertThat(rowCount()).isEqualTo(1)
        } finally {
            executor.shutdownNow()
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
        }
    }

    @Test
    fun `find with another market pair returns null`() {
        store.saveIfAbsent(box())

        val other = MarketPair(Symbol("BTC"), Exchange.UPBIT, Exchange.BINANCE)
        assertThat(store.find(other, DAY)).isNull()
        assertThat(store.find(PAIR, DAY.plusDays(1))).isNull()
        assertThat(store.find(PAIR, DAY)).isNotNull()
    }

    @Test
    fun `rejects value order violation`() {
        // low(2.0) > entry_value(1.0)
        assertCheckViolation("ck_premium_box_baseline_value") { insertRaw(entryValue = "1.000000", low = "2.0000") }
        assertThat(rowCount()).isZero()
    }

    @Test
    fun `rejects percentile order violation`() {
        // entry_percentile(0.500) >= mid_percentile(0.500)
        assertCheckViolation("ck_premium_box_baseline_percentile") { insertRaw(entryPercentile = "0.500") }
        assertThat(rowCount()).isZero()
    }

    @Test
    fun `round trips all columns`() {
        // 입력 0.3000 은 DECIMAL(4,3) 에 저장되므로 읽을 때 scale 3(0.300)으로 돌아온다. 값은 같고 scale 만 정규화된다.
        val original = box(
            entry = BoxLevel(BigDecimal("0.3000"), BigDecimal("1.234567")),
            mid = BoxLevel(BigDecimal("0.5000"), BigDecimal("2.345678")),
            exit = BoxLevel(BigDecimal("0.8000"), BigDecimal("3.456789")),
            high = BigDecimal("5.1234"),
            low = BigDecimal("-1.5000"),
        )
        assertThat(store.saveIfAbsent(original)).isTrue()

        val loaded = store.find(PAIR, DAY)!!

        assertThat(loaded.pair).isEqualTo(PAIR)
        assertThat(loaded.boxDate).isEqualTo(DAY)
        assertThat(loaded.windowFrom).isEqualTo(original.windowFrom)
        assertThat(loaded.windowTo).isEqualTo(original.windowTo)
        assertThat(loaded.computedAt).isEqualTo(COMPUTED_AT)
        assertThat(loaded.sampleCount).isEqualTo(original.sampleCount)
        assertThat(loaded.expectedCount).isEqualTo(original.expectedCount)
        assertThat(loaded.entry.percentile.scale()).isEqualTo(3)
        assertThat(loaded.entry.percentile).isEqualByComparingTo(BigDecimal("0.3"))
        assertThat(loaded.mid.percentile).isEqualByComparingTo(BigDecimal("0.5"))
        assertThat(loaded.exit.percentile).isEqualByComparingTo(BigDecimal("0.8"))
        assertThat(loaded.entry.value).isEqualTo(BigDecimal("1.234567"))
        assertThat(loaded.mid.value).isEqualTo(BigDecimal("2.345678"))
        assertThat(loaded.exit.value).isEqualTo(BigDecimal("3.456789"))
        assertThat(loaded.high).isEqualTo(BigDecimal("5.1234"))
        assertThat(loaded.low).isEqualTo(BigDecimal("-1.5000"))
    }

    @Test
    fun `findRange returns rows in from-inclusive to-exclusive ascending order and excludes other pair`() {
        val d1 = DAY
        val d2 = DAY.plusDays(1)
        val d3 = DAY.plusDays(2)
        val d4 = DAY.plusDays(3)
        val other = MarketPair(Symbol("BTC"), Exchange.UPBIT, Exchange.BINANCE)
        listOf(d3, d1, d4, d2).forEach { store.saveIfAbsent(box(boxDate = it)) }
        store.saveIfAbsent(box(boxDate = d2, pair = other))

        val found = store.findRange(PAIR, d1, d4)

        assertThat(found.map { it.boxDate }).containsExactly(d1, d2, d3)
        assertThat(found).allSatisfy { assertThat(it.pair).isEqualTo(PAIR) }
    }

    @Test
    fun `findRange throws when any row in range is corrupt`() {
        store.saveIfAbsent(box(boxDate = DAY))
        jdbcTemplate.execute("ALTER TABLE premium_box_baseline ALTER CHECK ck_premium_box_baseline_value NOT ENFORCED")
        try {
            // low(2.0) > entry_value(1.0) — 도메인 불변식 위반 행
            insertRaw(boxDate = DAY.plusDays(1), entryValue = "1.000000", low = "2.0000")

            assertThatThrownBy { store.findRange(PAIR, DAY, DAY.plusDays(2)) }
                .isInstanceOf(IllegalArgumentException::class.java)
        } finally {
            // LatestSchemaFixture 지문은 ENFORCED 여부를 보지 않으므로 다음 테스트를 위해 직접 복원한다.
            jdbcTemplate.update("DELETE FROM premium_box_baseline")
            jdbcTemplate.execute("ALTER TABLE premium_box_baseline ALTER CHECK ck_premium_box_baseline_value ENFORCED")
        }
    }

    @Test
    fun `lowercase symbol row fails find and findRange`() {
        val d1 = DAY
        val d2 = DAY.plusDays(1)
        val d3 = DAY.plusDays(2)
        store.saveIfAbsent(box(boxDate = d1))
        insertRaw(symbol = "btc", boxDate = d2)
        store.saveIfAbsent(box(boxDate = d3))

        assertThatThrownBy { store.findRange(PAIR, d1, DAY.plusDays(3)) }
            .isInstanceOf(IllegalStateException::class.java)
        assertThatThrownBy { store.find(PAIR, d2) }
            .isInstanceOf(IllegalStateException::class.java)
    }

    @Test
    fun `findRange with from after to throws`() {
        assertThatThrownBy { store.findRange(PAIR, DAY.plusDays(1), DAY) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `findRange with equal bounds returns empty`() {
        store.saveIfAbsent(box())

        assertThat(store.findRange(PAIR, DAY, DAY)).isEmpty()
    }

    private fun box(
        entry: BoxLevel = BoxLevel(BigDecimal("0.3000"), BigDecimal("1.000000")),
        mid: BoxLevel = BoxLevel(BigDecimal("0.5000"), BigDecimal("2.000000")),
        exit: BoxLevel = BoxLevel(BigDecimal("0.8000"), BigDecimal("3.000000")),
        high: BigDecimal = BigDecimal("4.0000"),
        low: BigDecimal = BigDecimal("0.5000"),
        computedAt: Instant = COMPUTED_AT,
        boxDate: LocalDate = DAY,
        pair: MarketPair = PAIR,
    ) = PremiumBox(
        pair = pair,
        boxDate = boxDate,
        windowFrom = WINDOW_FROM,
        windowTo = WINDOW_TO,
        entry = entry,
        mid = mid,
        exit = exit,
        high = high,
        low = low,
        sampleCount = 40000,
        expectedCount = 43200,
        computedAt = computedAt,
    )

    private fun insertRaw(
        entryPercentile: String = "0.300",
        entryValue: String = "1.000000",
        low: String = "0.5000",
        symbol: String = "BTC",
        boxDate: LocalDate = DAY,
    ) {
        jdbcTemplate.update(
            "INSERT INTO premium_box_baseline (korea_exchange, foreign_exchange, symbol, box_date, window_from, window_to, " +
                "entry_percentile, entry_value, mid_percentile, mid_value, exit_percentile, exit_value, high, low, " +
                "sample_count, expected_count, computed_at) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0.500, 2.000000, 0.800, 3.000000, 4.0000, ?, 40000, 43200, ?)",
            "BITHUMB",
            "BINANCE",
            symbol,
            Date.valueOf(boxDate),
            Timestamp.from(WINDOW_FROM),
            Timestamp.from(WINDOW_TO),
            BigDecimal(entryPercentile),
            BigDecimal(entryValue),
            BigDecimal(low),
            Timestamp.from(COMPUTED_AT),
        )
    }

    // Spring 은 MySQL CHECK 위반(error 3819)을 DataIntegrityViolationException 이 아니라 UncategorizedSQLException 으로 옮긴다.
    private fun assertCheckViolation(constraint: String, action: () -> Unit) {
        assertThatThrownBy(action)
            .isInstanceOf(UncategorizedSQLException::class.java)
            .satisfies({ e ->
                val cause = (e as UncategorizedSQLException).sqlException!!
                assertThat(cause.errorCode).isEqualTo(MYSQL_CHECK_VIOLATION)
                assertThat(cause.message).contains(constraint)
            })
    }

    private fun rowCount(): Int =
        jdbcTemplate.queryForObject("SELECT COUNT(*) FROM premium_box_baseline", Int::class.java)!!

    private val jdbcUrl: String
        get() = mysql.jdbcUrl + if (mysql.jdbcUrl.contains('?')) {
            "&sslMode=DISABLED&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true"
        } else {
            "?sslMode=DISABLED&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true"
        }

    companion object {
        private const val MYSQL_CHECK_VIOLATION = 3819
        private val PAIR = MarketPair(Symbol("BTC"), Exchange.BITHUMB, Exchange.BINANCE)
        private val DAY = LocalDate.parse("2026-11-01")
        private val WINDOW_FROM = Instant.parse("2026-10-01T00:00:00Z")
        private val WINDOW_TO = Instant.parse("2026-11-01T00:00:00Z")
        private val COMPUTED_AT = Instant.parse("2026-11-01T00:05:00.123456Z")

        val mysql: TestDatabase = SharedMySqlContainer.database("premiumspread_premium_box")
        private val latestSchema = LatestSchemaFixture(mysql)
    }
}
