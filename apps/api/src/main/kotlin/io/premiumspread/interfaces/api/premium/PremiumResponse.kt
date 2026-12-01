package io.premiumspread.interfaces.api.premium

import io.premiumspread.application.premium.PremiumResult
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

class PremiumResponse private constructor() {
    data class AggregationPage(val data: List<Aggregation>, val hasMore: Boolean)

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
    ) {
        companion object {
            fun from(result: PremiumResult.Aggregation): Aggregation = Aggregation(
                symbol = result.symbol,
                high = result.high,
                low = result.low,
                open = result.open,
                close = result.close,
                avg = result.avg,
                count = result.count,
                observedAt = result.observedAt,
                fxRate = result.fxRate,
            )
        }
    }

    data class Detail(
        val id: Long,
        val symbol: String,
        val koreaTickerId: Long,
        val foreignTickerId: Long,
        val fxTickerId: Long,
        val premiumRate: BigDecimal,
        val observedAt: Instant,
    ) {
        companion object {
            fun from(result: PremiumResult.Detail): Detail = Detail(
                id = result.id,
                symbol = result.symbol,
                koreaTickerId = result.koreaTickerId,
                foreignTickerId = result.foreignTickerId,
                fxTickerId = result.fxTickerId,
                premiumRate = result.premiumRate,
                observedAt = result.observedAt,
            )
        }
    }

    data class Current(
        val symbol: String,
        val premiumRate: BigDecimal,
        val koreaPrice: BigDecimal,
        val foreignPrice: BigDecimal,
        val foreignPriceInKrw: BigDecimal,
        val fxRate: BigDecimal,
        val observedAt: Instant,
    ) {
        companion object {
            fun from(result: PremiumResult.Current): Current = Current(
                symbol = result.symbol,
                premiumRate = result.premiumRate,
                koreaPrice = result.koreaPrice,
                foreignPrice = result.foreignPrice,
                foreignPriceInKrw = result.foreignPriceInKrw,
                fxRate = result.fxRate,
                observedAt = result.observedAt,
            )
        }
    }

    data class BoxRange(val boxes: List<Box>, val missingDates: List<LocalDate>) {
        companion object {
            fun from(result: PremiumResult.BoxRange): BoxRange = BoxRange(
                boxes = result.boxes.map { Box.from(it) },
                missingDates = result.missingDates,
            )
        }
    }

    data class BoxLevel(val percentile: BigDecimal, val value: BigDecimal) {
        companion object {
            fun from(result: PremiumResult.BoxLevel): BoxLevel = BoxLevel(result.percentile, result.value)
        }
    }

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
    ) {
        companion object {
            fun from(result: PremiumResult.Box): Box = Box(
                boxDate = result.boxDate,
                windowFrom = result.windowFrom,
                windowTo = result.windowTo,
                entry = BoxLevel.from(result.entry),
                mid = BoxLevel.from(result.mid),
                exit = BoxLevel.from(result.exit),
                high = result.high,
                low = result.low,
                sampleCount = result.sampleCount,
                expectedCount = result.expectedCount,
                computedAt = result.computedAt,
            )
        }
    }

    data class BoxCurrent(val rate: BigDecimal, val observedAt: Instant, val fresh: Boolean) {
        companion object {
            fun from(result: PremiumResult.BoxCurrent): BoxCurrent =
                BoxCurrent(result.rate, result.observedAt, result.fresh)
        }
    }

    data class BoxPosition(val kind: String, val percentile: Int?) {
        companion object {
            fun from(result: PremiumResult.BoxPosition): BoxPosition = BoxPosition(result.kind, result.percentile)
        }
    }

    data class BoxToday(
        val boxDate: LocalDate,
        val box: Box?,
        val current: BoxCurrent?,
        val position: BoxPosition?,
        val distanceToEntry: BigDecimal?,
        val distanceToExit: BigDecimal?,
    ) {
        companion object {
            fun from(result: PremiumResult.BoxToday): BoxToday = BoxToday(
                boxDate = result.boxDate,
                box = result.box?.let { Box.from(it) },
                current = result.current?.let { BoxCurrent.from(it) },
                position = result.position?.let { BoxPosition.from(it) },
                distanceToEntry = result.distanceToEntry,
                distanceToExit = result.distanceToExit,
            )
        }
    }
}
