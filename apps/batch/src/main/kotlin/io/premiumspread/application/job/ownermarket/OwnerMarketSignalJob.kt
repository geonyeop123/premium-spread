package io.premiumspread.application.job.ownermarket

import io.premiumspread.application.common.DefaultJobConfigProvider
import io.premiumspread.application.common.JobConfigProvider
import io.premiumspread.application.common.JobExecutor
import io.premiumspread.application.common.JobResult
import io.premiumspread.application.job.premium.PremiumBackfillGate
import io.premiumspread.domain.accountpnl.AccountOpenEpisodeReadPort
import io.premiumspread.domain.accountpnl.AccountPnlLatest
import io.premiumspread.domain.accountpnl.AccountPnlLatestStore
import io.premiumspread.domain.accountpnl.AccountPnlMail
import io.premiumspread.domain.accountpnl.OpenEpisodeRef
import io.premiumspread.domain.accountpnl.OwnerAlertRows
import io.premiumspread.domain.aggregation.AggregationUnit
import io.premiumspread.domain.aggregation.PremiumAggregationReadPort
import io.premiumspread.domain.batch.BatchMarket
import io.premiumspread.domain.batch.BatchMarketProvider
import io.premiumspread.domain.job.JobId
import io.premiumspread.domain.job.isCancellation
import io.premiumspread.domain.market.FxRateReadPort
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.owneralert.OwnerAlertKind
import io.premiumspread.domain.owneralert.OwnerAlertRouting
import io.premiumspread.domain.ownermarket.BoxExtremeInput
import io.premiumspread.domain.ownermarket.BoxExtremePolicy
import io.premiumspread.domain.ownermarket.BoxExtremeStates
import io.premiumspread.domain.ownermarket.BoxHourlyInput
import io.premiumspread.domain.ownermarket.BoxHourlyPolicy
import io.premiumspread.domain.ownermarket.BoxSignalInput
import io.premiumspread.domain.ownermarket.BoxSignalPolicy
import io.premiumspread.domain.ownermarket.BoxSignalSettings
import io.premiumspread.domain.ownermarket.BoxStates
import io.premiumspread.domain.ownermarket.BoxTransferPlanner
import io.premiumspread.domain.ownermarket.DailySummaryInput
import io.premiumspread.domain.ownermarket.DailySummaryPolicy
import io.premiumspread.domain.ownermarket.ExtremeStates
import io.premiumspread.domain.ownermarket.ExtremeWindow
import io.premiumspread.domain.ownermarket.MarketAlertSettings
import io.premiumspread.domain.ownermarket.MarketAlertState
import io.premiumspread.domain.ownermarket.MarketDecision
import io.premiumspread.domain.ownermarket.MarketDirection
import io.premiumspread.domain.ownermarket.MarketEvidence
import io.premiumspread.domain.ownermarket.MarketKeys
import io.premiumspread.domain.ownermarket.MarketNotice
import io.premiumspread.domain.ownermarket.MarketObservation
import io.premiumspread.domain.ownermarket.MarketWindows
import io.premiumspread.domain.ownermarket.OwnerMarketAlertContent
import io.premiumspread.domain.ownermarket.OwnerMarketAlertStore
import io.premiumspread.domain.ownermarket.PremiumBox
import io.premiumspread.domain.ownermarket.PremiumBoxStore
import io.premiumspread.domain.ownermarket.PremiumExtremePolicy
import io.premiumspread.domain.ownermarket.PremiumSwingPolicy
import io.premiumspread.domain.ownermarket.PremiumThresholdPolicy
import io.premiumspread.domain.premium.PremiumReadPort
import io.premiumspread.domain.premium.PremiumSnapshot
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** 박스 신호에 필요한 박스 저장소와 설정(#161 design B13). 박스 기능이 꺼지면 Job 에 null 로 넘긴다. */
data class BoxSignalSource(val boxes: PremiumBoxStore, val settings: BoxSignalSettings)

/**
 * owner 시장 신호 1회차 판정과 enqueue. 발송은 OwnerAlertDeliveryJob 이 한다 (owner-market-alerts design §7.4).
 * [openEpisodes] 는 일일 요약의 보유 일수(#162 design C9)용이고, 없으면 보유 기간을 '확인 불가'로 표시한다.
 */
@Suppress("LongParameterList")
class OwnerMarketSignalJob(
    private val premiums: PremiumReadPort,
    private val aggregations: PremiumAggregationReadPort,
    private val fx: FxRateReadPort,
    private val pnlLatest: AccountPnlLatestStore,
    private val market: BatchMarketProvider,
    private val store: OwnerMarketAlertStore,
    private val routing: OwnerAlertRouting,
    private val executor: JobExecutor,
    private val clock: Clock,
    private val settings: MarketAlertSettings = MarketAlertSettings(),
    private val zone: ZoneId = ZoneId.of("Asia/Seoul"),
    private val jobConfigs: JobConfigProvider = DefaultJobConfigProvider,
    private val boxSignal: BoxSignalSource? = null,
    private val openEpisodes: AccountOpenEpisodeReadPort? = null,
    private val backfillGate: PremiumBackfillGate = PremiumBackfillGate.OPEN,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun run(): JobResult = executor.execute(jobConfigs.get(JobId.OWNER_MARKET_SIGNAL)) { evaluate() }

    /** 적재 → 관측 → 판정 → 저장. 관측을 모두 끝낸 뒤 판정한다 - 관측 중 취소가 다시 던져지면 아무것도 쓰지 않는다. */
    private fun evaluate(): JobResult {
        val now = clock.instant()
        val target = try {
            market.defaultMarket().let { Target(it, MarketKeys.pairKey(it.pair)) }
        } catch (exception: Exception) {
            return storeFailure("defaultMarket", exception)
        }
        val loaded = try {
            store.load(stateKeys(target))
        } catch (exception: Exception) {
            return storeFailure("load", exception)
        }
        val round = observeRound(target.pair, now)
        return save(decide(target, round, loaded, now))
    }

    private fun stateKeys(target: Target): List<String> = buildList {
        val pairKey = target.pairKey
        add(MarketKeys.swing(pairKey, MarketDirection.UP))
        add(MarketKeys.swing(pairKey, MarketDirection.DOWN))
        thresholdKey(target)?.let(::add)
        ExtremeWindow.entries.forEach { window ->
            MarketDirection.entries.forEach { add(MarketKeys.extreme(pairKey, window, it)) }
        }
        add(MarketKeys.dailySummary(pairKey))
        if (boxSignal != null) {
            add(MarketKeys.boxEntry(pairKey))
            add(MarketKeys.boxExit(pairKey))
            add(MarketKeys.boxApproach(pairKey))
            add(MarketKeys.boxHourly(pairKey))
            MarketDirection.entries.forEach { add(MarketKeys.boxExtreme(pairKey, it)) }
        }
    }

    private fun thresholdKey(target: Target): String? =
        MarketKeys.threshold(target.pairKey).takeIf { settings.thresholdBaseline != null }

    /**
     * 회차 관측. 박스는 회차당 한 번 읽고 박스 신호·극단·정시 보고·요약이 같은 결과를 쓴다(#162 design C10). 실패면 넷 다 보류.
     * 박스 신호가 켜져 있으면 손익도 여기서 읽는다 - 박스 판정은 관측을 끝낸 값만 쓰고, 취소는 attempt 규칙대로 여기서 다시 던져진다.
     */
    private fun observeRound(pair: MarketPair, now: Instant): Round {
        val windows = MarketWindows.of(now, zone)
        // 원값은 정시 보고의 보류 사유 로그용이다 - 판정은 신선도를 거른 observation.current 만 쓴다
        var rawCurrent: PremiumSnapshot? = null
        val observation = MarketObservation(
            pair,
            observe("current") {
                premiums.findLatest(pair).also { rawCurrent = it }.let { MarketEvidence.current(it, pair, now) }
            },
            observe("minutes") { aggregations.read(pair, windows.minutes, AggregationUnit.MINUTE) },
            observe("hours") { aggregations.read(pair, windows.hours, AggregationUnit.HOUR) },
        )
        val boxRead: Result<PremiumBox?> = boxSignal?.let { source ->
            attempt("box") { source.boxes.find(pair, LocalDate.ofInstant(now, PremiumBoxBaselineJob.BOX_ZONE)) }
        } ?: Result.success(null)
        val reads = RoundReads()
        if (boxSignal != null) reads.pnl
        return Round(windows, observation, rawCurrent, boxRead, reads)
    }

    /** 판정 순서: 급변 → 기준선 → 신고·신저 → 일일 요약 → 박스 정시 보고 → 박스 신호 → 박스 밖 극단. */
    private fun decide(
        target: Target,
        round: Round,
        loaded: Map<String, MarketAlertState>,
        now: Instant,
    ): List<MarketDecision> {
        val pair = target.pair
        val pairKey = target.pairKey
        val observation = round.observation
        fun state(key: String, kind: OwnerAlertKind) = loaded[key] ?: MarketAlertState.initial(key, kind)
        // 일일 요약·정시 보고는 지난 구간 집계를 그대로 읽는다 — 정지 구간 백필이 끝나기 전에는 보내지 않는다(#195 D3-A)
        val backfillSettled = backfillGate.isOpen()

        val decisions = mutableListOf<MarketDecision>()
        decisions += PremiumSwingPolicy.decide(
            observation,
            state(MarketKeys.swing(pairKey, MarketDirection.UP), OwnerAlertKind.PREMIUM_SWING),
            state(MarketKeys.swing(pairKey, MarketDirection.DOWN), OwnerAlertKind.PREMIUM_SWING),
            settings,
            now,
        )
        thresholdKey(target)?.let {
            decisions += PremiumThresholdPolicy.decide(
                observation,
                state(it, OwnerAlertKind.PREMIUM_THRESHOLD_CROSSED),
                settings,
                now,
            )
        }
        fun extreme(window: ExtremeWindow, direction: MarketDirection) =
            state(MarketKeys.extreme(pairKey, window, direction), OwnerAlertKind.PREMIUM_NEW_EXTREME)
        decisions += PremiumExtremePolicy.decide(
            observation,
            ExtremeStates(
                extreme(ExtremeWindow.ONE_HOUR, MarketDirection.UP),
                extreme(ExtremeWindow.ONE_HOUR, MarketDirection.DOWN),
                extreme(ExtremeWindow.ONE_DAY, MarketDirection.UP),
                extreme(ExtremeWindow.ONE_DAY, MarketDirection.DOWN),
            ),
            settings,
            now,
        )
        val summaryState = state(MarketKeys.dailySummary(pairKey), OwnerAlertKind.DAILY_SUMMARY)
        if (backfillSettled && DailySummaryPolicy.due(summaryState, settings, now, zone)) {
            summaryInput(target.batchMarket, round)?.let {
                decisions += DailySummaryPolicy.decide(summaryState, pair, it, settings, now, zone)
            }
        }

        boxSignal?.let { source ->
            if (backfillSettled) {
                hourlyDecision(state(MarketKeys.boxHourly(pairKey), OwnerAlertKind.BOX_HOURLY), pair, round, now)
                    ?.let { decisions += it }
            }
            val box = round.boxRead.getOrNull()
            decisions += boxDecision(source, target, observation, box, round.reads.pnl.getOrNull(), loaded, now)
            decisions += extremeDecision(source, target, observation, box, loaded, now)
        }
        return decisions
    }

    private fun save(decisions: List<MarketDecision>): JobResult {
        val notices = decisions.flatMap { it.notices }
        val rows = notices.flatMap { notice ->
            OwnerAlertRows.expand(OwnerMarketAlertContent.message(notice, settings, zone), routing.resolve(notice.kind))
        }
        val changed = decisions.flatMap { it.next }
        if (changed.isEmpty()) return JobResult.Success

        if (Thread.currentThread().isInterrupted) {
            log.warn("Owner market signal was cancelled before saving state")
            return JobResult.Skipped(CANCELLED)
        }
        return enqueue(changed, rows, notices)
    }

    private fun enqueue(
        changed: List<MarketAlertState>,
        rows: List<AccountPnlMail>,
        notices: List<MarketNotice>,
    ): JobResult {
        val saved = try {
            store.enqueue(changed, rows)
        } catch (exception: Exception) {
            return storeFailure("enqueue", exception)
        }
        if (!saved) {
            log.info("Skipped owner market signal: signal state version changed by another run")
            return JobResult.Skipped(VERSION_CONFLICT)
        }
        notices.forEach {
            log.info("Owner market alert decided: kind={}, eventKey={}", it.kind, OwnerMarketAlertContent.eventKey(it))
        }
        return JobResult.Success
    }

    /**
     * 박스 정시 보고(#185 design D2·D5·D10). 이번 시간에 아직 안 보냈고 직전 마지막 분봉이 준비됐을 때만 입력을 읽는다.
     * current 가 없거나 낡았으면 정시 + 유예 전까지 보류한다(#187). 분봉이 있는데 current 때문에 보류하는 회차만 사유를 로그로 남긴다.
     * 박스·손익·열린 에피소드 중 하나라도 읽기 예외면 null - 상태를 쓰지 않고 다음 회차에 다시 시도한다.
     */
    private fun hourlyDecision(state: MarketAlertState, pair: MarketPair, round: Round, now: Instant): MarketDecision? {
        val observation = round.observation
        if (!BoxHourlyPolicy.due(state, now, zone)) return null
        if (!BoxHourlyPolicy.ready(observation.minutes, observation.current, now, zone)) {
            if (observation.current == null && BoxHourlyPolicy.lastBarReady(observation.minutes, now, zone)) {
                log.info("Box hourly deferred: current premium unavailable, reason={}", currentReason(round.rawCurrent, now))
            }
            return null
        }
        val pnl = round.reads.pnl
        val episode = round.reads.episode
        if (listOf(round.boxRead, pnl, episode).any { it.isFailure }) return null
        val input = BoxHourlyInput(
            round.boxRead.getOrNull(),
            observation.current?.premiumRate,
            BoxHourlyPolicy.lastHour(observation.minutes, now, zone),
            pnl.getOrNull(),
            episode.getOrNull()?.openedAt,
        )
        if (observation.current == null) {
            log.warn("Box hourly sent without current premium, reason={}", currentReason(round.rawCurrent, now))
        }
        return BoxHourlyPolicy.decide(state, pair, input, settings, now, zone)
    }

    /** current 가 비는 사유. 원값이 없으면 unavailable, 있는데 거르면 낡은 값이다. 값은 로그에 남기지 않는다. */
    private fun currentReason(raw: PremiumSnapshot?, now: Instant): String =
        raw?.let { "stale(ageMs=${Duration.between(it.observedAt, now).toMillis()})" } ?: "unavailable"

    /**
     * 박스 판정(#161 design B2~B4). 직전 완성 분봉·박스·포지션 중 하나라도 모르면 보류 - 상태를 쓰지 않는다.
     * 잔고 이동 계획과 현재 김프는 정책이 모르므로 여기서 copy 로 채운다.
     */
    @Suppress("LongParameterList")
    private fun boxDecision(
        source: BoxSignalSource,
        target: Target,
        observation: MarketObservation,
        box: PremiumBox?,
        latest: AccountPnlLatest?,
        loaded: Map<String, MarketAlertState>,
        now: Instant,
    ): MarketDecision {
        val settings = source.settings
        val pair = target.pair
        val pairKey = target.pairKey
        val bar = lastCompleteBar(observation, now)
        if (bar == null || box == null || latest == null) return MarketDecision.NONE
        if (Duration.between(latest.calculatedAt, now) > settings.positionMaxAge) return MarketDecision.NONE

        fun state(key: String, kind: OwnerAlertKind): MarketAlertState = loaded[key] ?: MarketAlertState.initial(key, kind)
        val decision = BoxSignalPolicy.decide(
            BoxSignalInput(pair, box, bar.close, bar.observedAt, latest),
            BoxStates(
                state(MarketKeys.boxEntry(pairKey), OwnerAlertKind.BOX_ENTRY),
                state(MarketKeys.boxExit(pairKey), OwnerAlertKind.BOX_EXIT),
                state(MarketKeys.boxApproach(pairKey), OwnerAlertKind.BOX_APPROACH),
            ),
            settings,
            now,
        )
        val current = observation.current
        return decision.copy(
            notices = decision.notices.map { notice ->
                when (notice) {
                    is MarketNotice.BoxEntry -> notice.copy(
                        current = current,
                        transfer = BoxTransferPlanner.plan(latest.cash, current?.koreaPrice, current?.foreignPrice, settings),
                    )

                    is MarketNotice.BoxExit -> notice.copy(current = current)

                    else -> notice
                }
            },
        )
    }

    /**
     * 박스 밖 극단 판정(#162 design C2~C5). 포지션과 무관하다. 직전 완성 분봉·그날 박스 중 하나라도 없으면 보류 - 상태를 쓰지 않는다.
     * 1초 현재값은 표시용으로 copy 로 채운다.
     */
    @Suppress("LongParameterList")
    private fun extremeDecision(
        source: BoxSignalSource,
        target: Target,
        observation: MarketObservation,
        box: PremiumBox?,
        loaded: Map<String, MarketAlertState>,
        now: Instant,
    ): MarketDecision {
        val bar = lastCompleteBar(observation, now) ?: return MarketDecision.NONE
        if (box == null) return MarketDecision.NONE
        fun state(direction: MarketDirection): MarketAlertState {
            val key = MarketKeys.boxExtreme(target.pairKey, direction)
            return loaded[key] ?: MarketAlertState.initial(key, OwnerAlertKind.PREMIUM_BOX_EXTREME)
        }
        val decision = BoxExtremePolicy.decide(
            BoxExtremeInput(target.pair, box, bar.close, bar.observedAt),
            BoxExtremeStates(state(MarketDirection.UP), state(MarketDirection.DOWN)),
            source.settings.extremeCooldown,
            now,
        )
        val current = observation.current
        return decision.copy(
            notices = decision.notices.map { if (it is MarketNotice.BoxExtreme) it.copy(current = current) else it },
        )
    }

    /** 직전 완성 분봉(observedAt = floorMinute(now) − 1분). 없거나 그보다 오래됐으면 null (#161 design B2). */
    private fun lastCompleteBar(observation: MarketObservation, now: Instant) =
        observation.minutes?.lastOrNull()?.takeIf {
            it.observedAt == now.truncatedTo(ChronoUnit.MINUTES).minus(Duration.ofMinutes(1))
        }

    /**
     * 입력 중 하나라도 읽지 못하면 null - 요약만 보류한다. 박스·손익·에피소드 읽기 실패도 같다(#162 design C10).
     * 박스 기능이 꺼져 있으면 박스 읽기는 success(null) 이라 '박스 없음'으로 나간다.
     */
    private fun summaryInput(batchMarket: BatchMarket, round: Round): DailySummaryInput? {
        val pair = batchMarket.pair
        val windows = round.windows
        val day = attempt("day") {
            aggregations.read(pair, windows.previousDay, AggregationUnit.DAY)
                .firstOrNull { it.observedAt == windows.previousDay.from }
        }
        val rate = attempt("fx") { fx.findLatest(batchMarket.fxBase, batchMarket.fxQuote) }
        val pnl = round.reads.pnl
        val episode = round.reads.episode
        if (listOf(day, rate, pnl, episode, round.boxRead).any { it.isFailure }) return null
        return DailySummaryInput(
            day.getOrNull(),
            batchMarket.fxBase,
            batchMarket.fxQuote,
            rate.getOrNull(),
            pnl.getOrNull(),
            round.boxRead.getOrNull(),
            round.observation.current?.premiumRate,
            episode.getOrNull()?.openedAt,
        )
    }

    private fun <T> observe(source: String, action: () -> T): T? = attempt(source, action).getOrNull()

    /** 읽기 예외는 그 원천만 실패로 본다. 취소는 interrupt 를 복구하고 다시 던진다 (adapter 가 감싼 경우 포함). */
    private fun <T> attempt(source: String, action: () -> T): Result<T> = try {
        Result.success(action())
    } catch (exception: Exception) {
        if (exception.isCancellation()) {
            Thread.currentThread().interrupt()
            throw exception
        }
        // 예외 메시지에는 주소·식별자가 섞일 수 있어 클래스 이름만 남긴다
        log.warn("Owner market observation failed: source={}, error={}", source, exception.javaClass.simpleName)
        Result.failure(exception)
    }

    private fun storeFailure(operation: String, exception: Exception): JobResult {
        log.error("Owner market signal store failed during {}", operation, exception)
        return JobResult.Failure(exception)
    }

    private class Target(val batchMarket: BatchMarket, val pairKey: String) {
        val pair: MarketPair get() = batchMarket.pair
    }

    /** 회차 관측값. [reads] 는 손익·열린 에피소드를 처음 필요한 판정이 한 번 읽고 나머지가 같은 결과를 쓴다(#220). */
    private class Round(
        val windows: MarketWindows,
        val observation: MarketObservation,
        val rawCurrent: PremiumSnapshot?,
        val boxRead: Result<PremiumBox?>,
        val reads: RoundReads,
    )

    /** 읽기 예외는 [attempt] 가 실패로 담아 둔다. 취소는 다시 던져 값을 남기지 않는다 - 회차는 거기서 끝난다. */
    private inner class RoundReads {
        val pnl: Result<AccountPnlLatest?> by lazy(LazyThreadSafetyMode.NONE) { attempt("pnl") { pnlLatest.find() } }
        val episode: Result<OpenEpisodeRef?> by lazy(LazyThreadSafetyMode.NONE) {
            attempt("episode") { openEpisodes?.findOpenEpisode() }
        }
    }

    companion object {
        const val CANCELLED = "cancelled"
        const val VERSION_CONFLICT = "state-version-conflict"
    }
}
