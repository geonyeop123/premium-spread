package io.premiumspread.interfaces.scheduling

import io.premiumspread.application.job.premium.PremiumBackfillJob
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * 매분 40초(분 집계 0초·박스 기준선 30초와 겹치지 않는다)에 김프 백필 Job 을 한 번 호출한다 (#195 design D1-A).
 * 기동 직후 대기·스캔 주기(`premium-backfill.scan-interval`) 판단은 Job 이 Clock 으로 한다.
 */
@Component
@ConditionalOnBatchScheduling
@ConditionalOnProperty(prefix = "premium-backfill", name = ["enabled"], havingValue = "true", matchIfMissing = true)
class PremiumBackfillScheduler(
    private val job: PremiumBackfillJob,
    @Suppress("unused") private val scheduling: BatchSchedulingProperties,
) {
    @Scheduled(cron = "\${batch.scheduling.premium-backfill.cron:40 * * * * *}", zone = "\${batch.scheduling.zone:Asia/Seoul}")
    fun backfill() {
        job.run()
    }
}
