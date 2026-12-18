package io.premiumspread.domain.premium.backfill

import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.premium.PremiumPolicy
import io.premiumspread.domain.ticker.Symbol
import java.math.BigDecimal
import java.time.Instant
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class BackfillMinuteBarsTest {
    private val pair = MarketPair.default(Symbol("BTC"))
    private val base = Instant.parse("2026-12-10T00:00:00Z")

    private fun m(minute: Long): Instant = base.plusSeconds(minute * 60)

    private fun candle(minute: Long, open: String, high: String, low: String, close: String) =
        SourceCandle(m(minute), BigDecimal(open), BigDecimal(high), BigDecimal(low), BigDecimal(close))

    private fun flat(minute: Long, price: String) = candle(minute, price, price, price, price)

    private fun fx(minute: Long, rate: String) = FxPoint(m(minute), BigDecimal(rate))

    private fun build(gap: MinuteGap, korea: List<SourceCandle>, foreign: List<SourceCandle>, rates: List<FxPoint>) =
        BackfillMinuteBars.build(pair, gap, PremiumSourceHistory(korea, foreign, rates), flatFillMaxMinutes = 5)

    @Test
    fun `네 쌍 김프로 open high low close avg를 내고 count는 4다`() {
        val bars = build(
            MinuteGap(m(0), m(1)),
            korea = listOf(candle(0, "1010", "1020", "990", "1005")),
            foreign = listOf(flat(0, "1")),
            rates = listOf(fx(-1, "1000")),
        )

        assertThat(bars).hasSize(1)
        val bar = bars.single()
        assertThat(bar.pair).isEqualTo(pair)
        assertThat(bar.observedAt).isEqualTo(m(0))
        assertThat(bar.open).isEqualByComparingTo("1.0000")
        assertThat(bar.high).isEqualByComparingTo("2.0000")
        assertThat(bar.low).isEqualByComparingTo("-1.0000")
        assertThat(bar.close).isEqualByComparingTo("0.5000")
        assertThat(bar.avg).isEqualTo(BigDecimal("0.6250"))
        assertThat(bar.count).isEqualTo(BackfillMinuteBars.SAMPLE_COUNT).isEqualTo(4)
        assertThat(bar.fxRate).isEqualTo(BigDecimal("1000.0000"))
    }

    @Test
    fun `각 쌍 김프는 PremiumPolicy 저장값과 같고 환율은 4자리 HALF_UP으로 남긴다`() {
        val korea = candle(0, "145012000", "145100500", "144900000", "145050000")
        val foreign = candle(0, "99800.1", "99850.7", "99790.3", "99820.9")
        val rate = "1449.87655"

        val bar = build(MinuteGap(m(0), m(1)), listOf(korea), listOf(foreign), listOf(fx(0, rate))).single()

        fun expected(k: BigDecimal, f: BigDecimal) = PremiumPolicy.calculate(k, f, BigDecimal(rate)).storagePremiumRate
        val open = expected(korea.open, foreign.open)
        val high = expected(korea.high, foreign.high)
        val low = expected(korea.low, foreign.low)
        val close = expected(korea.close, foreign.close)
        assertThat(bar.open).isEqualTo(open)
        assertThat(bar.close).isEqualTo(close)
        assertThat(bar.high).isEqualTo(listOf(open, high, low, close).max())
        assertThat(bar.low).isEqualTo(listOf(open, high, low, close).min())
        assertThat(bar.avg).isEqualTo(
            (open + high + low + close).divide(BigDecimal(4), 4, java.math.RoundingMode.HALF_UP),
        )
        assertThat(bar.fxRate).isEqualTo(BigDecimal("1449.8766"))
    }

    @Test
    fun `환율은 그 분까지 관측된 마지막 값을 쓰고 앞에 값이 없으면 첫 값을 쓴다`() {
        val bars = build(
            MinuteGap(m(0), m(4)),
            korea = (0L..3L).map { flat(it, "1010") },
            foreign = (0L..3L).map { flat(it, "1") },
            rates = listOf(fx(2, "1000"), fx(3, "2000")),
        )

        assertThat(bars.map { it.fxRate }).containsExactly(
            BigDecimal("1000.0000"),
            BigDecimal("1000.0000"),
            BigDecimal("1000.0000"),
            BigDecimal("2000.0000"),
        )
    }

    @Test
    fun `한국 거래소 연속 결측이 5분이면 직전 종가로 평탄하게 채운다`() {
        val bars = build(
            MinuteGap(m(1), m(7)),
            korea = listOf(candle(0, "1000", "1030", "990", "1010"), flat(6, "1020")),
            foreign = (0L..6L).map { flat(it, "1") },
            rates = listOf(fx(0, "1000")),
        )

        assertThat(bars.map { it.observedAt }).containsExactly(m(1), m(2), m(3), m(4), m(5), m(6))
        bars.take(5).forEach { bar ->
            assertThat(bar.open).isEqualByComparingTo("1.0000")
            assertThat(bar.high).isEqualByComparingTo("1.0000")
            assertThat(bar.low).isEqualByComparingTo("1.0000")
            assertThat(bar.close).isEqualByComparingTo("1.0000")
            assertThat(bar.count).isEqualTo(4)
        }
        assertThat(bars.last().close).isEqualByComparingTo("2.0000")
    }

    @Test
    fun `한국 거래소 연속 결측이 6분이면 그 분들은 봉을 만들지 않는다`() {
        val bars = build(
            MinuteGap(m(1), m(8)),
            korea = listOf(flat(0, "1010"), flat(7, "1010")),
            foreign = (0L..7L).map { flat(it, "1") },
            rates = listOf(fx(0, "1000")),
        )

        assertThat(bars.map { it.observedAt }).containsExactly(m(7))
    }

    @Test
    fun `공백 앞에서 시작한 한국 거래소 결측도 연속 길이에 센다`() {
        val bars = build(
            MinuteGap(m(1), m(4)),
            korea = listOf(flat(-3, "1010")),
            foreign = (-3L..3L).map { flat(it, "1") },
            rates = listOf(fx(-3, "1000")),
        )

        assertThat(bars).isEmpty()
    }

    @Test
    fun `직전 한국 거래소 봉이 없으면 채우지 않는다`() {
        val bars = build(
            MinuteGap(m(0), m(3)),
            korea = listOf(flat(2, "1010")),
            foreign = (0L..2L).map { flat(it, "1") },
            rates = listOf(fx(0, "1000")),
        )

        assertThat(bars.map { it.observedAt }).containsExactly(m(2))
    }

    @Test
    fun `해외 거래소 봉이 없는 분은 건너뛴다`() {
        val bars = build(
            MinuteGap(m(0), m(3)),
            korea = (0L..2L).map { flat(it, "1010") },
            foreign = listOf(flat(0, "1"), flat(2, "1")),
            rates = listOf(fx(0, "1000")),
        )

        assertThat(bars.map { it.observedAt }).containsExactly(m(0), m(2))
    }

    @Test
    fun `공백 밖 원천 봉으로는 봉을 만들지 않는다`() {
        val bars = build(
            MinuteGap(m(1), m(2)),
            korea = (0L..3L).map { flat(it, "1010") },
            foreign = (0L..3L).map { flat(it, "1") },
            rates = listOf(fx(0, "1000")),
        )

        assertThat(bars.map { it.observedAt }).containsExactly(m(1))
    }

    @Test
    fun `환율 관측이 하나도 없으면 예외다`() {
        assertThatThrownBy {
            build(MinuteGap(m(0), m(1)), listOf(flat(0, "1010")), listOf(flat(0, "1")), emptyList())
        }.isInstanceOf(IllegalStateException::class.java)
    }
}
