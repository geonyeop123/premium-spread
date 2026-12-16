package io.premiumspread.domain.ownermarket

import io.premiumspread.domain.accountpnl.AccountCash
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.math.MathContext

/**
 * 공통 손계산 입력: K = 90,000,000원, F = 60,000 USDT, L = 3, U = 1,500 원/USDT.
 * r = F / (K·L) = 60,000 / 270,000,000 = 1/4500. 1/U + r = 1/1500 + 1/4500 = 4/4500.
 * 균형: (빗썸 원화)·r = (Binance USDT).
 */
class BoxTransferPlannerTest {
    private val k = BigDecimal("90000000")
    private val f = BigDecimal("60000")
    private val u = BigDecimal("1500")
    private val noFee = BoxSignalSettings()

    private fun cash(krw: String?, usdt: String?, price: BigDecimal? = u) =
        AccountCash(krw?.let(::BigDecimal), usdt?.let(::BigDecimal), price)

    private fun plan(
        krw: String?,
        usdt: String?,
        settings: BoxSignalSettings = noFee,
        korea: BigDecimal? = k,
        foreign: BigDecimal? = f,
        price: BigDecimal? = u,
    ) = BoxTransferPlanner.plan(cash(krw, usdt, price), korea, foreign, settings)

    @Test
    fun `(a) 빗썸 쪽이 많으면 원화를 Binance 로 보낸다 - fee 0`() {
        // KRW 9,000,000 · USDT 1,000.  d = KRW·r − USDT = 9,000,000/4500 − 1,000 = 2,000 − 1,000 = 1,000 > 0.
        // x = (d + 0) / (1/U + r) = 1,000 / (4/4500) = 1,125,000 원.
        // 받는 USDT = x/U − 0 = 1,125,000 / 1,500 = 750.  이동 뒤 원화 = 9,000,000 − 1,125,000 = 7,875,000.
        // 검산: 7,875,000 / 4500 = 1,750 = 1,000 + 750.  컷오프: 1,125,000 ≥ 7,875,000 × 0.005 = 39,375.
        val plan = plan("9000000", "1000")

        assertThat(plan).isInstanceOf(BoxTransferPlan.ToBinance::class.java)
        plan as BoxTransferPlan.ToBinance
        assertThat(plan.krw).isEqualByComparingTo("1125000")
        assertThat(plan.usdtReceived).isEqualByComparingTo("750.00")
        assertThat(plan.entryKrw).isEqualByComparingTo("7875000")
        assertThat(plan.bithumbKrw).isEqualByComparingTo("9000000")
        assertThat(plan.binanceUsdt).isEqualByComparingTo("1000")
        assertThat(plan.krw.scale()).isZero()
        assertThat(plan.usdtReceived.scale()).isEqualTo(2)
    }

    @Test
    fun `(b) Binance 쪽이 많으면 USDT 를 빗썸으로 보낸다 - fee 0`() {
        // KRW 900,000 · USDT 1,000.  d = 900,000/4500 − 1,000 = 200 − 1,000 = −800 < 0.
        // y = (−d + 0) / (1 + U·r) = 800 / (1 + 1500/4500) = 800 / (4/3) = 600 USDT.
        // 받는 원화 = (y − 0)·U = 600 × 1,500 = 900,000.  이동 뒤 원화 = 900,000 + 900,000 = 1,800,000.
        // 검산: 1,800,000 / 4500 = 400 = 1,000 − 600.
        val plan = plan("900000", "1000")

        assertThat(plan).isInstanceOf(BoxTransferPlan.ToBithumb::class.java)
        plan as BoxTransferPlan.ToBithumb
        assertThat(plan.usdt).isEqualByComparingTo("600.00")
        assertThat(plan.krwReceived).isEqualByComparingTo("900000")
        assertThat(plan.entryKrw).isEqualByComparingTo("1800000")
        assertThat(plan.bithumbKrw).isEqualByComparingTo("900000")
        assertThat(plan.binanceUsdt).isEqualByComparingTo("1000")
        assertThat(plan.usdt.scale()).isEqualTo(2)
        assertThat(plan.krwReceived.scale()).isZero()
    }

