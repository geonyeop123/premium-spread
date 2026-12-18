package io.premiumspread.domain.premium.backfill

import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.premium.PremiumAggregationSnapshot
import io.premiumspread.domain.ticker.Symbol
import java.math.BigDecimal
import java.time.Instant
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class PremiumRollupTest {
    private val pair = MarketPair.default(Symbol("BTC"))
    private val base = Instant.parse("2026-12-10T03:00:00Z")

    private fun bar(minute: Long, open: String, high: String, low: String, close: String, avg: String, count: Int, fx: String?) =
        PremiumAggregationSnapshot(
            pair = pair,
            high = BigDecimal(high),
            low = BigDecimal(low),
            open = BigDecimal(open),
            close = BigDecimal(close),
            avg = BigDecimal(avg),
            count = count,
            observedAt = base.plusSeconds(minute * 60),
            fxRate = fx?.let(::BigDecimal),
        )

    private fun rollup(bars: List<PremiumAggregationSnapshot>): PremiumAggregationSnapshot {
        val rolled = PremiumRollup.of(pair, bars, base)
        assertThat(rolled).isNotNull
        return rolled!!
    }

    @Test
    fun `시간순 첫 봉의 open과 마지막 봉의 close, 최고 최저, 가중 평균을 낸다`() {
        val bars = listOf(
            bar(2, "1.3000", "1.9000", "1.2000", "1.5000", "1.4000", 4, "1450.1200"),
            bar(0, "1.0000", "1.5000", "0.9000", "1.1000", "1.2000", 1, "1449.0000"),
            bar(1, "1.1000", "1.6000", "0.8000", "1.3000", "1.3000", 2, null),
        )

        val rolled = rollup(bars)

        assertThat(rolled.pair).isEqualTo(pair)
        assertThat(rolled.observedAt).isEqualTo(base)
        assertThat(rolled.open).isEqualByComparingTo("1.0000")
        assertThat(rolled.close).isEqualByComparingTo("1.5000")
        assertThat(rolled.high).isEqualByComparingTo("1.9000")
        assertThat(rolled.low).isEqualByComparingTo("0.8000")
        // (1.2*1 + 1.3*2 + 1.4*4) / 7 = 9.4 / 7 = 1.342857… → 1.3429
        assertThat(rolled.avg).isEqualTo(BigDecimal("1.3429"))
        assertThat(rolled.count).isEqualTo(7)
        assertThat(rolled.fxRate).isEqualByComparingTo("1450.1200")
    }

    @Test
    fun `가중 평균은 4자리 HALF_UP이다`() {
        val bars = listOf(
            bar(0, "0", "0", "0", "0", "0.00005", 1, null),
            bar(1, "0", "0", "0", "0", "0.00010", 1, null),
        )

        // 0.00015 / 2 = 0.000075 → 0.0001
        assertThat(rollup(bars).avg).isEqualTo(BigDecimal("0.0001"))
    }

    @Test
    fun `마지막 봉의 환율이 없으면 환율도 없다`() {
        val bars = listOf(
            bar(0, "1", "1", "1", "1", "1", 4, "1450"),
            bar(1, "1", "1", "1", "1", "1", 4, null),
        )

        assertThat(rollup(bars).fxRate).isNull()
    }

    @Test
    fun `봉이 없으면 null이다`() {
        assertThat(PremiumRollup.of(pair, emptyList(), base)).isNull()
    }
}
