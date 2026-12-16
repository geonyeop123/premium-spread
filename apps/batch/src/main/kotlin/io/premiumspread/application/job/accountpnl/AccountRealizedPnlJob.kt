package io.premiumspread.application.job.accountpnl

import io.premiumspread.application.common.DefaultJobConfigProvider
import io.premiumspread.application.common.JobConfigProvider
import io.premiumspread.application.common.JobExecutor
import io.premiumspread.application.common.JobResult
import io.premiumspread.domain.accountpnl.AccountPnlLedgerPolicy
import io.premiumspread.domain.accountpnl.AccountPnlMail
import io.premiumspread.domain.accountpnl.AccountRealizedPnlStore
import io.premiumspread.domain.accountpnl.AppliedFx
import io.premiumspread.domain.accountpnl.FillHistoryWindowLimitException
import io.premiumspread.domain.accountpnl.ForeignPerpFillReadPort
import io.premiumspread.domain.accountpnl.ForeignPerpPositionSource
import io.premiumspread.domain.accountpnl.ForeignRealized
import io.premiumspread.domain.accountpnl.KoreaRealized
import io.premiumspread.domain.accountpnl.KoreaSpotFillReadPort
import io.premiumspread.domain.accountpnl.OwnerAlertRows
import io.premiumspread.domain.accountpnl.RealizedPnlPolicy
import io.premiumspread.domain.accountpnl.RealizedPnlSettledContent
import io.premiumspread.domain.accountpnl.SettlementFailure
import io.premiumspread.domain.accountpnl.SettlementOutcome
import io.premiumspread.domain.accountpnl.SettlementStatus
import io.premiumspread.domain.accountpnl.SettlementTarget
import io.premiumspread.domain.batch.BatchMarketProvider
import io.premiumspread.domain.exchangerate.FxIngestionFreshness
import io.premiumspread.domain.job.JobId
import io.premiumspread.domain.job.JobLastSuccessReadPort
import io.premiumspread.domain.job.isCancellation
import io.premiumspread.domain.market.FxRateReadPort
import io.premiumspread.domain.owneralert.OwnerAlertKind
import io.premiumspread.domain.owneralert.OwnerAlertRouting
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicReference

/**
 * 정리한 포지션의 확정 손익 정산 1회차 (#130 design D1·D5·D6, dod AC4).
 *
 * 순서: 대상 1건 선정 → 시도 시작(시도 횟수·backoff 를 먼저 기록) → 빗썸 체결 → 바이낸스 체결·펀딩(수동이면 MANUAL) → 두 쪽 CONFIRMED 면 환율 → 조건부 기록.
 * - 조회 범위는 `(lowerExclusive, occurredAt]` 이다. 매 회차 두 쪽을 처음부터 다시 계산한다.
 * - 조회·수량·환율 실패는 그 쪽(환율은 바이낸스 쪽)을 PENDING 으로 두고 사유 하나(빗썸 → 바이낸스 → FX 순 첫 실패)를 남긴다.
 *   확정된 쪽 값은 그대로 저장한다. Job 결과는 Success 다 — 재시도는 store 의 backoff(`nextAttemptAt`)가 맡는다.
 * - 확정이면 정산 확정 알림(`REALIZED_PNL_SETTLED`) 행을 기록과 함께 store 에 넘긴다 — store 가 같은 트랜잭션에서 넣는다
 *   (#183 design D7). 알림 INSERT 실패도 store 예외다.
 * - store 예외만 [JobResult.Failure] 다.
 * - 취소(`InterruptedException`·`CancellationException`, cause 체인 포함)는 interrupt 를 되살리고 다시 던진다.
 * - 로그에는 건 id·seq·상태·사유·예외 클래스명만 남긴다. 금액·수량·환율은 남기지 않는다.
 */
