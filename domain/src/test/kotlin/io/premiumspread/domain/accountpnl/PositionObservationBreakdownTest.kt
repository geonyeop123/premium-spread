package io.premiumspread.domain.accountpnl

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant

/**
 * #198 dod AC5 — 저장할 분해 값은 [AccountNetPnl] 이 순손익 계산에 쓴 입력 그대로다.
 *
 * 고정 입력(AccountNetPnlTest 와 같음): 빗썸 qty 0.266, 평단 113016278, bid 109500000, 진입수수료 12000 KRW, 매도수수료율 0.0004
 * 바이낸스 qty 0.266(숏), 진입가 83549.4, ask 81580, 진입수수료 8.9 USDT, 펀딩 +3.2 USDT, taker 0.0005, 환율 1328.5.
 * 기대값은 손으로 전개한 상수다.
 */
class PositionObservationBreakdownTest {

    private val at = Instant.parse("2026-10-20T00:00:00Z")
    private val fxRate = BigDecimal("1328.5")

    private fun pnl(
        koreaEntryFee: BigDecimal? = BigDecimal("12000"),
        foreignEntryFee: BigDecimal? = BigDecimal("8.9"),
        funding: BigDecimal? = BigDecimal("3.2"),
    ): AccountNetPnl {
        val korea = KoreaSpotAccountSnapshot(
            quantity = BigDecimal("0.266"),
            averageBuyPrice = BigDecimal("113016278"),
            averageBuyPriceModified = false,
            entryFeeKrw = koreaEntryFee,
            sellFeeRate = BigDecimal("0.0004"),
            bidLevels = listOf(PriceLevel(BigDecimal("109500000"), BigDecimal("1.0"))),
            lastPrice = BigDecimal("109575000"),
            bidObservedAt = at,
        )
        val foreign = ForeignPerpAccountSnapshot(
            signedQuantity = BigDecimal("-0.266"),
            entryPrice = BigDecimal("83549.4"),
            entryCommissionUsdt = foreignEntryFee,
            fundingUsdt = funding,
            takerFeeRate = BigDecimal("0.0005"),
            askLevels = listOf(PriceLevel(BigDecimal("81580"), BigDecimal("5.0"))),
            lastPrice = BigDecimal("81577"),
            askObservedAt = at,
        )
        return AccountNetPnl.calculate(AccountHedgePosition(korea, foreign), fxRate, at, at)
    }

    @Test
    fun `leg 별 손익과 수수료는 순손익 계산에 쓴 값이다`() {
        val breakdown = PositionObservationBreakdown.of(pnl())

        assertThat(breakdown.koreaQuantity).isEqualByComparingTo("0.266")
        assertThat(breakdown.koreaAveragePrice).isEqualByComparingTo("113016278")
        assertThat(breakdown.foreignQuantity).isEqualByComparingTo("0.266")
        assertThat(breakdown.foreignEntryPrice).isEqualByComparingTo("83549.4")
        // (109500000 − 113016278) × 0.266
        assertThat(breakdown.koreaPnlKrw).isEqualByComparingTo("-935329.948")
        // (83549.4 − 81580) × 0.266
        assertThat(breakdown.foreignPnlUsdt).isEqualByComparingTo("523.8604")
        // 0.0004 × 109500000 × 0.266
        assertThat(breakdown.koreaExitFeeKrw).isEqualByComparingTo("11650.8")
        // 0.0005 × 81580 × 0.266
        assertThat(breakdown.foreignExitFeeUsdt).isEqualByComparingTo("10.85014")
        assertThat(breakdown.koreaEntryFeeKrw).isEqualByComparingTo("12000")
        assertThat(breakdown.foreignEntryFeeUsdt).isEqualByComparingTo("8.9")
        assertThat(breakdown.fundingUsdt).isEqualByComparingTo("3.2")
    }

    @Test
    fun `분해 값을 다시 더하면 반올림 전 순손익과 정확히 같다`() {
        val pnl = pnl()
        val b = PositionObservationBreakdown.of(pnl)

        val recomposed = b.koreaPnlKrw
            .add(b.foreignPnlUsdt.multiply(fxRate))
            .subtract(b.koreaEntryFeeKrw!!)
            .subtract(b.foreignEntryFeeUsdt!!.multiply(fxRate))
            .subtract(b.koreaExitFeeKrw)
            .subtract(b.foreignExitFeeUsdt.multiply(fxRate))
            .add(b.fundingUsdt!!.multiply(fxRate))

        assertThat(recomposed).isEqualByComparingTo(pnl.netKrw)
    }

    @Test
    fun `미확보 진입 수수료와 펀딩은 0 이 아니라 null 로 남고 0 으로 더하면 순손익과 같다`() {
        val pnl = pnl(koreaEntryFee = null, foreignEntryFee = null, funding = null)
        val b = PositionObservationBreakdown.of(pnl)

        assertThat(b.koreaEntryFeeKrw).isNull()
        assertThat(b.foreignEntryFeeUsdt).isNull()
        assertThat(b.fundingUsdt).isNull()
        val recomposed = b.koreaPnlKrw
            .add(b.foreignPnlUsdt.multiply(fxRate))
            .subtract(b.koreaExitFeeKrw)
            .subtract(b.foreignExitFeeUsdt.multiply(fxRate))
        assertThat(recomposed).isEqualByComparingTo(pnl.netKrw)
    }

    @Test
    fun `toString 에 금액을 싣지 않는다`() {
        assertThat(PositionObservationBreakdown.of(pnl()).toString()).isEqualTo("PositionObservationBreakdown")
    }
}
