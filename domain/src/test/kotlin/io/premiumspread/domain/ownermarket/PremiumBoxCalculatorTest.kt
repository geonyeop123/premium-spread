package io.premiumspread.domain.ownermarket

import io.premiumspread.domain.aggregation.AggregationZone
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.premium.PremiumAggregationSnapshot
import io.premiumspread.domain.ticker.Exchange
import io.premiumspread.domain.ticker.Symbol
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class PremiumBoxCalculatorTest {
    private val zone = ZoneId.of("Asia/Seoul")
    private val pair = MarketPair.default(Symbol("BTC"))
    private val day = LocalDate.parse("2026-12-01")
    private val now = Instant.parse("2026-11-30T15:05:00Z")
    private val settings = PremiumBoxSettings()

    private fun bd(value: String) = BigDecimal(value)

    private fun list(vararg values: String) = values.map(::bd)

    private fun minute(at: Instant, close: BigDecimal, marketPair: MarketPair = pair) =
        PremiumAggregationSnapshot(marketPair, close, close, close, close, close, 1, at)

    private val ps = listOf("0", "0.3", "0.5", "0.8", "1")

    private fun percentiles(sorted: List<BigDecimal>): List<String> =
        ps.map { PremiumBoxCalculator.percentile(sorted, bd(it)).toPlainString() }

    // 기대값 생성 명령 (numpy 2.x, method="linear" = 기본값):
    // uv run --with numpy python -c "
    // import numpy as np
    // S={'one':[2.1234],'odd':[1.0000,1.2500,1.5000,2.0000,2.2500,3.1000,3.3333],
    //    'even':[-0.5000,0.1234,0.5000,0.9999,1.2345,1.5000,2.0001,2.5000,3.0000,4.4444],
    //    'unsorted':[3.0001,-1.2500,0.7777,2.5000,0.7777,1.1111]}
    // for k,v in S.items(): print(k,[f'{np.percentile(v,p*100,method=\"linear\"):.6f}' for p in (0,0.3,0.5,0.8,1)])"
    // one ['2.123400', '2.123400', '2.123400', '2.123400', '2.123400']
    // odd ['1.000000', '1.450000', '2.000000', '2.930000', '3.333300']
    // even ['-0.500000', '0.849930', '1.367250', '2.600000', '4.444400']
    // unsorted ['-1.250000', '0.777700', '0.944400', '2.500000', '3.000100']
    // 반올림 경계: np.percentile([0.0,0.0001],12.5) = 1.25e-05 → '0.000013'
    @Test
    fun `percentile matches numpy linear for fixed samples`() {
        assertThat(percentiles(list("2.1234")))
            .containsExactly("2.123400", "2.123400", "2.123400", "2.123400", "2.123400")
        assertThat(percentiles(list("1.0000", "1.2500", "1.5000", "2.0000", "2.2500", "3.1000", "3.3333")))
            .containsExactly("1.000000", "1.450000", "2.000000", "2.930000", "3.333300")
        assertThat(
            percentiles(
                list("-0.5000", "0.1234", "0.5000", "0.9999", "1.2345", "1.5000", "2.0001", "2.5000", "3.0000", "4.4444"),
            ),
        ).containsExactly("-0.500000", "0.849930", "1.367250", "2.600000", "4.444400")
        assertThat(PremiumBoxCalculator.percentile(list("0.0000", "0.0001"), bd("0.125")).toPlainString())
            .isEqualTo("0.000013")
    }

    @Test
    fun `unsorted minutes give numpy linear box values`() {
        // 위 numpy 명령의 'unsorted' 표본. compute 는 받은 순서와 무관하게 close 를 정렬해 백분위를 낸다.
        val oneDay = PremiumBoxSettings(windowDays = 1, minEvidence = bd("0.004")) // ceil(1440 × 0.004) = 6
        val window = PremiumBoxCalculator.window(day, oneDay, zone)
        val last = window.to.minus(Duration.ofMinutes(1))
        val minutes = listOf(
            minute(window.from.plus(Duration.ofMinutes(10)), bd("3.0001")),
            minute(last, bd("-1.2500")),
            minute(window.from, bd("0.7777")),
            minute(window.from.plus(Duration.ofMinutes(500)), bd("2.5000")),
            minute(window.from.plus(Duration.ofMinutes(3)), bd("0.7777")),
            minute(window.from.plus(Duration.ofMinutes(77)), bd("1.1111")),
        )

        val box = (PremiumBoxCalculator.compute(pair, day, minutes, oneDay, zone, now) as BoxOutcome.Computed).box

        assertThat(box.low.toPlainString()).isEqualTo("-1.2500")
        assertThat(box.entry).isEqualTo(BoxLevel(bd("0.30"), bd("0.777700")))
        assertThat(box.mid).isEqualTo(BoxLevel(bd("0.50"), bd("0.944400")))
        assertThat(box.exit).isEqualTo(BoxLevel(bd("0.80"), bd("2.500000")))
        assertThat(box.high.toPlainString()).isEqualTo("3.0001")
        assertThat(box.sampleCount).isEqualTo(6)
        assertThat(box.expectedCount).isEqualTo(1440)
        assertThat(box.pair).isEqualTo(pair)
        assertThat(box.boxDate).isEqualTo(day)
        assertThat(box.windowFrom).isEqualTo(window.from)
        assertThat(box.windowTo).isEqualTo(window.to)
        assertThat(box.computedAt).isEqualTo(now)
    }

    @Test
    fun `percentile rejects empty, out of range p and unsorted input`() {
        assertThatThrownBy { PremiumBoxCalculator.percentile(emptyList(), bd("0.5")) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { PremiumBoxCalculator.percentile(list("1"), bd("-0.001")) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { PremiumBoxCalculator.percentile(list("1"), bd("1.001")) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { PremiumBoxCalculator.percentile(list("2", "1"), bd("0.5")) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    /** 구간 끝에서부터 [count] 개 분봉 — 마지막 분(D 00:00 − 1분)을 항상 포함한다. */
    private fun trailingMinutes(count: Int): List<PremiumAggregationSnapshot> {
        val window = PremiumBoxCalculator.window(day, settings, zone)
        return (1..count).map { back ->
            minute(window.to.minus(Duration.ofMinutes(back.toLong())), BigDecimal.valueOf((back % 500).toLong(), 2))
        }
    }

    @Test
    fun `insufficient at 34559 of 43200 and computed at 34560`() {
        assertThat(PremiumBoxCalculator.compute(pair, day, trailingMinutes(34_559), settings, zone, now))
            .isEqualTo(BoxOutcome.InsufficientEvidence(actual = 34_559, expected = 43_200))

        val computed = PremiumBoxCalculator.compute(pair, day, trailingMinutes(34_560), settings, zone, now)
        assertThat(computed).isInstanceOf(BoxOutcome.Computed::class.java)
        val box = (computed as BoxOutcome.Computed).box
        assertThat(box.sampleCount).isEqualTo(34_560)
        assertThat(box.expectedCount).isEqualTo(43_200)
    }

    @Test
    fun `last minute missing wins over sufficient sample`() {
        val window = PremiumBoxCalculator.window(day, settings, zone)
        val withoutLast = (2..43_200).map { back ->
            minute(window.to.minus(Duration.ofMinutes(back.toLong())), bd("1.0000"))
        }

        assertThat(PremiumBoxCalculator.compute(pair, day, withoutLast, settings, zone, now))
            .isEqualTo(BoxOutcome.LastMinuteMissing)
        assertThat(PremiumBoxCalculator.compute(pair, day, emptyList(), settings, zone, now))
            .isEqualTo(BoxOutcome.LastMinuteMissing)
    }

    @Test
    fun `window is 30 days before day midnight in KST`() {
        val march = PremiumBoxCalculator.window(LocalDate.parse("2026-03-01"), settings, zone)
        // 2026-03-01 − 30일 = 2026-01-30 (2월 28일). KST 00:00 = 전날 15:00Z.
        assertThat(march.from).isEqualTo(Instant.parse("2026-01-29T15:00:00Z"))
        assertThat(march.to).isEqualTo(Instant.parse("2026-02-28T15:00:00Z"))
        assertThat(march.zone).isEqualTo(AggregationZone.DEFAULT)

        val december = PremiumBoxCalculator.window(day, settings, zone)
        assertThat(december.from).isEqualTo(Instant.parse("2026-10-31T15:00:00Z"))
        assertThat(december.to).isEqualTo(Instant.parse("2026-11-30T15:00:00Z"))
    }

    @Test
    fun `rejects minutes of another pair`() {
        val other = MarketPair(Symbol("BTC"), Exchange.UPBIT, Exchange.BINANCE)
        val window = PremiumBoxCalculator.window(day, settings, zone)
        val minutes = trailingMinutes(34_560) + minute(window.from, bd("1.0000"), other)

        assertThatThrownBy { PremiumBoxCalculator.compute(pair, day, minutes, settings, zone, now) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `rejects minutes outside the window`() {
        val window = PremiumBoxCalculator.window(day, settings, zone)
        val atTo = trailingMinutes(34_560) + minute(window.to, bd("1.0000"))
        val beforeFrom = trailingMinutes(34_560) + minute(window.from.minusSeconds(60), bd("1.0000"))

        assertThatThrownBy { PremiumBoxCalculator.compute(pair, day, atTo, settings, zone, now) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { PremiumBoxCalculator.compute(pair, day, beforeFrom, settings, zone, now) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }
}
