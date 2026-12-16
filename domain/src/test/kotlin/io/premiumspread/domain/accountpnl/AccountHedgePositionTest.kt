package io.premiumspread.domain.accountpnl

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant

class AccountHedgePositionTest {

    private val observedAt = Instant.parse("2026-10-20T00:00:00Z")

    private val koreaBase = koreaSpot(
        quantity = BigDecimal("0.266"),
        averageBuyPrice = BigDecimal("150000000"),
        lastPrice = BigDecimal("150000000"),
        bidObservedAt = observedAt,
    )

    private val foreignBase = foreignPerp(
        signedQuantity = BigDecimal("-0.265"),
        entryPrice = BigDecimal("100000"),
        lastPrice = BigDecimal("100000"),
        askObservedAt = observedAt,
    )

    @Test
    fun `빗썸 수량 0 이면 포지션 없음`() {
        assertThat(AccountHedgePosition.resolve(koreaBase.copy(quantity = BigDecimal("0")), foreignBase)).isNull()
    }

    @Test
    fun `빗썸 수량이 dust 미만이면 포지션 없음`() {
        assertThat(AccountHedgePosition.resolve(koreaBase.copy(quantity = BigDecimal("0.00009999")), foreignBase)).isNull()
    }

    @Test
    fun `빗썸 수량이 dust 와 같으면 포지션`() {
        assertThat(AccountHedgePosition.resolve(koreaBase.copy(quantity = BigDecimal("0.0001")), foreignBase)).isNotNull()
    }

    @Test
    fun `바이낸스 수량 0 이면 포지션 없음`() {
        assertThat(AccountHedgePosition.resolve(koreaBase, foreignBase.copy(signedQuantity = BigDecimal("0")))).isNull()
    }

    @Test
    fun `바이낸스 롱이면 포지션 없음`() {
        assertThat(AccountHedgePosition.resolve(koreaBase, foreignBase.copy(signedQuantity = BigDecimal("0.266")))).isNull()
    }

    @Test
    fun `빗썸 0_266 과 바이낸스 -0_265 이면 각 leg 수량을 보존한다`() {
        val position = AccountHedgePosition.resolve(koreaBase, foreignBase)!!

        assertThat(position.koreaQuantity).isEqualByComparingTo(BigDecimal("0.266"))
        assertThat(position.foreignQuantity).isEqualByComparingTo(BigDecimal("0.265"))
    }

    @Test
    fun `fingerprint 는 양 leg 수량과 평단 진입가로 정해지고 빗썸 평단만 바뀌어도 달라진다`() {
        val base = AccountHedgePosition.resolve(koreaBase, foreignBase)!!
        val same = AccountHedgePosition.resolve(
            koreaBase.copy(quantity = BigDecimal("0.2660"), averageBuyPrice = BigDecimal("150000000.0")),
            foreignBase.copy(signedQuantity = BigDecimal("-0.2650"), entryPrice = BigDecimal("100000.00")),
        )!!
        val koreaAvgChanged = AccountHedgePosition.resolve(koreaBase.copy(averageBuyPrice = BigDecimal("150000001")), foreignBase)!!
        val foreignQtyChanged = AccountHedgePosition.resolve(koreaBase, foreignBase.copy(signedQuantity = BigDecimal("-0.264")))!!
        val foreignEntryChanged = AccountHedgePosition.resolve(koreaBase, foreignBase.copy(entryPrice = BigDecimal("100001")))!!

        assertThat(base.fingerprint).isEqualTo("0.266|150000000|-0.265|100000")
        assertThat(same.fingerprint).isEqualTo(base.fingerprint)
        assertThat(koreaAvgChanged.fingerprint).isNotEqualTo(base.fingerprint)
        assertThat(foreignQtyChanged.fingerprint).isNotEqualTo(base.fingerprint)
        assertThat(foreignEntryChanged.fingerprint).isNotEqualTo(base.fingerprint)
    }

    @Test
    fun `출처 인자 없이 만든 바이낸스 Snapshot 은 EXCHANGE_API 다`() {
        val snapshot = ForeignPerpAccountSnapshot(
            signedQuantity = BigDecimal("-0.265"),
            entryPrice = BigDecimal("100000"),
            entryCommissionUsdt = null,
            fundingUsdt = null,
            takerFeeRate = BigDecimal("0.0005"),
            askLevels = emptyList(),
            lastPrice = BigDecimal("100000"),
            askObservedAt = observedAt,
        )

        assertThat(snapshot.positionSource).isEqualTo(ForeignPerpPositionSource.EXCHANGE_API)
    }

    @Test
    fun `출처만 다른 두 포지션의 fingerprint 는 같다`() {
        val api = AccountHedgePosition.resolve(
            koreaBase.copy(averageBuyPrice = BigDecimal("113016278")),
            foreignBase.copy(
                signedQuantity = BigDecimal("-0.266"),
                entryPrice = BigDecimal("83549.4"),
                positionSource = ForeignPerpPositionSource.EXCHANGE_API,
            ),
        )
        val manual = AccountHedgePosition.resolve(
            koreaBase.copy(averageBuyPrice = BigDecimal("113016278")),
            foreignBase.copy(
                signedQuantity = BigDecimal("-0.266"),
                entryPrice = BigDecimal("83549.4"),
                positionSource = ForeignPerpPositionSource.MANUAL_ENV,
            ),
        )

        assertThat(api).isNotNull()
        assertThat(manual).isNotNull()
        assertThat(manual!!.fingerprint).isEqualTo(api!!.fingerprint)
    }
}