@Suppress("LongParameterList")
class AccountRealizedPnlJob(
    private val korea: KoreaSpotFillReadPort,
    /** 수동 모드면 null 이다. 이때 바이낸스 쪽은 항상 MANUAL 이다. */
    private val foreign: ForeignPerpFillReadPort?,
    private val store: AccountRealizedPnlStore,
    private val fx: FxRateReadPort,
    /** FX 조회 통화쌍(`batch.market.fx-base`·`fx-quote`)의 출처. */
    private val market: BatchMarketProvider,
    private val lastSuccess: JobLastSuccessReadPort,
    private val executor: JobExecutor,
    private val clock: Clock,
    /** 정산 확정 알림(`REALIZED_PNL_SETTLED`) 경로. 채널이 없으면 알림 행 없이 정산만 기록한다. */
    private val routing: OwnerAlertRouting,
    private val settings: Settings = Settings(),
    private val jobConfigs: JobConfigProvider = DefaultJobConfigProvider,
) {
    /** `account-pnl-monitor.realized-pnl.*` 값. */
    data class Settings(
        val settleDelay: Duration = Duration.ofMinutes(2),
        val firstEpisodeLookback: Duration = Duration.ofHours(1),
        val maxAge: Duration = Duration.ofDays(90),
    )

    private val log = LoggerFactory.getLogger(javaClass)

    /** FX 수집 성공 기록이 없을 때 허용 공백을 재는 기준. 이 인스턴스의 첫 실행 시각이다 (모니터와 같은 규칙). */
    private val firstRunAt = AtomicReference<Instant?>(null)

    fun run(): JobResult = executor.execute(jobConfigs.get(JobId.ACCOUNT_REALIZED_PNL)) { settle() }

    private fun settle(): JobResult = try {
        val now = clock.instant()
        firstRunAt.compareAndSet(null, now)
        val target = storeCall("findTarget") {
            store.findTarget(now, settings.settleDelay, settings.maxAge, settings.firstEpisodeLookback)
        }
        if (target == null) JobResult.Success else attempt(target, now)
    } catch (failure: StoreFailure) {
        log.error("Account realized PnL store failed during {}", failure.operation, failure.cause)
        JobResult.Failure(failure.cause)
    }

    /**
     * 거래소를 읽기 전에 시도를 센다. 취소·timeout 으로 기록 없이 끝나도 backoff 가 남아 같은 건이 매 회차 앞을 막지 않는다.
     * 시작이 단조 조건에 막혔으면(다른 실행이 이미 따라잡음) 이 회차는 아무것도 하지 않는다.
     */
    private fun attempt(target: SettlementTarget, now: Instant): JobResult {
        val nextAttemptAt = nextAttemptAt(now, target.attempts)
        val started = storeCall("beginAttempt") { store.beginAttempt(target, nextAttemptAt) }
        if (!started) {
            log.info("Account realized PnL attempt skipped: episodeId={}, seq={}, already settled", target.episodeId, target.seq)
            return JobResult.Success
        }
        return record(decide(target, now), nextAttemptAt)
    }

    private fun decide(target: SettlementTarget, now: Instant): SettlementOutcome {
        val koreaSide = readKorea(target)
        val foreignSide = readForeign(target)
        val bothConfirmed = koreaSide.status == SettlementStatus.CONFIRMED && foreignSide.status == SettlementStatus.CONFIRMED
        val fxSide = if (bothConfirmed) resolveFx(target, now) else FxSide(null, null)
        // 환율이 없으면 바이낸스 USDT 를 원화로 확정할 수 없다 — 바이낸스 값은 남기되 그 쪽을 PENDING 으로 둔다
        val foreignStatus = if (bothConfirmed && fxSide.fx == null) SettlementStatus.PENDING else foreignSide.status
        val total = fxSide.fx?.let { RealizedPnlPolicy.totalKrw(koreaSide.value!!, foreignSide.value!!, it.rate) }
        return SettlementOutcome(
            target = target,
            koreaStatus = koreaSide.status,
            korea = koreaSide.value,
            foreignStatus = foreignStatus,
            foreign = foreignSide.value,
            fx = fxSide.fx,
            totalKrw = total,
            failure = koreaSide.failure ?: foreignSide.failure ?: fxSide.failure,
            decidedAt = now,
        )
    }

    private fun readKorea(target: SettlementTarget): Side<KoreaRealized> = read("korea", KOREA_FAILURES) {
        val fills = korea.read(target.lowerExclusive, target.occurredAt)
        RealizedPnlPolicy.korea(fills, target.legs.korea.quantity)
    }

    private fun readForeign(target: SettlementTarget): Side<ForeignRealized> {
        val port = foreign
        if (port == null || target.source == ForeignPerpPositionSource.MANUAL_ENV) {
            return Side(SettlementStatus.MANUAL, null, null)
        }
        return read("foreign", FOREIGN_FAILURES) {
            val fills = port.fills(target.lowerExclusive, target.occurredAt)
            val funding = port.funding(target.lowerExclusive, target.occurredAt)
            RealizedPnlPolicy.foreign(fills, funding, target.legs.foreign.signedQuantity)
        }
    }

    /** null 결과는 수량 불일치, cause 체인에 [FillHistoryWindowLimitException] 이 있으면 한도 초과, 그 밖의 예외는 조회 실패다. */
    private fun <T : Any> read(side: String, failures: SideFailures, compute: () -> T?): Side<T> = try {
        compute()?.let { Side(SettlementStatus.CONFIRMED, it, null) }
            ?: Side(SettlementStatus.PENDING, null, failures.quantity)
    } catch (exception: Exception) {
        rethrowIfCancelled(exception)
        // adapter·클라이언트가 감싸 던져도 한도 초과로 본다
        val windowLimit = exception.causeChain().any { it is FillHistoryWindowLimitException }
        val failure = if (windowLimit) SettlementFailure.WINDOW_LIMIT else failures.read
        log.warn("Account realized PnL {} read failed: failure={}, error={}", side, failure, exception.javaClass.simpleName)
        Side(SettlementStatus.PENDING, null, failure)
    }

    /** 사건 시각(없으면 이전 10분 안) 관측 행의 환율, 없으면 FX 최신 값(모니터와 같은 수집 신선도 판정). */
    private fun resolveFx(target: SettlementTarget, now: Instant): FxSide {
        val atEvent = storeCall("findFxAt") { store.findFxAt(target.occurredAt, EVENT_FX_TOLERANCE) }
        if (atEvent != null) return FxSide(atEvent, null)
        val latest = try {
            latestFx(now)
        } catch (exception: Exception) {
            rethrowIfCancelled(exception)
            log.warn("Account realized PnL fx read failed: error={}", exception.javaClass.simpleName)
            null
        }
        return if (latest == null) FxSide(null, SettlementFailure.FX) else FxSide(latest, null)
    }

    private fun latestFx(now: Instant): AppliedFx? {
        val reference = lastSuccess.findLastSuccess(JobId.FX_INGESTION) ?: checkNotNull(firstRunAt.get())
        if (FxIngestionFreshness.isStale(reference, now)) {
            log.warn("Account realized PnL fx is stale: lastIngestionSuccess={}", reference)
            return null
        }
        val pair = market.defaultMarket()
        return fx.findLatest(pair.fxBase, pair.fxQuote)?.let { AppliedFx(it.rate, it.observedAt) }
    }

    private fun record(outcome: SettlementOutcome, nextAttemptAt: Instant): JobResult {
        // JobExecutor 가 timeout·lock 상실로 취소했으면 이 회차의 조회 결과를 쓰지 않는다
        if (Thread.currentThread().isInterrupted) {
            log.warn("Account realized PnL settlement was cancelled before recording")
            return JobResult.Skipped(CANCELLED)
        }
        val alerts = settledAlerts(outcome)
        val recorded = storeCall("record") { store.record(outcome, nextAttemptAt.takeUnless { outcome.settled }, alerts) }
        val target = outcome.target
        log.info(
            "Account realized PnL settlement: episodeId={}, seq={}, korea={}, foreign={}, failure={}, settled={}, " +
                "recorded={}, attempts={}, alertRows={}",
            target.episodeId,
            target.seq,
            outcome.koreaStatus,
            outcome.foreignStatus,
            outcome.failure,
            outcome.settled,
            recorded,
            if (outcome.settled) 0 else target.attempts + 1,
            if (recorded) alerts.size else 0,
        )
        return JobResult.Success
    }

    /** 확정 결과의 알림 행(경로에 채널이 없으면 0개). 미확정이면 없다. */
    private fun settledAlerts(outcome: SettlementOutcome): List<AccountPnlMail> {
        if (!outcome.settled) return emptyList()
        return OwnerAlertRows.expand(
            RealizedPnlSettledContent.message(outcome, AccountPnlLedgerPolicy.ZONE),
            routing.resolve(OwnerAlertKind.REALIZED_PNL_SETTLED),
        )
    }

    private fun <T> storeCall(operation: String, call: () -> T): T = try {
        call()
    } catch (exception: Exception) {
        rethrowIfCancelled(exception)
        throw StoreFailure(operation, exception)
    }

    private fun rethrowIfCancelled(exception: Exception) {
        if (exception.isCancellation()) {
            Thread.currentThread().interrupt()
            throw exception
        }
    }

    private data class Side<T>(val status: SettlementStatus, val value: T?, val failure: SettlementFailure?)

    private data class FxSide(val fx: AppliedFx?, val failure: SettlementFailure?)

    private data class SideFailures(val read: SettlementFailure, val quantity: SettlementFailure)

    private class StoreFailure(val operation: String, override val cause: Exception) : RuntimeException(cause)

    internal companion object {
        val EVENT_FX_TOLERANCE: Duration = Duration.ofMinutes(10)
        val BASE_BACKOFF: Duration = Duration.ofMinutes(5)
        val MAX_BACKOFF: Duration = Duration.ofHours(6)

        /** 5분 × 2^7 = 640분이 상한 6시간을 넘으므로 지수는 7 에서 자른다(overflow 방지). */
        private const val MAX_BACKOFF_EXPONENT = 7
        private const val CANCELLED = "cancelled"
        private val KOREA_FAILURES = SideFailures(SettlementFailure.KOREA_READ, SettlementFailure.KOREA_QUANTITY)
        private val FOREIGN_FAILURES = SideFailures(SettlementFailure.FOREIGN_READ, SettlementFailure.FOREIGN_QUANTITY)

        /** `now + 5분 × 2^(시도−1)`, 상한 6시간. [attemptsBefore] 는 이번 시도 전 횟수(= 이번 시도 − 1)다. */
        fun nextAttemptAt(now: Instant, attemptsBefore: Int): Instant {
            val exponent = attemptsBefore.coerceIn(0, MAX_BACKOFF_EXPONENT)
            val delay = BASE_BACKOFF.multipliedBy(1L shl exponent)
            return now.plus(if (delay > MAX_BACKOFF) MAX_BACKOFF else delay)
        }
    }
}

/** 자기 자신부터 cause 를 따라간다. 순환·과도한 깊이는 [MAX_CAUSE_DEPTH] 에서 자른다. */
private fun Throwable.causeChain(): Sequence<Throwable> =
    generateSequence(this) { current -> current.cause?.takeUnless { it === current } }.take(MAX_CAUSE_DEPTH)

private const val MAX_CAUSE_DEPTH = 16