    @Test
    fun `(c) 이동액이 진입 금액의 0_5 퍼센트 미만이면 이동 불필요`() {
        // KRW 9,000,000 · USDT 1,990.  d = 2,000 − 1,990 = 10.  x = 10 / (4/4500) = 11,250 원.
        // 이동 뒤 원화 = 8,988,750, 0.5% = 44,943.75 > 11,250 → NotNeeded, 진입 금액은 잔고 그대로 9,000,000.
        val plan = plan("9000000", "1990")

        assertThat(plan).isEqualTo(
            BoxTransferPlan.NotNeeded(BigDecimal("9000000"), BigDecimal("9000000"), BigDecimal("1990")),
        )
        assertThat((plan as BoxTransferPlan.NotNeeded).entryKrw).isEqualByComparingTo("9000000")
    }

    @Test
    fun `fee 가 있으면 받는 쪽에서만 fee 를 빼고 균형식을 푼다 - 원화를 보내는 경우`() {
        // fee = 2 USDT.  KRW 9,000,000 · USDT 1,000.  d = 1,000 > 0 (수수료 전 불균형).
        // x = (d + fee) / (1/U + r) = 1,002 / (4/4500) = 1,002 × 1,125 = 1,127,250 원.
        // 받는 USDT = x/U − fee = 751.5 − 2 = 749.5.  이동 뒤 원화 = 9,000,000 − 1,127,250 = 7,872,750.
        // 검산: 7,872,750 / 4500 = 1,749.5 = 1,000 + 749.5.
        val plan = plan("9000000", "1000", BoxSignalSettings(transferFeeUsdt = BigDecimal("2")))

        plan as BoxTransferPlan.ToBinance
        assertThat(plan.krw).isEqualByComparingTo("1127250")
        assertThat(plan.usdtReceived).isEqualByComparingTo("749.50")
        assertThat(plan.entryKrw).isEqualByComparingTo("7872750")
    }

    @Test
    fun `fee 가 있으면 받는 쪽에서만 fee 를 빼고 균형식을 푼다 - USDT 를 보내는 경우`() {
        // fee = 2 USDT.  KRW 900,000 · USDT 1,000.  d = −800 < 0.
        // y = (−d + fee·U·r) / (1 + U·r) = (800 + 2 × 1/3) / (4/3) = 800.6667 × 0.75 = 600.5 USDT.
        // 받는 원화 = (y − fee)·U = 598.5 × 1,500 = 897,750.  이동 뒤 원화 = 900,000 + 897,750 = 1,797,750.
        // 검산: USDT 1,000 − 600.5 = 399.5 = 1,797,750 / 4500.
        val plan = plan("900000", "1000", BoxSignalSettings(transferFeeUsdt = BigDecimal("2")))

        plan as BoxTransferPlan.ToBithumb
        assertThat(plan.usdt).isEqualByComparingTo("600.50")
        assertThat(plan.krwReceived).isEqualByComparingTo("897750")
        assertThat(plan.entryKrw).isEqualByComparingTo("1797750")
    }

    @Test
    fun `d 가 정확히 0 이면 fee 가 있어도 이동 불필요 - d == 0 분기`() {
        // K = 100, F = 60, L = 3 → r = 60/300 = 0.2 로 정확히 표현된다. KRW 10,000 · USDT 2,000: d = 2,000 − 2,000 = 0.
        val settings = BoxSignalSettings(transferFeeUsdt = BigDecimal("2"))
        val plan = plan("10000", "2000", settings, korea = BigDecimal("100"), foreign = BigDecimal("60"))

        assertThat(plan).isEqualTo(
            BoxTransferPlan.NotNeeded(BigDecimal("10000"), BigDecimal("10000"), BigDecimal("2000")),
        )
    }

    @Test
    fun `원화 쪽이 많아도 수수료를 빼면 받는 USDT 가 0 이하이면 이동 불필요 - ToBinance received 분기`() {
        // fee = 3,000. KRW 9,000,000 · USDT 1,500. d = 2,000 − 1,500 = 500.
        // x = (500 + 3,000) × 1,125 = 3,937,500 ≤ KRW(보유 초과 아님), 컷오프: 3,937,500 ≥ 5,062,500 × 0.005 (통과).
        // 받는 USDT = 3,937,500 / 1,500 − 3,000 = 2,625 − 3,000 = −375 ≤ 0 → 이 분기만 단독으로 탄다.
        // 참고: ToBinance 의 x > krw 분기는 이 식에서 received ≤ 0 일 때만 참이 되어(usdt ≥ 0 이면 항상 received ≤ 0 을
        // 함의) 단독으로 타는 입력이 없다. 중복 방어 조건이다.
        val plan = plan("9000000", "1500", BoxSignalSettings(transferFeeUsdt = BigDecimal("3000")))

        assertThat(plan).isEqualTo(
            BoxTransferPlan.NotNeeded(BigDecimal("9000000"), BigDecimal("9000000"), BigDecimal("1500")),
        )
    }

