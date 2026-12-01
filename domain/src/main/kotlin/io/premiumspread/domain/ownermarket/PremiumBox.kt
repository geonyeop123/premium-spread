package io.premiumspread.domain.ownermarket

import io.premiumspread.domain.market.MarketPair
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/** 박스 한 단(entry·mid·exit). [percentile] 은 (0,1) 의 백분위, [value] 는 그 백분위의 김프(%) 값. */
data class BoxLevel(val percentile: BigDecimal, val value: BigDecimal)

/**
 * 하루 한 번 저장하는 30일 김프 박스 기준선(#159 design B1). 입력 구간은 `[windowFrom, windowTo)` =
 * `[boxDate − windowDays 00:00, boxDate 00:00)` (zone 기준). 저장된 행은 다시 계산하지 않는다.
 */
data class PremiumBox(
    val pair: MarketPair,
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
    init {
        require(windowFrom < windowTo) { "box window must have from < to." }
        require(
            entry.percentile > BigDecimal.ZERO &&
                entry.percentile < mid.percentile &&
                mid.percentile < exit.percentile &&
                exit.percentile < BigDecimal.ONE,
        ) { "box percentiles must satisfy 0 < entry < mid < exit < 1." }
        require(low <= entry.value && entry.value <= mid.value && mid.value <= exit.value && exit.value <= high) {
            "box values must satisfy low <= entry <= mid <= exit <= high."
        }
        require(sampleCount >= 1) { "box sampleCount must be at least 1." }
        require(sampleCount <= expectedCount) { "box sampleCount must not exceed expectedCount." }
    }
}

/**
 * 박스 계산 설정(#159 design B11, `owner-alert.market.box.*`). 백분위는 저장 컬럼 DECIMAL(4,3) 에 맞춰 소수 3자리까지.
 * [expectedCount] = windowDays × 1440 (분봉 기대 개수).
 */
data class PremiumBoxSettings(
    val windowDays: Int = 30,
    val entryPercentile: BigDecimal = BigDecimal("0.30"),
    val midPercentile: BigDecimal = BigDecimal("0.50"),
    val exitPercentile: BigDecimal = BigDecimal("0.80"),
    val minEvidence: BigDecimal = BigDecimal("0.8"),
    val computeAt: LocalTime = LocalTime.of(0, 5),
    val computeDeadline: LocalTime = LocalTime.of(1, 0),
) {
    init {
        require(windowDays >= 1) { "box windowDays must be at least 1." }
        require(
            entryPercentile > BigDecimal.ZERO &&
                entryPercentile < midPercentile &&
                midPercentile < exitPercentile &&
                exitPercentile < BigDecimal.ONE,
        ) { "box percentiles must satisfy 0 < entry < mid < exit < 1." }
        val percentiles = listOf(entryPercentile, midPercentile, exitPercentile)
        require(percentiles.all { it.stripTrailingZeros().scale() <= MAX_PERCENTILE_SCALE }) {
            "box percentiles must have at most 3 decimal places."
        }
        require(minEvidence > BigDecimal.ZERO && minEvidence <= BigDecimal.ONE) { "box minEvidence must be in (0, 1]." }
        require(computeAt < computeDeadline) { "box computeAt must be before computeDeadline." }
    }

    val expectedCount: Int get() = windowDays * MINUTES_PER_DAY

    private companion object {
        const val MAX_PERCENTILE_SCALE = 3
        const val MINUTES_PER_DAY = 1440
    }
}

/** 한 회차 박스 계산 결과(#159 design B3). Computed 가 아니면 저장하지 않는다. */
sealed interface BoxOutcome {
    data class Computed(val box: PremiumBox) : BoxOutcome

    /** 입력 구간의 마지막 분(D 00:00 − 1분) 분봉이 없다 — 표본 수와 무관하게 우선한다. */
    data object LastMinuteMissing : BoxOutcome

    /** 표본 [actual] 이 ⌈[expected] × minEvidence⌉ 보다 적다. */
    data class InsufficientEvidence(val actual: Int, val expected: Int) : BoxOutcome
}

/** 박스 기준선 저장소. DB 가 정본이다. */
interface PremiumBoxStore {
    /** (pair, boxDate) 행. 다른 MarketPair 행으로 대체하지 않는다. 없으면 null. */
    fun find(pair: MarketPair, boxDate: LocalDate): PremiumBox?

    /**
     * 같은 (pair, boxDate) 행이 없을 때만 저장하고 true. 기존 행은 절대 갱신하지 않는다.
     * 유일키 경합의 패자(이미 행이 있음)는 false 를 돌려준다. 그 밖의 오류는 삼키지 않고 던진다.
     */
    fun saveIfAbsent(box: PremiumBox): Boolean

    /**
     * [pair] 의 `[from, to)` 구간 박스를 boxDate 오름차순으로 돌려준다. 다른 MarketPair 행은 섞지 않는다.
     * `from == to` 면 빈 목록이고 `from > to` 면 [IllegalArgumentException]. 구간 안에 손상 행이 하나라도 있으면
     * 부분 결과를 돌려주지 않고 예외를 던진다.
     */
    fun findRange(pair: MarketPair, from: LocalDate, to: LocalDate): List<PremiumBox>
}
