package io.premiumspread.domain.premium

import io.premiumspread.domain.InvalidPremiumInputException
import io.premiumspread.domain.aggregation.AggregationZone
import io.premiumspread.domain.market.MarketPair
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 김프 조회. 범위는 모두 반열림 `[from,to)`이고, 최대 범위를 넘으면 `to`에서 거꾸로 잘라 최근 구간을 남긴다.
 *
 * - history(원시 row): 24시간
 * - aggregation: 1m 24시간, 1h 30일, 1d 365일. 요청 구간과 **겹치는** 버킷만 준다 —
 *   `floor(from)`부터 `ceil(to)` 전까지다. `to`가 경계에 맞으면 그 시각에 시작하는 버킷은 빠진다.
 *   1d 경계는 [AggregationZone]의 자정이다.
 */
@Service
class PremiumService(private val premiumRepository: PremiumRepository) {
    companion object {
        val HISTORY_MAX_RANGE: Duration = Duration.ofHours(24)

        val AGGREGATION_MAX_RANGE: Map<String, Duration> = mapOf(
            "1m" to Duration.ofHours(24),
            "1h" to Duration.ofDays(30),
            "1d" to Duration.ofDays(365),
        )
    }

    @Transactional(readOnly = true)
    fun findLatest(pair: MarketPair): Premium? = premiumRepository.findLatestByPair(pair)

    @Transactional(readOnly = true)
    fun findLatestSnapshot(pair: MarketPair): PremiumSnapshot? = premiumRepository.findLatestSnapshotByPair(pair)
        ?.also { require(it.pair == pair) { "Premium snapshot pair does not match requested pair." } }

    @Transactional(readOnly = true)
    fun findAll(pair: MarketPair, from: Instant, to: Instant): List<Premium> {
        require(from < to) { "History range must have from < to." }
        return premiumRepository.findAllByPair(pair, maxOf(from, to.minus(HISTORY_MAX_RANGE)), to)
    }

    @Transactional(readOnly = true)
    fun findAggregation(
        pair: MarketPair,
        interval: String,
        from: Instant,
        to: Instant,
        zone: AggregationZone,
    ): List<PremiumAggregationSnapshot> {
        val maxRange = AGGREGATION_MAX_RANGE[interval]
            ?: throw InvalidPremiumInputException("Invalid interval: $interval. Allowed: 1m, 1h, 1d")
        require(from < to) { "Aggregation range must have from < to." }
        val clampedFrom = maxOf(from, to.minus(maxRange))
        val (normalizedFrom, normalizedTo) = normalizeRange(interval, clampedFrom, to, zone)
        return premiumRepository.findAggregationByPair(pair, interval, normalizedFrom, normalizedTo)
            .also { snapshots ->
                require(snapshots.all { it.pair == pair }) {
                    "Premium aggregation snapshot pair does not match requested pair."
                }
            }
    }

    private fun normalizeRange(
        interval: String,
        from: Instant,
        to: Instant,
        zone: AggregationZone,
    ): Pair<Instant, Instant> = when (interval) {
        "1m" -> floorAndCeil(from, to, ChronoUnit.MINUTES)

        "1h" -> floorAndCeil(from, to, ChronoUnit.HOURS)

        "1d" -> {
            val zoneId = zone.zoneId
            val fromStart = from.atZone(zoneId).toLocalDate().atStartOfDay(zoneId).toInstant()
            val toDate = to.atZone(zoneId).toLocalDate()
            val toDayStart = toDate.atStartOfDay(zoneId).toInstant()
            val toEnd = if (toDayStart == to) to else toDate.plusDays(1).atStartOfDay(zoneId).toInstant()
            fromStart to toEnd
        }

        else -> error("Interval validation must run before normalization: $interval")
    }

    private fun floorAndCeil(from: Instant, to: Instant, unit: ChronoUnit): Pair<Instant, Instant> {
        val toFloor = to.truncatedTo(unit)
        return from.truncatedTo(unit) to if (toFloor == to) to else toFloor.plus(1, unit)
    }
}