    @Test
    fun `보내야 할 원화가 보유 원화를 넘으면 이동 불필요 - ToBinance x 가 krw 초과 분기`() {
        // fee = 10,000 USDT. KRW 9,000,000 · USDT 1,000. d = 1,000. x = 11,000 × 1,125 = 12,375,000 > KRW 9,000,000.
        // (이 입력은 received = 8,250 − 10,000 < 0 도 함께 참이다 - 위 테스트 주석의 함의 관계.)
        val plan = plan("9000000", "1000", BoxSignalSettings(transferFeeUsdt = BigDecimal("10000")))

        assertThat(plan).isInstanceOf(BoxTransferPlan.NotNeeded::class.java)
    }

    @Test
    fun `USDT 쪽이 많아도 수수료를 빼면 받는 USDT 가 0 이하이면 이동 불필요 - ToBithumb receivedUsdt 분기`() {
        // fee = 1,000. KRW 900,000 · USDT 1,000. d = −800. ur = 1/3.
        // y = (800 + 1,000/3) / (4/3) = 850 ≤ USDT 1,000 (보유 초과 아님). 받는 USDT = 850 − 1,000 = −150 ≤ 0.
        val plan = plan("900000", "1000", BoxSignalSettings(transferFeeUsdt = BigDecimal("1000")))

        assertThat(plan).isEqualTo(
            BoxTransferPlan.NotNeeded(BigDecimal("900000"), BigDecimal("900000"), BigDecimal("1000")),
        )
    }

    @Test
    fun `fee 가 있고 r 이 순환소수라 d 가 반올림 잔차로 음수가 되어도 이동 불필요`() {
        // KRW 9,000,000 · USDT 2,000, r = 1/4500 은 DECIMAL64 로 정확히 표현되지 않아 d ≈ −2e-13 이 된다.
        // 따라서 ToBithumb 의 receivedUsdt = y − fee ≤ 0 분기를 탄다(정확한 d == 0 은 위 테스트가 검증).
        val plan = plan("9000000", "2000", BoxSignalSettings(transferFeeUsdt = BigDecimal("2")))

        assertThat(plan).isEqualTo(
            BoxTransferPlan.NotNeeded(BigDecimal("9000000"), BigDecimal("9000000"), BigDecimal("2000")),
        )
    }

    @Test
    fun `0_5 퍼센트 컷오프 바로 아래는 이동 불필요`() {
        // KRW 9,000,000 · USDT 1,960.2.  d = 2,000 − 1,960.2 = 39.8.  x = 39.8 × 1,125 = 44,775 원.
        // 이동 뒤 원화 = 8,955,225, 0.5% = 44,776.125 > 44,775 → NotNeeded.
        val plan = plan("9000000", "1960.20")

        assertThat(plan).isInstanceOf(BoxTransferPlan.NotNeeded::class.java)
    }

    @Test
    fun `0_5 퍼센트 컷오프 바로 위는 이동한다`() {
        // KRW 9,000,000 · USDT 1,960.19.  d = 39.81.  x = 39.81 × 1,125 = 44,786.25 원.
        // 이동 뒤 원화 = 8,955,213.75, 0.5% = 44,776.06875 ≤ 44,786.25 → 이동.
        // 받는 USDT = 44,786.25 / 1,500 = 29.8575 → 29.86.  반올림: 원 44,786(.25), 진입 8,955,214(.75).
        val plan = plan("9000000", "1960.19")

        plan as BoxTransferPlan.ToBinance
        assertThat(plan.krw).isEqualByComparingTo("44786")
        assertThat(plan.usdtReceived).isEqualByComparingTo("29.86")
        assertThat(plan.entryKrw).isEqualByComparingTo("8955214")
    }

