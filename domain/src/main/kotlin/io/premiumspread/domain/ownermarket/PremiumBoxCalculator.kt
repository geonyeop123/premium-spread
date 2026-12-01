package io.premiumspread.domain.ownermarket

import io.premiumspread.domain.aggregation.AggregationWindow
import io.premiumspread.domain.aggregation.AggregationZone
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.premium.PremiumAggregationSnapshot
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** 30일 김프 박스의 순수 계산(#159 design B2·B3·B4). */
object PremiumBoxCalculator {
    const val VALUE_SCALE = 6

    /** `[day − windowDays 00:00, day 00:00)` — [zone] 의 자정 기준. */
    fun window(day: LocalDate, settings: PremiumBoxSettings, zone: ZoneId): AggregationWindow = AggregationWindow(
        from = day.minusDays(settings.windowDays.toLong()).atStartOfDay(zone).toInstant(),
        to = day.atStartOfDay(zone).toInstant(),
        zone = AggregationZone.of(zone.id),
    )

    /**
     * numpy `percentile(..., method="linear")` 와 같은 정의. h = (n−1)·p, 값 = s[⌊h⌋] + (s[⌊h⌋+1] − s[⌊h⌋])·(h − ⌊h⌋).
     * 중간 계산은 DECIMAL128, 결과는 scale 6 HALF_UP. [sorted] 는 오름차순이어야 한다.
     */
    fun percentile(sorted: List<BigDecimal>, p: BigDecimal): BigDecimal {
        require(sorted.isNotEmpty()) { "percentile requires at least one value." }
        require(p >= BigDecimal.ZERO && p <= BigDecimal.ONE) { "percentile p must be in [0, 1]." }
        require(sorted.zipWithNext().all { (a, b) -> a <= b }) { "percentile values must be sorted ascending." }
        val n = sorted.size
        val h = BigDecimal(n - 1).multiply(p, MathContext.DECIMAL128)
        val lo = h.setScale(0, RoundingMode.FLOOR).intValueExact()
        val hi = minOf(lo + 1, n - 1)
        val frac = h.subtract(BigDecimal(lo), MathContext.DECIMAL128)
        val value = sorted[lo].add(
            sorted[hi].subtract(sorted[lo], MathContext.DECIMAL128).multiply(frac, MathContext.DECIMAL128),
            MathContext.DECIMAL128,
        )
        return value.setScale(VALUE_SCALE, RoundingMode.HALF_UP)
    }

    /**
     * 판정 순서: (1) 마지막 분 행이 없으면 LastMinuteMissing (2) 표본 < ⌈기대 × minEvidence⌉ 면 InsufficientEvidence
     * (3) Computed. [minutes] 는 포트 계약상 [pair]·입력 구간 안의 행이므로 어긋난 행은 무시하지 않고 거부한다.
     */
    fun compute(
        pair: MarketPair,
        day: LocalDate,
        minutes: List<PremiumAggregationSnapshot>,
        settings: PremiumBoxSettings,
        zone: ZoneId,
        now: Instant,
    ): BoxOutcome {
        val window = window(day, settings, zone)
        require(minutes.all { it.pair == pair }) { "box minutes must belong to the requested market pair." }
        require(minutes.all { it.observedAt >= window.from && it.observedAt < window.to }) {
            "box minutes must lie within the box window."
        }
        val lastMinute = window.to.minus(Duration.ofMinutes(1))
        if (minutes.none { it.observedAt == lastMinute }) return BoxOutcome.LastMinuteMissing

        val expected = settings.expectedCount
        if (!sufficient(minutes.size, expected, settings.minEvidence)) {
            return BoxOutcome.InsufficientEvidence(actual = minutes.size, expected = expected)
        }

        val closes = minutes.map { it.close }.sorted()
        return BoxOutcome.Computed(
            PremiumBox(
                pair = pair,
                boxDate = day,
                windowFrom = window.from,
                windowTo = window.to,
                entry = BoxLevel(settings.entryPercentile, percentile(closes, settings.entryPercentile)),
                mid = BoxLevel(settings.midPercentile, percentile(closes, settings.midPercentile)),
                exit = BoxLevel(settings.exitPercentile, percentile(closes, settings.exitPercentile)),
                high = closes.last(),
                low = closes.first(),
                sampleCount = minutes.size,
                expectedCount = expected,
                computedAt = now,
            ),
        )
    }

    /** actual ≥ ⌈expected × ratio⌉ — BigDecimal 로 정확히 계산한다(부동소수 금지). ratio 0.8 은 `MarketEvidence.sufficient` 와 같다. */
    private fun sufficient(actual: Int, expected: Int, ratio: BigDecimal): Boolean =
        BigDecimal(actual) >= BigDecimal(expected).multiply(ratio).setScale(0, RoundingMode.CEILING)
}
