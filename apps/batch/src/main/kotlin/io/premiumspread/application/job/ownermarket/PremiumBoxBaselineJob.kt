package io.premiumspread.application.job.ownermarket

import io.premiumspread.application.common.DefaultJobConfigProvider
import io.premiumspread.application.common.JobConfigProvider
import io.premiumspread.application.common.JobExecutor
import io.premiumspread.application.common.JobResult
import io.premiumspread.domain.accountpnl.OwnerAlertOutbox
import io.premiumspread.domain.accountpnl.OwnerAlertRows
import io.premiumspread.domain.aggregation.AggregationUnit
import io.premiumspread.domain.aggregation.AggregationWindow
import io.premiumspread.domain.aggregation.PremiumAggregationReadPort
import io.premiumspread.domain.batch.BatchMarketProvider
import io.premiumspread.domain.job.JobId
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.owneralert.OwnerAlertKind
import io.premiumspread.domain.owneralert.OwnerAlertRouting
import io.premiumspread.domain.ownermarket.BoxOutcome
import io.premiumspread.domain.ownermarket.PremiumBoxAlertContent
import io.premiumspread.domain.ownermarket.PremiumBoxCalculator
import io.premiumspread.domain.ownermarket.PremiumBoxSettings
import io.premiumspread.domain.ownermarket.PremiumBoxStore
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.CancellationException

/**
 * 30일 김프 박스 기준선 1회차(#159 design B7·B9·B13·B14, Q1). 매분 호출되고 그날 행이 저장될 때까지 다시 계산한다.
 *
 * 계산할 수 없으면 저장하지 않고 `Skipped` 를 돌려준다 — 자정 직후 23:59 분봉 대기는 정상 상태라 연속 실패 알림을
 * 울리지 않는다. compute-deadline 이 지나도 못 했으면 BOX_UNAVAILABLE 을 outbox 에 넣는다. 같은 eventKey 라
 * 이후 회차가 다시 넣어도 (event_key, channel) 유일로 채널당 1행이다. 읽기·저장 예외는 `Failure` 다.
 * 그날 행이 이미 있으면 `Success` 다 — Skipped 는 연속 실패 기록을 지우지 않으므로, 하루 1회 성공 뒤 이어지는
 * 회차가 Skipped 면 드문 일시 실패가 하루 동안 누적돼 JOB_CONSECUTIVE_FAILURES 가 잘못 울릴 수 있다.
 */
@Suppress("LongParameterList")
class PremiumBoxBaselineJob(
    private val aggregations: PremiumAggregationReadPort,
    private val market: BatchMarketProvider,
    private val boxes: PremiumBoxStore,
    private val outbox: OwnerAlertOutbox,
    private val routing: OwnerAlertRouting,
    private val executor: JobExecutor,
    private val clock: Clock,
    private val settings: PremiumBoxSettings = PremiumBoxSettings(),
    private val zone: ZoneId = BOX_ZONE,
    private val jobConfigs: JobConfigProvider = DefaultJobConfigProvider,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun run(): JobResult = executor.execute(jobConfigs.get(JobId.PREMIUM_BOX_BASELINE)) {
        try {
            evaluate()
        } catch (exception: Exception) {
            if (exception.isCancellation()) {
                Thread.currentThread().interrupt()
                throw exception
            }
            // 예외 메시지에는 주소·식별자가 섞일 수 있어 클래스 이름만 남긴다
            log.warn("Premium box baseline failed: error={}", exception.javaClass.simpleName)
            JobResult.Failure(exception)
        }
    }

    @Suppress("ReturnCount")
    private fun evaluate(): JobResult {
        val now = clock.instant()
        val day = now.atZone(zone).toLocalDate()
        if (now < at(day, settings.computeAt)) return JobResult.Skipped(BEFORE_COMPUTE_AT)

        val pair = market.defaultMarket().pair
        if (boxes.find(pair, day) != null) return JobResult.Success

        val window = PremiumBoxCalculator.window(day, settings, zone)
        val outcome = outcome(pair, day, window, now)
        if (outcome is BoxOutcome.Computed) {
            if (!boxes.saveIfAbsent(outcome.box)) {
                log.info("Premium box baseline already saved by another run: day={}", day)
            }
            return JobResult.Success
        }

        val pastDeadline = now >= at(day, settings.computeDeadline)
        if (pastDeadline) {
            val message = PremiumBoxAlertContent.unavailable(pair, day, outcome, window, now, zone)
            val rows = OwnerAlertRows.expand(message, routing.resolve(OwnerAlertKind.BOX_UNAVAILABLE))
            if (rows.isNotEmpty()) outbox.enqueue(emptyList(), rows)
        }
        // 자정 직후 대기는 정상이라 마감 전에는 DEBUG, 마감 뒤(알림 대상)에만 INFO 로 남긴다
        if (pastDeadline) {
            log.info("Premium box baseline not ready after deadline: day={}, outcome={}", day, outcome)
        } else {
            log.debug("Premium box baseline not ready: day={}, outcome={}", day, outcome)
        }
        return JobResult.Skipped(NOT_READY)
    }

    /** 23:59 분봉 1행을 먼저 본다 — 없으면 30일 전체 조회를 생략한다(Q1: 마감 뒤 매분 재시도의 비용을 1행 조회로 묶는다). */
    private fun outcome(pair: MarketPair, day: LocalDate, window: AggregationWindow, now: Instant): BoxOutcome {
        val lastMinute = window.to.minus(Duration.ofMinutes(1))
        val probe = AggregationWindow(lastMinute, window.to, window.zone)
        if (aggregations.read(pair, probe, AggregationUnit.MINUTE).none { it.observedAt == lastMinute }) {
            return BoxOutcome.LastMinuteMissing
        }
        val minutes = aggregations.read(pair, window, AggregationUnit.MINUTE)
        return PremiumBoxCalculator.compute(pair, day, minutes, settings, zone, now)
    }

    private fun at(day: LocalDate, time: LocalTime): Instant = day.atTime(time).atZone(zone).toInstant()

    companion object {
        /**
         * 박스 날짜·입력 구간·compute-at/deadline 의 기준 시간대. 상위 설계 D7 이 입력 구간을 KST 업무일
         * `[D−30일 00:00, D 00:00)` 로 정한 업무 규칙이라 `aggregation.zone` 설정을 따르지 않고 고정한다.
         */
        val BOX_ZONE: ZoneId = ZoneId.of("Asia/Seoul")
        const val BEFORE_COMPUTE_AT = "before-compute-at"
        const val NOT_READY = "box-not-ready"
    }
}

private fun Throwable.isCancellation(): Boolean =
    generateSequence(this) { current -> current.cause?.takeUnless { it === current } }
        .take(MAX_CAUSE_DEPTH)
        .any { it is InterruptedException || it is CancellationException }

private const val MAX_CAUSE_DEPTH = 16