    @Test
    fun `항등식 - 이동 뒤 빗썸 원화는 q·K 이고 Binance USDT 는 q·F÷L 이다`() {
        val korea = BigDecimal("151234567.89")
        val foreign = BigDecimal("98765.4321")
        val price = BigDecimal("1432.17")
        val leverage = BigDecimal(3)
        listOf(
            Triple("12345678", "4321.5", "0.8"), // 원화 쪽이 많다
            Triple("1234567", "9876.5", "0.8"), // USDT 쪽이 많다
            Triple("12345678", "4321.5", "0"),
            Triple("1234567", "9876.5", "0"),
        ).forEach { (krw, usdt, fee) ->
            val exact = BoxTransferPlanner.exact(
                BigDecimal(krw),
                BigDecimal(usdt),
                korea,
                foreign,
                price,
                BoxSignalSettings(transferFeeUsdt = BigDecimal(fee)),
            )!!
            val q = exact.entryKrw.divide(korea, MathContext.DECIMAL128)
            val expectedUsdt = q.multiply(foreign).divide(leverage, MathContext.DECIMAL128)
            // 원화 쪽은 입력과 이동량에서 독립적으로 계산한다(exact.entryKrw 를 그대로 쓰지 않는다).
            val feeAmount = BigDecimal(fee)
            val expectedKrwAfter = if (exact.toBinance) {
                BigDecimal(krw).subtract(exact.moved)
            } else {
                BigDecimal(krw).add(exact.moved.subtract(feeAmount).multiply(price))
            }

            assertThat(relativeError(expectedKrwAfter, q.multiply(korea))).`as`("KRW $krw/$usdt/$fee").isLessThan(TOLERANCE)
            assertThat(relativeError(exact.usdtAfter, expectedUsdt)).`as`("USDT $krw/$usdt/$fee").isLessThan(TOLERANCE)
        }
    }

    @Test
    fun `잔고·가격이 없으면 Unavailable 이고 예외가 없다`() {
        assertThat(plan(null, "1000")).isEqualTo(BoxTransferPlan.Unavailable)
        assertThat(plan("9000000", null)).isEqualTo(BoxTransferPlan.Unavailable)
        assertThat(plan("9000000", "1000", price = null)).isEqualTo(BoxTransferPlan.Unavailable)
        assertThat(plan("9000000", "1000", korea = null)).isEqualTo(BoxTransferPlan.Unavailable)
        assertThat(plan("9000000", "1000", foreign = null)).isEqualTo(BoxTransferPlan.Unavailable)
    }

    @Test
    fun `K·F·U 가 0 이하이거나 잔고가 음수이면 Unavailable`() {
        assertThat(plan("9000000", "1000", korea = BigDecimal.ZERO)).isEqualTo(BoxTransferPlan.Unavailable)
        assertThat(plan("9000000", "1000", korea = BigDecimal("-1"))).isEqualTo(BoxTransferPlan.Unavailable)
        assertThat(plan("9000000", "1000", foreign = BigDecimal.ZERO)).isEqualTo(BoxTransferPlan.Unavailable)
        assertThat(plan("9000000", "1000", foreign = BigDecimal("-1"))).isEqualTo(BoxTransferPlan.Unavailable)
        assertThat(plan("9000000", "1000", price = BigDecimal.ZERO)).isEqualTo(BoxTransferPlan.Unavailable)
        assertThat(plan("9000000", "1000", price = BigDecimal("-1"))).isEqualTo(BoxTransferPlan.Unavailable)
        assertThat(plan("-1", "1000")).isEqualTo(BoxTransferPlan.Unavailable)
        assertThat(plan("9000000", "-0.01")).isEqualTo(BoxTransferPlan.Unavailable)
    }

    @Test
    fun `잔고가 0 이면 계산하되 예외가 없다`() {
        // 둘 다 0: d = 0 → NotNeeded.  원화만 0: d = −USDT < 0 이라 USDT 를 보내는 쪽으로 계산된다.
        assertThat(plan("0", "0")).isInstanceOf(BoxTransferPlan.NotNeeded::class.java)
        // KRW 0 · USDT 1,000: y = 1,000 / (4/3) = 750 USDT → 받는 원화 1,125,000.  검산: 1,125,000/4500 = 250 = 1,000 − 750.
        val plan = plan("0", "1000")
        plan as BoxTransferPlan.ToBithumb
        assertThat(plan.usdt).isEqualByComparingTo("750.00")
        assertThat(plan.krwReceived).isEqualByComparingTo("1125000")
        assertThat(plan.entryKrw).isEqualByComparingTo("1125000")
    }

    @Test
    fun `toString 에는 금액이 없다`() {
        val toBinance = plan("9000000", "1000")
        val toBithumb = plan("900000", "1000")
        val notNeeded = plan("9000000", "1990")

        listOf(toBinance, toBithumb, notNeeded).forEach {
            assertThat(it.toString()).doesNotContainPattern("\\d")
        }
    }

    private fun relativeError(actual: BigDecimal, expected: BigDecimal): BigDecimal =
        actual.subtract(expected).abs().divide(expected.abs(), MathContext.DECIMAL128)

    private companion object {
        val TOLERANCE = BigDecimal("1e-9")
    }
}
