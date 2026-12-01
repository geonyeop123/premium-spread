package io.premiumspread.infrastructure.common.persistence.jdbc.accountpnl

import io.premiumspread.domain.accountpnl.AccountCash
import io.premiumspread.domain.accountpnl.AccountPnlLatest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import io.premiumspread.infrastructure.common.support.LatestSchemaFixture
import io.premiumspread.infrastructure.common.support.SharedMySqlContainer
import io.premiumspread.infrastructure.common.support.TestDatabase
import java.math.BigDecimal
import java.sql.Timestamp
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@Tag("integration")
class JdbcAccountPnlLatestStoreIntegrationTest {

    private lateinit var jdbcTemplate: JdbcTemplate
    private lateinit var store: JdbcAccountPnlLatestStore

    @BeforeEach
    fun setUp() {
        latestSchema.reset()
        jdbcTemplate = JdbcTemplate(DriverManagerDataSource(jdbcUrl, mysql.username, mysql.password))
        store = JdbcAccountPnlLatestStore(jdbcTemplate, Clock.fixed(NOW, ZoneOffset.UTC))
    }

    @Test
    fun `h 빈 테이블은 null 이고 computed 와 noPosition upsert 는 단일 행을 덮어쓴다`() {
        assertThat(store.find()).isNull()

        val computed = AccountPnlLatest(true, BigDecimal("1.25"), BigDecimal("12345"), CALCULATED)
        store.record(computed)
        val first = store.find()!!
        assertThat(first.position).isTrue()
        assertThat(first.netPercent).isEqualByComparingTo("1.25")
        assertThat(first.netKrw).isEqualByComparingTo("12345")
        assertThat(first.calculatedAt).isEqualTo(CALCULATED)

        val later = CALCULATED.plusSeconds(60)
        store.record(AccountPnlLatest.noPosition(later))
        val second = store.find()!!
        assertThat(second.position).isFalse()
        assertThat(second.netPercent).isNull()
        assertThat(second.netKrw).isNull()
        assertThat(second.calculatedAt).isEqualTo(later)

        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM account_pnl_latest", Int::class.java)).isEqualTo(1)
        val updatedAt = jdbcTemplate.queryForObject("SELECT updated_at FROM account_pnl_latest", Timestamp::class.java)
        assertThat(updatedAt!!.toInstant()).isEqualTo(NOW)

        store.record(computed.copy(calculatedAt = later.plusSeconds(60)))
        assertThat(store.find()!!.netPercent).isEqualByComparingTo("1.25")
    }

    @Test
    fun `cash 세 값을 기록하면 같은 값을 읽는다`() {
        store.record(AccountPnlLatest(true, BigDecimal("1.25"), BigDecimal("12345"), CALCULATED, FULL_CASH))

        val cash = store.find()!!.cash
        assertThat(cash.bithumbKrwBalance).isEqualByComparingTo("1234567.12345678")
        assertThat(cash.binanceAvailableUsdt).isEqualByComparingTo("9876.54321098")
        assertThat(cash.bithumbUsdtPriceKrw).isEqualByComparingTo("1385.5")
    }

    @Test
    fun `이어서 null 이 섞인 cash 를 기록하면 null 을 읽는다`() {
        store.record(AccountPnlLatest(true, BigDecimal("1.25"), BigDecimal("12345"), CALCULATED, FULL_CASH))

        val later = CALCULATED.plusSeconds(60)
        store.record(AccountPnlLatest.noPosition(later, AccountCash(BigDecimal("500"), null, null)))

        val cash = store.find()!!.cash
        assertThat(cash.bithumbKrwBalance).isEqualByComparingTo("500")
        assertThat(cash.binanceAvailableUsdt).isNull()
        assertThat(cash.bithumbUsdtPriceKrw).isNull()
    }

    @Test
    fun `더 이른 calculated_at 기록은 행을 바꾸지 않는다`() {
        store.record(AccountPnlLatest(true, BigDecimal("1.25"), BigDecimal("12345"), CALCULATED, FULL_CASH))
        val before = store.find()!!
        val updatedAtBefore = updatedAt()

        val staleStore = JdbcAccountPnlLatestStore(jdbcTemplate, Clock.fixed(NOW.plusSeconds(3600), ZoneOffset.UTC))
        staleStore.record(AccountPnlLatest.noPosition(CALCULATED.minusSeconds(60), AccountCash(BigDecimal("1"), null, null)))

        val after = store.find()!!
        assertThat(after.position).isTrue()
        assertThat(after.netPercent).isEqualByComparingTo("1.25")
        assertThat(after.netKrw).isEqualByComparingTo("12345")
        assertThat(after.calculatedAt).isEqualTo(before.calculatedAt)
        assertThat(after.cash.bithumbKrwBalance).isEqualByComparingTo("1234567.12345678")
        assertThat(after.cash.binanceAvailableUsdt).isEqualByComparingTo("9876.54321098")
        assertThat(after.cash.bithumbUsdtPriceKrw).isEqualByComparingTo("1385.5")
        assertThat(updatedAt()).isEqualTo(updatedAtBefore)
    }

    @Test
    fun `같은 calculated_at 기록은 모든 열을 갱신한다`() {
        store.record(AccountPnlLatest(true, BigDecimal("1.25"), BigDecimal("12345"), CALCULATED, FULL_CASH))

        val laterClock = NOW.plusSeconds(3600)
        val sameStore = JdbcAccountPnlLatestStore(jdbcTemplate, Clock.fixed(laterClock, ZoneOffset.UTC))
        sameStore.record(AccountPnlLatest.noPosition(CALCULATED, AccountCash(BigDecimal("1.00000001"), null, BigDecimal("1400"))))

        val after = store.find()!!
        assertThat(after.position).isFalse()
        assertThat(after.netPercent).isNull()
        assertThat(after.netKrw).isNull()
        assertThat(after.calculatedAt).isEqualTo(CALCULATED)
        assertThat(after.cash.bithumbKrwBalance).isEqualByComparingTo("1.00000001")
        assertThat(after.cash.binanceAvailableUsdt).isNull()
        assertThat(after.cash.bithumbUsdtPriceKrw).isEqualByComparingTo("1400")
        assertThat(updatedAt()).isEqualTo(laterClock)
    }

    private fun updatedAt(): Instant =
        jdbcTemplate.queryForObject("SELECT updated_at FROM account_pnl_latest", Timestamp::class.java)!!.toInstant()

    private val jdbcUrl: String
        get() = mysql.jdbcUrl + if (mysql.jdbcUrl.contains('?')) {
            "&sslMode=DISABLED&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true"
        } else {
            "?sslMode=DISABLED&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true"
        }

    companion object {
        private val NOW = Instant.parse("2026-10-28T00:00:00Z")
        private val CALCULATED = Instant.parse("2026-10-27T23:59:00Z")
        private val FULL_CASH = AccountCash(BigDecimal("1234567.12345678"), BigDecimal("9876.54321098"), BigDecimal("1385.5"))

        val mysql: TestDatabase = SharedMySqlContainer.database("premiumspread_account_latest")
        private val latestSchema = LatestSchemaFixture(mysql)
    }
}
