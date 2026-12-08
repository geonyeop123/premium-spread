package io.premiumspread.domain.accountpnl

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant

/**
 * 기대값은 design §6.1 공식을 손으로 전개한 상수다 (dod AC4 입력).
 * 빗썸 0.266 BTC·평단 152,000,000·매수호가 158,500,000·진입 수수료 16,173원·sellFeeRate 0.0004,
 * 바이낸스 -0.266·진입가 108,000·매도호가 111,200·진입 수수료 14.36 USDT·펀딩 4.2 USDT·taker 0.0005, 환율 1400.
 */
class AccountPnlBreakdownTest {

    private val fx = BigDecimal("1400")
    private val fxObservedAt = Instant.parse("2026-10-19T23:59:00Z")
    private val calculatedAt = Instant.parse("2026-10-20T00:00:00Z")
    private val observedAt = Instant.parse("2026-10-20T00:00:00Z")

    private fun level(price: String, qty: String = "10") = PriceLevel(BigDecimal(price), BigDecimal(qty))

    private fun pnl(
        bid: String = "158500000",
        entryFeeKrw: BigDecimal? = BigDecimal("16173"),
        entryCommission: BigDecimal? = BigDecimal("14.36"),
        funding: BigDecimal? = BigDecimal("4.2"),
        source: ForeignPerpPositionSource = ForeignPerpPositionSource.EXCHANGE_API,
        symbolConfig: ForeignPerpSymbolConfig? = ForeignPerpSymbolConfig(5, ForeignPerpMarginType.ISOLATED),
    ): AccountNetPnl {
        val korea = KoreaSpotAccountSnapshot(
            quantity = BigDecimal("0.266"),
            averageBuyPrice = BigDecimal("152000000"),
            averageBuyPriceModified = false,
            entryFeeKrw = entryFeeKrw,
            sellFeeRate = BigDecimal("0.0004"),
            bidLevels = listOf(level(bid)),
            lastPrice = BigDecimal(bid),
            bidObservedAt = observedAt,
        )
        val foreign = ForeignPerpAccountSnapshot(
            signedQuantity = BigDecimal("-0.266"),
            entryPrice = BigDecimal("108000"),
            entryCommissionUsdt = entryCommission,
            fundingUsdt = funding,
            takerFeeRate = BigDecimal("0.0005"),
            askLevels = listOf(level("111200")),
            lastPrice = BigDecimal("111200"),
            askObservedAt = observedAt,
            positionSource = source,
            symbolConfig = symbolConfig,
        )
        return AccountNetPnl.calculate(AccountHedgePosition(korea, foreign), fx, fxObservedAt, calculatedAt)
    }

    private fun assertNum(actual: BigDecimal?, expected: String) {
        assertThat(actual).isNotNull
        assertThat(actual!!).isEqualByComparingTo(BigDecimal(expected))
    }

    @Test
    fun `AC4 입력의 표시값 전부`() {
        val b = AccountPnlBreakdown.of(pnl())

        assertNum(b.currentPremiumPercent, "1.78")
        assertNum(b.entryPremiumPercent, "0.50")
        assertNum(b.premiumGapPercentPoint, "1.28")

        assertNum(b.korea.quantity, "0.266")
        assertNum(b.korea.averagePrice, "152000000")
        assertNum(b.korea.currentPrice, "158500000")
        assertNum(b.korea.pnlKrw, "1729000")
        assertNum(b.korea.valueKrw, "42161000")
        assertNum(b.korea.entryFeeKrw, "16173")
        assertNum(b.korea.exitFeeKrw, "16864.4")

        assertNum(b.foreign.quantity, "0.266")
        assertNum(b.foreign.entryPrice, "108000")
        assertNum(b.foreign.currentPrice, "111200")
        assertNum(b.foreign.pnlUsdt, "-851.2")
        assertNum(b.foreign.pnlKrw, "-1191680")
        assertNum(b.foreign.notionalUsdt, "29579.2")
        assertThat(b.foreign.leverage).isEqualTo(5)
        assertNum(b.foreign.entryFeeUsdt, "14.36")
        assertNum(b.foreign.entryFeeKrw, "20104")
        assertNum(b.foreign.exitFeeUsdt, "14.7896")
        assertNum(b.foreign.exitFeeKrw, "20705.44")
        assertThat(b.foreign.source).isEqualTo(ForeignPerpPositionSource.EXCHANGE_API)

        assertNum(b.grossKrw, "537320")
        assertNum(b.feeTotalKrw, "73846.84")
        assertNum(b.fundingUsdt, "4.2")
        assertNum(b.fundingKrw, "5880")
        assertNum(b.netKrw, "469353.16")
        assertNum(b.netPercent, "1.11")
        assertNum(b.fxRate, "1400")
        assertThat(b.calculatedAt).isEqualTo(calculatedAt)
    }

