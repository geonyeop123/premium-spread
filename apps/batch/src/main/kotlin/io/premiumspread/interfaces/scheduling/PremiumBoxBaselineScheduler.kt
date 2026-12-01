package io.premiumspread.interfaces.scheduling

import io.premiumspread.application.job.ownermarket.PremiumBoxBaselineJob
import io.premiumspread.config.OwnerMarketAlertEnabledCondition
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Conditional
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * 매분 30초(분 집계 `0 * * * * *` 와 겹치지 않는다)에 박스 기준선 Job 을 한 번 호출한다 (#159 design B8).
 * compute-at·deadline 시각 게이트는 Job 이 Clock 으로 판단한다. 조건은 [io.premiumspread.config.OwnerMarketBoxConfiguration] 과 같다.
 */
@Component
@ConditionalOnBatchScheduling
@Conditional(OwnerMarketAlertEnabledCondition::class)
@ConditionalOnProperty(prefix = "owner-alert.market.box", name = ["enabled"], havingValue = "true", matchIfMissing = true)
class PremiumBoxBaselineScheduler(
    private val job: PremiumBoxBaselineJob,
    @Suppress("unused") private val scheduling: BatchSchedulingProperties,
) {
    @Scheduled(cron = "\${batch.scheduling.premium-box.cron:30 * * * * *}", zone = "\${batch.scheduling.zone:Asia/Seoul}")
    fun compute() {
        job.run()
    }
}
