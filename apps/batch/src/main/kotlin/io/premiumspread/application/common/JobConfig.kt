package io.premiumspread.application.common

import io.premiumspread.domain.job.JobId
import java.time.Duration

data class JobConfig(val jobId: JobId, val lockKey: String, val lease: Duration, val executionTimeout: Duration) {
    init {
        require(lockKey.isNotBlank()) { "lockKey must not be blank." }
        require(!lease.isZero && !lease.isNegative) { "lease must be positive." }
        require(!executionTimeout.isZero && !executionTimeout.isNegative) { "executionTimeout must be positive." }
        require(lease > executionTimeout) { "lease must exceed executionTimeout." }
    }
}

fun interface JobConfigProvider {
    fun get(jobId: JobId): JobConfig
}

object DefaultJobConfigProvider : JobConfigProvider {
    override fun get(jobId: JobId): JobConfig = when (jobId) {
        JobId.FX_INGESTION -> JobConfig(jobId, "lock:fx", Duration.ofSeconds(35), Duration.ofSeconds(30))

        JobId.PREMIUM_REALTIME -> JobConfig(jobId, "lock:premium", Duration.ofSeconds(5), Duration.ofSeconds(3))

        JobId.PREMIUM_SUMMARY -> JobConfig(jobId, "lock:aggregation:summary", Duration.ofSeconds(30), Duration.ofSeconds(20))

        JobId.PREMIUM_AGGREGATION_MINUTE -> JobConfig(
            jobId,
            "lock:aggregation:minute",
            Duration.ofSeconds(30),
            Duration.ofSeconds(20),
        )

        JobId.PREMIUM_AGGREGATION_HOUR -> JobConfig(
            jobId,
            "lock:aggregation:hour",
            Duration.ofSeconds(60),
            Duration.ofSeconds(45),
        )

        JobId.PREMIUM_AGGREGATION_DAY -> JobConfig(jobId, "lock:aggregation:day", Duration.ofSeconds(120), Duration.ofSeconds(90))

        JobId.TICKER_AGGREGATION_MINUTE -> JobConfig(
            jobId,
            "lock:ticker:aggregation:minute",
            Duration.ofSeconds(30),
            Duration.ofSeconds(20),
        )

        JobId.TICKER_AGGREGATION_HOUR -> JobConfig(
            jobId,
            "lock:ticker:aggregation:hour",
            Duration.ofSeconds(60),
            Duration.ofSeconds(45),
        )

        JobId.TICKER_AGGREGATION_DAY -> JobConfig(
            jobId,
            "lock:ticker:aggregation:day",
            Duration.ofSeconds(120),
            Duration.ofSeconds(90),
        )

        JobId.BINANCE_TICKER_FLUSH -> JobConfig(jobId, "lock:ticker:flush:binance", Duration.ofSeconds(5), Duration.ofSeconds(3))

        JobId.BITHUMB_TICKER_FLUSH -> JobConfig(jobId, "lock:ticker:flush:bithumb", Duration.ofSeconds(5), Duration.ofSeconds(3))

        JobId.TRADE_PREPARATION_EVALUATION -> JobConfig(
            jobId,
            "lock:trade-preparation:evaluation",
            Duration.ofSeconds(5),
            Duration.ofSeconds(3),
        )

        JobId.TRADE_PREPARATION_RECONCILE -> JobConfig(
            jobId,
            "lock:trade-preparation:reconcile",
            Duration.ofSeconds(30),
            Duration.ofSeconds(20),
        )

        JobId.ACCOUNT_PNL_MONITOR -> JobConfig(
            jobId,
            "lock:account-pnl:monitor",
            Duration.ofSeconds(50),
            Duration.ofSeconds(40),
        )

        JobId.OWNER_ALERT_DELIVERY -> JobConfig(
            jobId,
            "lock:owner-alert:delivery",
            Duration.ofSeconds(50),
            Duration.ofSeconds(40),
        )

        JobId.OWNER_OPS_SIGNAL -> JobConfig(
            jobId,
            "lock:owner-ops:signal",
            Duration.ofSeconds(20),
            Duration.ofSeconds(10),
        )

        JobId.OWNER_MARKET_SIGNAL -> JobConfig(
            jobId,
            "lock:owner-market:signal",
            Duration.ofSeconds(20),
            Duration.ofSeconds(10),
        )

        JobId.ACCOUNT_REALIZED_PNL -> JobConfig(
            jobId,
            "lock:account-pnl:settlement",
            Duration.ofSeconds(150),
            Duration.ofSeconds(120),
        )

        JobId.ACCOUNT_OBSERVATION_RETENTION -> JobConfig(
            jobId,
            "lock:account-pnl:observation-retention",
            Duration.ofSeconds(150),
            Duration.ofSeconds(120),
        )

        JobId.PREMIUM_BOX_BASELINE -> JobConfig(
            jobId,
            "lock:owner-market:box-baseline",
            Duration.ofSeconds(50),
            Duration.ofSeconds(40),
        )

        // 원천 3곳의 7일치 재시도 포함 요청이 수 분 걸릴 수 있다. 매분 호출이라 lease 가 다음 회차와 겹치지 않게 한다
        JobId.PREMIUM_BACKFILL -> JobConfig(
            jobId,
            "lock:premium:backfill",
            Duration.ofMinutes(11),
            Duration.ofMinutes(10),
        )
    }
}
