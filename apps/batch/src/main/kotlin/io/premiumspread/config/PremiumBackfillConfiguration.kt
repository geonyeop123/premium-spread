package io.premiumspread.config

import io.premiumspread.application.common.JobConfigProvider
import io.premiumspread.application.common.JobExecutor
import io.premiumspread.application.job.aggregation.AggregationWindowPolicy
import io.premiumspread.application.job.ownermarket.PremiumBoxBaselineJob
import io.premiumspread.application.job.premium.BackfillBoxTarget
import io.premiumspread.application.job.premium.PremiumBackfillGate
import io.premiumspread.application.job.premium.PremiumBackfillJob
import io.premiumspread.domain.aggregation.PremiumAggregatePort
import io.premiumspread.domain.aggregation.PremiumAggregationReadPort
import io.premiumspread.domain.batch.BatchMarketProvider
import io.premiumspread.domain.ownermarket.PremiumBoxStore
import io.premiumspread.domain.premium.backfill.PremiumBackfillWritePort
import io.premiumspread.domain.premium.backfill.PremiumSourceHistoryPort
import io.premiumspread.interfaces.scheduling.ConditionalOnBatchScheduling
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Clock

/**
 * 인프라 정지 구간 김프 백필(#195). 게이트는 scheduling 이 켜져 있으면 항상 만들고 시장 알림 Job 이 주입받는다.
 * Job 은 `premium-backfill.enabled`(없음 = true)일 때만 만든다. 원천·쓰기 port 는 필수다 — adapter 가 없는 환경에서
 * 켜면 기동이 실패하므로, 끄려면 `enabled=false` 로 둔다(그때 게이트는 처음부터 열려 있다).
 * 박스 백필은 박스 설정과 저장소가 둘 다 있을 때만 켠다.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBatchScheduling
@EnableConfigurationProperties(PremiumBackfillProperties::class)
class PremiumBackfillConfiguration {
    @Bean
    fun premiumBackfillGate(clock: Clock, properties: PremiumBackfillProperties): PremiumBackfillGate =
        PremiumBackfillGate(clock, properties.gateMaxWait, initiallyOpen = !properties.enabled)

    @Bean
    @ConditionalOnProperty(prefix = "premium-backfill", name = ["enabled"], havingValue = "true", matchIfMissing = true)
    @Suppress("LongParameterList")
    fun premiumBackfillJob(
        aggregations: PremiumAggregationReadPort,
        aggregates: PremiumAggregatePort,
        sources: PremiumSourceHistoryPort,
        writes: PremiumBackfillWritePort,
        market: BatchMarketProvider,
        gate: PremiumBackfillGate,
        executor: JobExecutor,
        clock: Clock,
        windows: AggregationWindowPolicy,
        properties: PremiumBackfillProperties,
        jobConfigs: JobConfigProvider,
        boxes: ObjectProvider<PremiumBoxStore>,
        boxProperties: ObjectProvider<OwnerMarketBoxProperties>,
    ): PremiumBackfillJob = PremiumBackfillJob(
        aggregations,
        aggregates,
        sources,
        writes,
        market,
        gate,
        executor,
        clock,
        windows,
        properties.toSettings(),
        boxTarget(boxes.ifAvailable, boxProperties.ifAvailable),
        jobConfigs,
    )

    private fun boxTarget(boxes: PremiumBoxStore?, properties: OwnerMarketBoxProperties?): BackfillBoxTarget? {
        if (boxes == null || properties == null) return null
        return BackfillBoxTarget(boxes, properties.toSettings(), PremiumBoxBaselineJob.BOX_ZONE)
    }
}
