package io.premiumspread.config

import io.premiumspread.application.common.DefaultJobConfigProvider
import io.premiumspread.application.common.JobConfig
import io.premiumspread.application.common.JobConfigProvider
import io.premiumspread.domain.job.JobId
import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * Job lock 설정의 env override. 값의 정본은 [DefaultJobConfigProvider] 하나이고, 여기와 yml 은 기본값을 두지 않는다.
 * 지정한 필드만 기본값 위에 덮고, 빈 lock key 는 미지정으로 본다. 합친 값의 범위 검증은 [JobConfig] init 이 하며,
 * 바인딩 시점에 21개 Job 을 모두 합쳐 봐서 잘못된 조합이면 기동을 멈춘다.
 */
@ConfigurationProperties(prefix = "batch.jobs")
data class BatchJobProperties(
    val fxIngestion: LockOverride = LockOverride(),
    val premiumRealtime: LockOverride = LockOverride(),
    val premiumSummary: LockOverride = LockOverride(),
    val premiumMinute: LockOverride = LockOverride(),
    val premiumHour: LockOverride = LockOverride(),
    val premiumDay: LockOverride = LockOverride(),
    val tickerMinute: LockOverride = LockOverride(),
    val tickerHour: LockOverride = LockOverride(),
    val tickerDay: LockOverride = LockOverride(),
    val binanceFlush: LockOverride = LockOverride(),
    val bithumbFlush: LockOverride = LockOverride(),
    val tradePreparationEvaluation: LockOverride = LockOverride(),
    val tradePreparationReconcile: LockOverride = LockOverride(),
    val accountPnlMonitor: LockOverride = LockOverride(),
    val ownerAlertDelivery: LockOverride = LockOverride(),
    val ownerOpsSignal: LockOverride = LockOverride(),
    val ownerMarketSignal: LockOverride = LockOverride(),
    val accountRealizedPnl: LockOverride = LockOverride(),
    val accountObservationRetention: LockOverride = LockOverride(),
    val premiumBoxBaseline: LockOverride = LockOverride(),
    val premiumBackfill: LockOverride = LockOverride(),
) : JobConfigProvider {
    init {
        JobId.entries.forEach(::get)
    }

    override fun get(jobId: JobId): JobConfig = overrideOf(jobId).applyTo(DefaultJobConfigProvider.get(jobId))

    private fun overrideOf(jobId: JobId): LockOverride = when (jobId) {
        JobId.FX_INGESTION -> fxIngestion
        JobId.PREMIUM_REALTIME -> premiumRealtime
        JobId.PREMIUM_SUMMARY -> premiumSummary
        JobId.PREMIUM_AGGREGATION_MINUTE -> premiumMinute
        JobId.PREMIUM_AGGREGATION_HOUR -> premiumHour
        JobId.PREMIUM_AGGREGATION_DAY -> premiumDay
        JobId.TICKER_AGGREGATION_MINUTE -> tickerMinute
        JobId.TICKER_AGGREGATION_HOUR -> tickerHour
        JobId.TICKER_AGGREGATION_DAY -> tickerDay
        JobId.BINANCE_TICKER_FLUSH -> binanceFlush
        JobId.BITHUMB_TICKER_FLUSH -> bithumbFlush
        JobId.TRADE_PREPARATION_EVALUATION -> tradePreparationEvaluation
        JobId.TRADE_PREPARATION_RECONCILE -> tradePreparationReconcile
        JobId.ACCOUNT_PNL_MONITOR -> accountPnlMonitor
        JobId.OWNER_ALERT_DELIVERY -> ownerAlertDelivery
        JobId.OWNER_OPS_SIGNAL -> ownerOpsSignal
        JobId.OWNER_MARKET_SIGNAL -> ownerMarketSignal
        JobId.ACCOUNT_REALIZED_PNL -> accountRealizedPnl
        JobId.ACCOUNT_OBSERVATION_RETENTION -> accountObservationRetention
        JobId.PREMIUM_BOX_BASELINE -> premiumBoxBaseline
        JobId.PREMIUM_BACKFILL -> premiumBackfill
    }

    /** null(또는 빈 lock key)은 미지정 — [DefaultJobConfigProvider] 값을 쓴다. */
    data class LockOverride(val lockKey: String? = null, val lease: Duration? = null, val executionTimeout: Duration? = null) {
        fun applyTo(default: JobConfig): JobConfig = JobConfig(
            jobId = default.jobId,
            lockKey = lockKey?.takeIf { it.isNotBlank() } ?: default.lockKey,
            lease = lease ?: default.lease,
            executionTimeout = executionTimeout ?: default.executionTimeout,
        )
    }
}
