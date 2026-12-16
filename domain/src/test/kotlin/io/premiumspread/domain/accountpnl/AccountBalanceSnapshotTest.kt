package io.premiumspread.domain.accountpnl

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant

class AccountBalanceSnapshotTest {
    private val observedAt = Instant.parse("2026-10-20T00:00:00Z")
    private val one = BigDecimal.ONE

    private val koreaBase = koreaSpot(
        averageBuyPrice = one,
        entryFeeKrw = one,
        sellFeeRate = one,
        bidLevels = listOf(PriceLevel(one, one)),
        lastPrice = one,
        bidObservedAt = observedAt,
    )

    private val foreignBase = foreignPerp(
        signedQuantity = one,
        entryPrice = one,
        entryCommissionUsdt = one,
        fundingUsdt = one,
        takerFeeRate = one,
        askLevels = listOf(PriceLevel(one, one)),
        lastPrice = one,
        askObservedAt = observedAt,
    )

    private fun catchMessage(block: () -> Unit): String? = runCatching(block).exceptionOrNull()?.message

    @Test
    fun `새 필드를 생략하면 null 이다`() {
        val k = koreaBase
        val f = foreignBase
        assertThat(k.krwBalance).isNull()
        assertThat(k.usdtLastPriceKrw).isNull()
        assertThat(f.balance).isNull()
    }

    @Test
    fun `krwBalance 경계`() {
        assertThatCode { koreaBase.copy(krwBalance = BigDecimal.ZERO) }.doesNotThrowAnyException()
        assertThatThrownBy { koreaBase.copy(krwBalance = BigDecimal("-0.00000001")) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `usdtLastPriceKrw 경계`() {
        assertThatThrownBy { koreaBase.copy(usdtLastPriceKrw = BigDecimal.ZERO) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatCode { koreaBase.copy(usdtLastPriceKrw = BigDecimal("0.0001")) }.doesNotThrowAnyException()
    }

    @Test
    fun `ForeignPerpBalance 경계`() {
        assertThatCode { ForeignPerpBalance(BigDecimal.ZERO, BigDecimal.ZERO) }.doesNotThrowAnyException()
        assertThatThrownBy { ForeignPerpBalance(BigDecimal("-0.01"), one) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { ForeignPerpBalance(one, BigDecimal("-0.01")) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `예외 메시지에 입력 값이 없다`() {
        val negative = BigDecimal("-0.01")
        val messages = listOf(
            catchMessage { koreaBase.copy(krwBalance = negative) },
            catchMessage { ForeignPerpBalance(negative, one) },
            catchMessage { ForeignPerpBalance(one, negative) },
            catchMessage { koreaBase.copy(usdtLastPriceKrw = negative) },
        )
        messages.forEach { assertThat(it).isNotNull().doesNotContain("-0.01") }
    }

    @Test
    fun `toString 은 금액을 노출하지 않는다`() {
        val sentinel = BigDecimal("987654.321")
        val balance = ForeignPerpBalance(sentinel, sentinel)
        val k = koreaSpot(
            quantity = sentinel,
            averageBuyPrice = sentinel,
            entryFeeKrw = sentinel,
            sellFeeRate = sentinel,
            bidLevels = listOf(PriceLevel(sentinel, sentinel)),
            lastPrice = sentinel,
            bidObservedAt = observedAt,
            krwBalance = sentinel,
            usdtLastPriceKrw = sentinel,
        )
        val f = foreignPerp(
            signedQuantity = sentinel,
            entryPrice = sentinel,
            entryCommissionUsdt = sentinel,
            fundingUsdt = sentinel,
            takerFeeRate = sentinel,
            askLevels = listOf(PriceLevel(sentinel, sentinel)),
            lastPrice = sentinel,
            askObservedAt = observedAt,
            balance = balance,
        )

        assertThat(balance.toString()).isEqualTo("ForeignPerpBalance")
        assertThat(k.toString()).isEqualTo("KoreaSpotAccountSnapshot(bidObservedAt=2026-10-20T00:00:00Z)")
        assertThat(f.toString())
            .isEqualTo("ForeignPerpAccountSnapshot(positionSource=EXCHANGE_API, askObservedAt=2026-10-20T00:00:00Z)")
        listOf(balance.toString(), k.toString(), f.toString(), AccountHedgePosition(k, f).toString())
            .forEach { assertThat(it).doesNotContain("987654.321") }
    }
}
