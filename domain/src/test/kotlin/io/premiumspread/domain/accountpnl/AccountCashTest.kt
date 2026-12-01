package io.premiumspread.domain.accountpnl

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant

class AccountCashTest {
    private val at = Instant.parse("2026-10-29T00:00:00Z")
    private val zero = BigDecimal.ZERO

    private fun korea(krw: BigDecimal? = BigDecimal("1500000"), usdt: BigDecimal? = BigDecimal("1400.5")) =
        KoreaSpotAccountSnapshot(
            BigDecimal("1"), BigDecimal("100"), false, zero, zero, emptyList(), BigDecimal("100"), at,
            krwBalance = krw,
            usdtLastPriceKrw = usdt,
        )

    private fun foreign(
        source: ForeignPerpPositionSource = ForeignPerpPositionSource.EXCHANGE_API,
        balance: ForeignPerpBalance? = ForeignPerpBalance(BigDecimal("900"), BigDecimal("321.25")),
    ) = ForeignPerpAccountSnapshot(
        BigDecimal("-1"), BigDecimal("100"), zero, zero, zero, emptyList(), BigDecimal("100"), at,
        positionSource = source,
        balance = balance,
    )

    @Test
    fun `스냅샷의 세 값을 그대로 옮긴다`() {
        val cash = AccountCash.of(korea(), foreign())

        assertThat(cash.bithumbKrwBalance).isEqualTo(BigDecimal("1500000"))
        assertThat(cash.binanceAvailableUsdt).isEqualTo(BigDecimal("321.25"))
        assertThat(cash.bithumbUsdtPriceKrw).isEqualTo(BigDecimal("1400.5"))
    }

    @Test
    fun `수동 모드면 Binance 잔고만 null 이다`() {
        val cash = AccountCash.of(korea(), foreign(source = ForeignPerpPositionSource.MANUAL_ENV))

        assertThat(cash.binanceAvailableUsdt).isNull()
        assertThat(cash.bithumbKrwBalance).isEqualTo(BigDecimal("1500000"))
        assertThat(cash.bithumbUsdtPriceKrw).isEqualTo(BigDecimal("1400.5"))
    }

    @Test
    fun `값 하나가 null 이면 그 값만 null 이다`() {
        assertThat(AccountCash.of(korea(krw = null), foreign()))
            .isEqualTo(AccountCash(null, BigDecimal("321.25"), BigDecimal("1400.5")))
        assertThat(AccountCash.of(korea(), foreign(balance = null)))
            .isEqualTo(AccountCash(BigDecimal("1500000"), null, BigDecimal("1400.5")))
        assertThat(AccountCash.of(korea(usdt = null), foreign()))
            .isEqualTo(AccountCash(BigDecimal("1500000"), BigDecimal("321.25"), null))
    }

    @Test
    fun `NONE 은 세 값 모두 null 이다`() {
        assertThat(AccountCash.NONE).isEqualTo(AccountCash(null, null, null))
    }

    @Test
    fun `toString 에 금액이 없다`() {
        val cash = AccountCash.of(korea(), foreign())
        assertThat(cash.toString()).isEqualTo("AccountCash")

        val latest = AccountPnlLatest.noPosition(at, cash)
        assertThat(latest.toString()).doesNotContain("1500000", "321.25", "1400.5")
    }
}