    @Test
    fun `바이낸스 레버리지는 symbolConfig 에서 오고 없으면 null 이다`() {
        assertThat(AccountPnlBreakdown.of(pnl()).foreign.leverage).isEqualTo(5)
        val none = AccountPnlBreakdown.of(pnl(symbolConfig = null))
        assertThat(none.foreign.leverage).isNull()
        assertNum(none.foreign.notionalUsdt, "29579.2")
    }

    @Test
    fun `불변식 - 손익 합과 정리 수수료 합과 순손익이 AccountNetPnl 과 같다`() {
        val p = pnl()
        val b = AccountPnlBreakdown.of(p)

        assertThat(b.korea.pnlKrw.add(b.foreign.pnlKrw)).isEqualByComparingTo(p.grossKrw)
        assertThat(b.korea.exitFeeKrw.add(b.foreign.exitFeeKrw)).isEqualByComparingTo(p.exitFeeEstimateKrw)
        assertThat(b.grossKrw.subtract(b.feeTotalKrw).add(b.fundingKrw)).isEqualByComparingTo(p.netKrw)
    }

    @Test
    fun `진입 수수료와 펀딩이 null 이면 해당 값은 null 이고 수수료 합계는 정리 수수료만`() {
        val p = pnl(entryFeeKrw = null, entryCommission = null, funding = null)
        val b = AccountPnlBreakdown.of(p)

        assertThat(b.korea.entryFeeKrw).isNull()
        assertThat(b.foreign.entryFeeUsdt).isNull()
        assertThat(b.foreign.entryFeeKrw).isNull()
        assertThat(b.fundingUsdt).isNull()
        assertNum(b.fundingKrw, "0")
        assertNum(b.feeTotalKrw, "37569.84")
        assertThat(b.grossKrw.subtract(b.feeTotalKrw).add(b.fundingKrw)).isEqualByComparingTo(p.netKrw)
    }

    @Test
    fun `음수 김프는 부호 그대로`() {
        // (150,000,000 - 155,680,000) / 150,000,000 = -3.786...%
        val b = AccountPnlBreakdown.of(pnl(bid = "150000000"))

        assertNum(b.currentPremiumPercent, "-3.79")
        assertNum(b.entryPremiumPercent, "0.53")
        assertNum(b.premiumGapPercentPoint, "-4.32")
    }

    @Test
    fun `수동 입력 source 를 보존한다`() {
        val b = AccountPnlBreakdown.of(pnl(source = ForeignPerpPositionSource.MANUAL_ENV))

        assertThat(b.foreign.source).isEqualTo(ForeignPerpPositionSource.MANUAL_ENV)
    }

    @Test
    fun `toString 에 금액과 수량이 없다`() {
        val b = AccountPnlBreakdown.of(pnl())
        val all = listOf(b.toString(), b.korea.toString(), b.foreign.toString()).joinToString(" ")

        assertThat(all).doesNotContain("0.266", "152000000", "469")
        assertThat(b.toString()).contains("calculatedAt")
    }

