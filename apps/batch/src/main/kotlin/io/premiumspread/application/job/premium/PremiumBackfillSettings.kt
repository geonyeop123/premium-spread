package io.premiumspread.application.job.premium

import io.premiumspread.domain.ownermarket.PremiumBoxSettings
import io.premiumspread.domain.ownermarket.PremiumBoxStore
import java.time.Duration
import java.time.ZoneId

/** [PremiumBackfillJob] 주기·범위 설정 (#195 design D4, plan P1·P2). */
data class PremiumBackfillSettings(
    val lookback: Duration = Duration.ofDays(7),
    val scanInterval: Duration = Duration.ofMinutes(10),
    val rollupSettle: Duration = Duration.ofMinutes(2),
    val flatFillMaxMinutes: Int = 5,
    val maxBatchesPerScan: Int = 3,
    val batchJoinGap: Duration = Duration.ofHours(6),
    val batchMaxSpan: Duration = Duration.ofDays(3),
    val redisMinuteRetention: Duration = Duration.ofHours(25),
) {
    init {
        require(lookback >= Duration.ofDays(1)) { "premium-backfill.lookback must be at least 1d" }
        require(scanInterval.isPositive) { "premium-backfill.scan-interval must be positive" }
        require(!rollupSettle.isNegative) { "premium-backfill.rollup-settle must not be negative" }
        require(flatFillMaxMinutes >= 0) { "premium-backfill.flat-fill-max-minutes must not be negative" }
        require(maxBatchesPerScan >= 1) { "premium-backfill.max-batches-per-scan must be at least 1" }
        require(!batchJoinGap.isNegative) { "batch-join-gap must not be negative" }
        require(batchMaxSpan.isPositive) { "batch-max-span must be positive" }
        require(redisMinuteRetention.isPositive) { "redis-minute-retention must be positive" }
    }
}

/** 백필 뒤 지난 날짜 박스를 채울 대상. 박스 기능이 꺼져 있으면 Job 에 null 로 넘긴다. */
data class BackfillBoxTarget(val store: PremiumBoxStore, val settings: PremiumBoxSettings, val zone: ZoneId)
