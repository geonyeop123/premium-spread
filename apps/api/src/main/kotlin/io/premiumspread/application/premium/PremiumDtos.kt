package io.premiumspread.application.premium

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

class PremiumCriteria private constructor() {
    data class Create(val symbol: String)
    data class FindCurrent(val symbol: String)
    data class FindHistory(val symbol: String, val from: Instant, val to: Instant)
    data class FindAggregation(val symbol: String, val interval: String, val from: Instant, val to: Instant)
    data class FindBoxes(val symbol: String, val from: LocalDate, val to: LocalDate)
    data class FindTodayBox(val symbol: String)
}

class PremiumResult private constructor() {
    data class Detail(
        val id: Long,
        val symbol: String,
        val koreaTickerId: Long,
        val foreignTickerId: Long,
        val fxTickerId: Long,
        val premiumRate: BigDecimal,
        val observedAt: Instant,
    )

    data class Details(val items: List<Detail>)

    data class Current(
        val symbol: String,
        val premiumRate: BigDecimal,
        val koreaPrice: BigDecimal,
        val foreignPrice: BigDecimal,
        val foreignPriceInKrw: BigDecimal,
        val fxRate: BigDecimal,
        val observedAt: Instant,
    )

    data class Aggregation(
        val symbol: String,
        val high: BigDecimal,
        val low: BigDecimal,
        val open: BigDecimal,
        val close: BigDecimal,
        val avg: BigDecimal,
        val count: Int,
        val observedAt: Instant,
        val fxRate: BigDecimal?,
    )

    data class AggregationPage(val data: List<Aggregation>, val hasMore: Boolean)

    data class BoxRange(val boxes: List<Box>, val missingDates: List<LocalDate>)

    data class BoxLevel(val percentile: BigDecimal, val value: BigDecimal)

    data class Box(
        val boxDate: LocalDate,
        val windowFrom: Instant,
        val windowTo: Instant,
        val entry: BoxLevel,
        val mid: BoxLevel,
        val exit: BoxLevel,
        val high: BigDecimal,
        val low: BigDecimal,
        val sampleCount: Int,
        val expectedCount: Int,
        val computedAt: Instant,
    )

    data class BoxCurrent(val rate: BigDecimal, val observedAt: Instant, val fresh: Boolean)

    /** [kind] 는 WITHIN·ABOVE_HIGH·BELOW_LOW. [percentile] 은 WITHIN 일 때만 있다. */
    data class BoxPosition(val kind: String, val percentile: Int?)

    data class BoxToday(
        val boxDate: LocalDate,
        val box: Box?,
        val current: BoxCurrent?,
        val position: BoxPosition?,
        val distanceToEntry: BigDecimal?,
        val distanceToExit: BigDecimal?,
    )
}