    private fun hedge(k0: BigDecimal, f0: BigDecimal, k: BigDecimal, f: BigDecimal, e: BigDecimal, qty: BigDecimal): AccountNetPnl {
        val korea = KoreaSpotAccountSnapshot(
            quantity = qty,
            averageBuyPrice = k0,
            averageBuyPriceModified = false,
            entryFeeKrw = null,
            sellFeeRate = BigDecimal("0.0004"),
            bidLevels = listOf(PriceLevel(k, qty.add(BigDecimal.TEN))),
            lastPrice = k,
            bidObservedAt = observedAt,
        )
        val foreign = ForeignPerpAccountSnapshot(
            signedQuantity = qty.negate(),
            entryPrice = f0,
            entryCommissionUsdt = null,
            fundingUsdt = null,
            takerFeeRate = BigDecimal("0.0005"),
            askLevels = listOf(PriceLevel(f, qty.add(BigDecimal.TEN))),
            lastPrice = f,
            askObservedAt = observedAt,
        )
        return AccountNetPnl.calculate(AccountHedgePosition(korea, foreign), e, fxObservedAt, calculatedAt)
    }

    @Test
    fun `실측 12-08 입력이면 매수김프 3_21 현김프 2_11 차이 -1_10`() {
        val p = hedge(
            k0 = BigDecimal("99467733"),
            f0 = BigDecimal("73610"),
            k = BigDecimal("64333000"),
            f = BigDecimal("47594.1"),
            e = BigDecimal("1323.2"),
            qty = BigDecimal("0.15"),
        )
        val b = AccountPnlBreakdown.of(p)

        assertNum(b.entryPremiumPercent, "3.21")
        assertNum(b.currentPremiumPercent, "2.11")
        assertNum(b.premiumGapPercentPoint, "-1.10")
        assertThat(b.grossKrw.signum()).isEqualTo(-1)
    }

    @Test
    fun `수량이 같은 헤지에서 차이와 gross 손익은 반대 부호를 내지 않는다`() {
        val random = java.util.Random(192L)
        fun between(lo: Double, hi: Double, scale: Int = 2) = BigDecimal(lo + random.nextDouble() * (hi - lo)).setScale(scale, java.math.RoundingMode.HALF_UP)

        var positive = 0
        var negative = 0
        repeat(1000) {
            val p = hedge(
                k0 = between(3e7, 2e8),
                f0 = between(2e4, 1.5e5),
                k = between(3e7, 2e8),
                f = between(2e4, 1.5e5),
                e = between(1100.0, 1600.0),
                qty = between(0.001, 2.0, 4),
            )
            val b = AccountPnlBreakdown.of(p)
            val gross = p.grossKrw.signum()
            val gap = b.premiumGapPercentPoint.signum()

            if (gross > 0 && gap != 0) positive++
            if (gross < 0 && gap != 0) negative++
            if (gross > 0) assertThat(gap).describedAs("gross>0 gap=%s", b.premiumGapPercentPoint).isGreaterThanOrEqualTo(0)
            if (gross < 0) assertThat(gap).describedAs("gross<0 gap=%s", b.premiumGapPercentPoint).isLessThanOrEqualTo(0)
        }
        assertThat(positive).describedAs("gross>0 이고 gap!=0 인 표본").isGreaterThan(0)
        assertThat(negative).describedAs("gross<0 이고 gap!=0 인 표본").isGreaterThan(0)
    }

    @Test
    fun `원화 스프레드 변화가 정확히 0 이면 차이도 0 이다`() {
        val e = BigDecimal("1323.2")
        listOf(
            Triple("64333000", "47594.1", "73610"),
            Triple("150000000", "100000", "90000"),
            Triple("50000000", "30000.5", "30000.5"),
        ).forEach { (k, f, f0) ->
            val kk = BigDecimal(k)
            val ff = BigDecimal(f)
            val ff0 = BigDecimal(f0)
            val k0 = kk.subtract(ff.multiply(e)).add(ff0.multiply(e))
            val b = AccountPnlBreakdown.of(hedge(k0, ff0, kk, ff, e, BigDecimal("0.15")))

            assertNum(b.premiumGapPercentPoint, "0")
        }
    }
}
