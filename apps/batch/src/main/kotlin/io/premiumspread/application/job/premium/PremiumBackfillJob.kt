package io.premiumspread.application.job.premium

import io.premiumspread.application.common.DefaultJobConfigProvider
import io.premiumspread.application.common.JobConfigProvider
import io.premiumspread.application.common.JobExecutor
import io.premiumspread.application.common.JobResult
import io.premiumspread.application.job.aggregation.AggregationWindowPolicy
import io.premiumspread.domain.aggregation.AggregationUnit
import io.premiumspread.domain.aggregation.PremiumAggregatePort
import io.premiumspread.domain.aggregation.PremiumAggregationReadPort
import io.premiumspread.domain.batch.BatchMarket
import io.premiumspread.domain.batch.BatchMarketProvider
import io.premiumspread.domain.job.JobId
import io.premiumspread.domain.job.isCancellation
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.ownermarket.BoxOutcome
import io.premiumspread.domain.ownermarket.PremiumBoxCalculator
import io.premiumspread.domain.premium.PremiumAggregationSnapshot
import io.premiumspread.domain.premium.backfill.BackfillMinuteBars
import io.premiumspread.domain.premium.backfill.MinuteGap
import io.premiumspread.domain.premium.backfill.MinuteGaps
import io.premiumspread.domain.premium.backfill.PremiumBackfillWritePort
import io.premiumspread.domain.premium.backfill.PremiumRollup
import io.premiumspread.domain.premium.backfill.PremiumSourceHistoryPort
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * 인프라 정지 구간의 김프 분봉을 원천 3곳(빗썸·바이낸스·환율)의 과거 시세로 채우고, count=4 표식 분봉에서 시간봉·일봉·박스를
 * 다시 맞춘다 (#195 design D1-A·D2-A·D3-A·D7, plan P1~P8).
 *
 * 매분 호출되지만 스캔은 scan-interval 마다 한다. 남은 묶음이나 rollup-settle 대기가 있으면 다음 호출(1분 뒤)에 다시 스캔한다.
 * 실패한 스캔도 스캔 시각을 남겨 외부 API 실패가 매분 재시도로 번지지 않게 한다(P7). 대기도 실패도 없는 스캔이 끝나야
 * [PremiumBackfillGate] 를 연다.
 *
 * 끝나지 않은 시간·날짜는 대기로 치지 않는다 — 그건 정규 집계 Job 의 몫이고, 대기로 치면 게이트가 하루 동안 닫힌다.
 */
@Suppress("LongParameterList", "TooManyFunctions")
class PremiumBackfillJob(
    private val aggregations: PremiumAggregationReadPort,
    private val aggregates: PremiumAggregatePort,
    private val sources: PremiumSourceHistoryPort,
    private val writes: PremiumBackfillWritePort,
    private val market: BatchMarketProvider,
    private val gate: PremiumBackfillGate,
    private val executor: JobExecutor,
    private val clock: Clock,
    private val windows: AggregationWindowPolicy,
    private val settings: PremiumBackfillSettings = PremiumBackfillSettings(),
    private val box: BackfillBoxTarget? = null,
    private val jobConfigs: JobConfigProvider = DefaultJobConfigProvider,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val startedAt: Instant = clock.instant()

    // 아래 상태는 scan() 안에서만 바꾼다(@Synchronized)
    private var lastScanAt: Instant? = null
    private var pending = false
    private var settled = false
    private var redisDirty = true
    private val processed = mutableListOf<MinuteGap>()
    private val boxDaysDone = mutableSetOf<LocalDate>()

    fun run(): JobResult = executor.execute(jobConfigs.get(JobId.PREMIUM_BACKFILL)) {
        try {
            scan()
        } catch (exception: Exception) {
            if (exception.isCancellation()) {
                Thread.currentThread().interrupt()
                throw exception
            }
            // 예외 메시지에는 주소·식별자가 섞일 수 있어 클래스 이름만 남긴다
            log.warn("Premium backfill failed: error={}", exception.javaClass.simpleName)
            JobResult.Failure(exception)
        }
    }

    @Synchronized
    @Suppress("ReturnCount")
    private fun scan(): JobResult {
        val now = clock.instant()
        val target = market.defaultMarket()
        if (!sources.supports(target)) {
            gate.open()
            return JobResult.Skipped(UNSUPPORTED_PAIR)
        }
        if (!due(now)) return JobResult.Skipped(NOT_DUE)
        lastScanAt = now
        pending = false

        val pair = target.pair
        val scanTo = now.truncatedTo(ChronoUnit.MINUTES)
        val readFrom = now.minus(settings.lookback).truncatedTo(ChronoUnit.HOURS)
        var minutes = readMinutes(pair, readFrom, scanTo)
        if (!settled && minutes.none { it.observedAt >= startedAt.truncatedTo(ChronoUnit.MINUTES) }) {
            // 실시간 분봉이 아직 없으면 정지 구간의 뒤가 막히지 않아 공백으로 보이지 않는다
            pending = true
            return JobResult.Skipped(AWAITING_REALTIME_MINUTE)
        }

        val failures = mutableListOf<Exception>()
        val fill = fill(target, minutes, readFrom, scanTo, now, failures)
        // 묶음이 중간에 실패해도 그 전에 commit 된 분봉이 있을 수 있어 다시 읽는다
        if (fill.inserted || fill.failed) minutes = readMinutes(pair, readFrom, scanTo)

        val backfilled = minutes.filter { it.count == BackfillMinuteBars.SAMPLE_COUNT }
        val hoursOk = attempt(failures, "hours") { reconcileHours(pair, minutes, backfilled, readFrom, now) } != null
        if (hoursOk) attempt(failures, "days") { reconcileDays(pair, backfilled, now) }
        if (fill.complete) attempt(failures, "boxes") { reconcileBoxes(pair, backfilled, readFrom, now) }
        attempt(failures, "redis") { rewriteRedis(backfilled, now) }

        if (failures.isNotEmpty()) {
            pending = false
            val cause = failures.first()
            failures.drop(1).forEach(cause::addSuppressed)
            log.warn("Premium backfill scan failed: errors={}", failures.map { it.javaClass.simpleName })
            return JobResult.Failure(cause)
        }
        if (pending) return JobResult.Success
        if (!settled) log.info("Premium backfill settled after startup")
        settled = true
        gate.open()
        return JobResult.Success
    }

    private fun due(now: Instant): Boolean {
        val last = lastScanAt ?: return true
        return pending || now >= last.plus(settings.scanInterval)
    }

    private fun readMinutes(pair: MarketPair, from: Instant, to: Instant): List<PremiumAggregationSnapshot> =
        aggregations.read(pair, windows.between(from, to), AggregationUnit.MINUTE)

    /** 공백을 묶음(P1)으로 나눠 앞에서부터 max-batches-per-scan 개까지 원천을 받아 넣는다(P2). 처리한 묶음 구간은 다시 받지 않는다(P3). */
    @Suppress("LongParameterList")
    private fun fill(
        target: BatchMarket,
        minutes: List<PremiumAggregationSnapshot>,
        readFrom: Instant,
        scanTo: Instant,
        now: Instant,
        failures: MutableList<Exception>,
    ): FillResult {
        processed.removeAll { it.to < now.minus(settings.lookback) }
        val gaps = MinuteGaps.find(minutes.map { it.observedAt }, readFrom, scanTo)
            .filterNot { gap -> processed.any { it.from <= gap.from && gap.to <= it.to } }
        val batches = batchesOf(gaps)
        if (batches.size > settings.maxBatchesPerScan) pending = true

        var inserted = false
        for (batch in batches.take(settings.maxBatchesPerScan)) {
            val insertedBars = attempt(failures, "fill") { fillBatch(target, batch) }
            if (insertedBars == null) {
                // insert 는 행마다 commit 한다 — 실패 전에 들어간 분봉은 이번 스캔의 rewriteRedis 가(그것도 실패하면 다음 스캔이) 쓴다
                redisDirty = true
                return FillResult(inserted, complete = false, failed = true)
            }
            if (insertedBars.isEmpty()) continue
            inserted = true
            attempt(failures, "cache") { cacheRecent(insertedBars, now) }
        }
        return FillResult(inserted, complete = batches.size <= settings.maxBatchesPerScan, failed = false)
    }

    private fun fillBatch(target: BatchMarket, batch: Batch): List<PremiumAggregationSnapshot> {
        val lead = Duration.ofMinutes(settings.flatFillMaxMinutes.toLong())
        val history = sources.load(target, batch.from.minus(lead), batch.to)
        val bars = batch.gaps.flatMap { BackfillMinuteBars.build(target.pair, it, history, settings.flatFillMaxMinutes) }
        val insertedAt = if (bars.isEmpty()) emptySet() else writes.insertMinutesIfAbsent(bars).toSet()
        processed += MinuteGap(batch.from, batch.to)
        log.info(
            "Premium backfill filled: from={}, to={}, gaps={}, built={}, inserted={}",
            batch.from,
            batch.to,
            batch.gaps.size,
            bars.size,
            insertedAt.size,
        )
        return bars.filter { it.observedAt in insertedAt }
    }

    private fun cacheRecent(bars: List<PremiumAggregationSnapshot>, now: Instant) {
        val recent = bars.filter { it.observedAt >= now.minus(settings.redisMinuteRetention) }
        if (recent.isEmpty()) return
        try {
            writes.cacheMinutes(recent)
        } catch (exception: Exception) {
            redisDirty = true
            throw exception
        }
    }

    private fun batchesOf(gaps: List<MinuteGap>): List<Batch> {
        val batches = mutableListOf<Batch>()
        for (gap in gaps.sortedBy { it.from }) {
            val last = batches.lastOrNull()
            val joins = last != null &&
                gap.from <= last.to.plus(settings.batchJoinGap) &&
                Duration.between(last.from, gap.to) <= settings.batchMaxSpan
            if (joins) {
                batches[batches.lastIndex] = Batch(last!!.from, maxOf(last.to, gap.to), last.gaps + gap)
            } else {
                batches += Batch(gap.from, gap.to, listOf(gap))
            }
        }
        return batches
    }

    /** count=4 분봉이 있는 끝난 시간마다 시간봉 count 가 분봉 count 합과 다르면(또는 없으면) 다시 쓴다. */
    private fun reconcileHours(
        pair: MarketPair,
        minutes: List<PremiumAggregationSnapshot>,
        backfilled: List<PremiumAggregationSnapshot>,
        readFrom: Instant,
        now: Instant,
    ) {
        val ready = backfilled.map { it.observedAt.truncatedTo(ChronoUnit.HOURS) }
            .filter { it >= readFrom }
            .distinct()
            .sorted()
            .filter { settledAt(it.plus(ONE_HOUR), now) }
        if (ready.isEmpty()) return
        val existing = aggregations.read(pair, windows.between(ready.first(), ready.last().plus(ONE_HOUR)), AggregationUnit.HOUR)
            .associateBy { it.observedAt }
        val byHour = minutes.groupBy { it.observedAt.truncatedTo(ChronoUnit.HOURS) }
        ready.forEach { hour ->
            val bars = byHour[hour].orEmpty()
            if (existing[hour]?.count == bars.sumOf { it.count }) return@forEach
            val snapshot = PremiumRollup.of(pair, bars, hour) ?: return@forEach
            aggregates.save(AggregationUnit.HOUR, windows.between(hour, hour.plus(ONE_HOUR)), snapshot)
            log.info("Premium backfill rewrote hour: hour={}, count={}", hour, snapshot.count)
        }
    }

    /** count=4 분봉이 있는 끝난 날(aggregation.zone)마다 일봉 count 가 시간봉 count 합과 다르면(또는 없으면) 다시 쓴다. */
    private fun reconcileDays(pair: MarketPair, backfilled: List<PremiumAggregationSnapshot>, now: Instant) {
        val zone = windows.zoneId
        val ready = backfilled.map { it.observedAt.atZone(zone).toLocalDate() }
            .distinct()
            .sorted()
            .filter { settledAt(it.plusDays(1).atStartOfDay(zone).toInstant(), now) }
        if (ready.isEmpty()) return
        val from = ready.first().atStartOfDay(zone).toInstant()
        val to = ready.last().plusDays(1).atStartOfDay(zone).toInstant()
        val hours = aggregations.read(pair, windows.between(from, to), AggregationUnit.HOUR)
            .groupBy { it.observedAt.atZone(zone).toLocalDate() }
        val existing = aggregations.read(pair, windows.between(from, to), AggregationUnit.DAY)
            .associateBy { it.observedAt.atZone(zone).toLocalDate() }
        ready.forEach { day ->
            val bars = hours[day].orEmpty()
            if (existing[day]?.count == bars.sumOf { it.count }) return@forEach
            val dayStart = day.atStartOfDay(zone).toInstant()
            val snapshot = PremiumRollup.of(pair, bars, dayStart) ?: return@forEach
            aggregates.save(
                AggregationUnit.DAY,
                windows.between(dayStart, day.plusDays(1).atStartOfDay(zone).toInstant()),
                snapshot,
            )
            log.info("Premium backfill rewrote day: day={}, count={}", day, snapshot.count)
        }
    }

    /** 끝난 지 rollup-settle 이 지났으면 true. 끝났지만 아직이면 대기로 표시한다. 끝나지 않았으면 대기가 아니다. */
    private fun settledAt(end: Instant, now: Instant): Boolean = when {
        now < end -> false

        now < end.plus(settings.rollupSettle) -> {
            pending = true
            false
        }

        else -> true
    }

    /** lookback 안의 지난 날짜 가운데 박스가 없고 `[D−windowDays, D+1)` 에 count=4 분봉이 있는 날을 계산한다(P4). */
    private fun reconcileBoxes(pair: MarketPair, backfilled: List<PremiumAggregationSnapshot>, readFrom: Instant, now: Instant) {
        val target = box ?: return
        if (backfilled.isEmpty()) return
        val zone = target.zone
        val today = now.atZone(zone).toLocalDate()
        var day = readFrom.atZone(zone).toLocalDate()
        while (day < today) {
            val candidate = day
            day = day.plusDays(1)
            if (candidate in boxDaysDone) continue
            val window = PremiumBoxCalculator.window(candidate, target.settings, zone)
            val until = candidate.plusDays(1).atStartOfDay(zone).toInstant()
            if (backfilled.none { it.observedAt >= window.from && it.observedAt < until }) continue
            if (target.store.find(pair, candidate) != null) {
                boxDaysDone += candidate
                continue
            }
            val minutes = aggregations.read(pair, window, AggregationUnit.MINUTE)
            val outcome = PremiumBoxCalculator.compute(pair, candidate, minutes, target.settings, zone, now)
            if (outcome is BoxOutcome.Computed) target.store.saveIfAbsent(outcome.box)
            log.info("Premium backfill box: day={}, outcome={}", candidate, outcome.javaClass.simpleName)
            boxDaysDone += candidate
        }
    }

    /** 첫 스캔이거나 직전 Redis 쓰기·분봉 묶음이 실패했으면 DB 의 25시간 이내 count=4 분봉을 Redis 분봉에 다시 쓴다. */
    private fun rewriteRedis(backfilled: List<PremiumAggregationSnapshot>, now: Instant) {
        if (!redisDirty) return
        val recent = backfilled.filter { it.observedAt >= now.minus(settings.redisMinuteRetention) }
        if (recent.isNotEmpty()) writes.cacheMinutes(recent)
        redisDirty = false
    }

    private inline fun <T> attempt(failures: MutableList<Exception>, step: String, block: () -> T): T? = try {
        block()
    } catch (exception: Exception) {
        if (exception.isCancellation()) {
            Thread.currentThread().interrupt()
            throw exception
        }
        log.warn("Premium backfill step failed: step={}, error={}", step, exception.javaClass.simpleName)
        failures += exception
        null
    }

    private data class Batch(val from: Instant, val to: Instant, val gaps: List<MinuteGap>)

    private data class FillResult(val inserted: Boolean, val complete: Boolean, val failed: Boolean)

    companion object {
        const val UNSUPPORTED_PAIR = "unsupported-pair"
        const val NOT_DUE = "not-due"
        const val AWAITING_REALTIME_MINUTE = "awaiting-realtime-minute"
        private val ONE_HOUR: Duration = Duration.ofHours(1)
    }
}
