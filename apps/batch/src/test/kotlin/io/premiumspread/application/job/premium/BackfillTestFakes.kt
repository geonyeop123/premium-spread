package io.premiumspread.application.job.premium

import io.premiumspread.domain.aggregation.AggregationUnit
import io.premiumspread.domain.aggregation.AggregationWindow
import io.premiumspread.domain.aggregation.PremiumAggregatePort
import io.premiumspread.domain.aggregation.PremiumAggregationReadPort
import io.premiumspread.domain.aggregation.PremiumSummaryPeriod
import io.premiumspread.domain.batch.BatchMarket
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.premium.PremiumAggregationSnapshot
import io.premiumspread.domain.premium.backfill.FxPoint
import io.premiumspread.domain.premium.backfill.PremiumBackfillWritePort
import io.premiumspread.domain.premium.backfill.PremiumSourceHistory
import io.premiumspread.domain.premium.backfill.PremiumSourceHistoryPort
import io.premiumspread.domain.premium.backfill.SourceCandle
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant

/**
 * 분봉·시간봉·일봉을 observedAt 으로 들고 있는 단일 스레드 in-memory 저장소.
 * 읽기는 `[from, to)` 이고, 쓰기 실패를 단위·시각별로 주입할 수 있다.
 */
class FakeAggregationStore :
    PremiumAggregationReadPort,
    PremiumAggregatePort,
    PremiumBackfillWritePort {
    val rows: Map<AggregationUnit, MutableMap<Instant, PremiumAggregationSnapshot>> =
        AggregationUnit.entries.associateWith { sortedMapOf<Instant, PremiumAggregationSnapshot>() }
    val reads = mutableListOf<AggregationUnit>()
    val saves = mutableListOf<Pair<AggregationUnit, AggregationWindow>>()
    val inserts = mutableListOf<List<PremiumAggregationSnapshot>>()
    val caches = mutableListOf<List<PremiumAggregationSnapshot>>()

    /** 이 (단위, window.from) 저장은 예외를 던진다. */
    val failingSaves = mutableSetOf<Pair<AggregationUnit, Instant>>()
    var cacheFailure: Exception? = null

    /** 값이 있으면 그만큼 분봉을 넣은 뒤 예외를 던진다(행마다 commit 하는 저장소가 중간에 끊긴 경우). */
    var insertFailAfter: Int? = null

    fun put(vararg bars: PremiumAggregationSnapshot, unit: AggregationUnit = AggregationUnit.MINUTE) {
        bars.forEach { rows.getValue(unit)[it.observedAt] = it }
    }

    fun minutes(): List<PremiumAggregationSnapshot> = rows.getValue(AggregationUnit.MINUTE).values.toList()

    fun savesOf(unit: AggregationUnit): List<AggregationWindow> = saves.filter { it.first == unit }.map { it.second }

    override fun read(pair: MarketPair, window: AggregationWindow, unit: AggregationUnit): List<PremiumAggregationSnapshot> {
        reads += unit
        return rows.getValue(unit).values.filter { it.pair == pair && it.observedAt >= window.from && it.observedAt < window.to }
    }

    override fun save(unit: AggregationUnit, window: AggregationWindow, snapshot: PremiumAggregationSnapshot) {
        if (unit to window.from in failingSaves) throw IllegalStateException("save failed")
        saves += unit to window
        rows.getValue(unit)[window.from] = snapshot
    }

    override fun insertMinutesIfAbsent(bars: List<PremiumAggregationSnapshot>): List<Instant> {
        inserts += bars
        val minutes = rows.getValue(AggregationUnit.MINUTE)
        val absent = bars.filter { it.observedAt !in minutes }
        insertFailAfter?.let { limit ->
            absent.take(limit).forEach { minutes[it.observedAt] = it }
            throw IllegalStateException("insert failed")
        }
        return absent.onEach { minutes[it.observedAt] = it }.map { it.observedAt }
    }

    override fun cacheMinutes(bars: List<PremiumAggregationSnapshot>) {
        cacheFailure?.let { throw it }
        caches += bars
    }

    override fun aggregate(
        pair: MarketPair,
        sourceUnit: AggregationUnit?,
        window: AggregationWindow,
    ): PremiumAggregationSnapshot? = error("not used")

    override fun calculateSummary(
        pair: MarketPair,
        period: PremiumSummaryPeriod,
        window: AggregationWindow,
    ): PremiumAggregationSnapshot? = error("not used")

    override fun saveSummary(period: PremiumSummaryPeriod, snapshot: PremiumAggregationSnapshot) = error("not used")
}

/** 요청 구간 `[from, to)` 의 매분 봉과 구간 시작 환율 1점을 돌려주는 원천. 실패를 주입할 수 있다. */
class FakeSourceHistory(var supported: Boolean = true) : PremiumSourceHistoryPort {
    val loads = mutableListOf<Pair<Instant, Instant>>()
    var failure: Exception? = null

    override fun supports(market: BatchMarket): Boolean = supported

    override fun load(market: BatchMarket, from: Instant, to: Instant): PremiumSourceHistory {
        loads += from to to
        failure?.let { throw it }
        val minutes = generateSequence(from) { it.plus(Duration.ofMinutes(1)) }.takeWhile { it < to }.toList()
        return PremiumSourceHistory(
            korea = minutes.map { candle(it, KOREA) },
            foreign = minutes.map { candle(it, FOREIGN) },
            fx = listOf(FxPoint(from, FX)),
        )
    }

    private fun candle(at: Instant, price: BigDecimal) = SourceCandle(at, price, price, price, price)

    companion object {
        val KOREA = BigDecimal("100000000")
        val FOREIGN = BigDecimal("70000")
        val FX = BigDecimal("1400")
    }
}
