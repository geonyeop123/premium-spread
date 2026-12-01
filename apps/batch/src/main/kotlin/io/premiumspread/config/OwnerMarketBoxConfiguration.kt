package io.premiumspread.config

import io.premiumspread.application.common.JobConfigProvider
import io.premiumspread.application.common.JobExecutor
import io.premiumspread.application.job.ownermarket.PremiumBoxBaselineJob
import io.premiumspread.domain.accountpnl.OwnerAlertOutbox
import io.premiumspread.domain.aggregation.PremiumAggregationReadPort
import io.premiumspread.domain.batch.BatchMarketProvider
import io.premiumspread.domain.owneralert.OwnerAlertRouting
import io.premiumspread.domain.ownermarket.PremiumBoxStore
import io.premiumspread.interfaces.scheduling.ConditionalOnBatchScheduling
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Conditional
import org.springframework.context.annotation.Configuration
import java.time.Clock
import java.time.ZoneId

/**
 * 30일 김프 박스 기준선을 매일 계산·저장한다 (#159 design B7·B12). 박스의 소비자가 시장 신호라
 * owner 시장 알림이 켜진 조건 위에서 `owner-alert.market.box.enabled`(없음 = true)로만 켠다.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBatchScheduling
@Conditional(OwnerMarketAlertEnabledCondition::class)
@ConditionalOnProperty(prefix = "owner-alert.market.box", name = ["enabled"], havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(OwnerMarketBoxProperties::class)
class OwnerMarketBoxConfiguration {
    @Bean
    @Suppress("LongParameterList")
    fun premiumBoxBaselineJob(
        aggregations: PremiumAggregationReadPort,
        market: BatchMarketProvider,
        boxes: PremiumBoxStore,
        outbox: OwnerAlertOutbox,
        routing: OwnerAlertRouting,
        executor: JobExecutor,
        clock: Clock,
        properties: OwnerMarketBoxProperties,
        @Value("\${aggregation.zone:Asia/Seoul}") zone: String,
        jobConfigs: JobConfigProvider,
    ): PremiumBoxBaselineJob = PremiumBoxBaselineJob(
        aggregations,
        market,
        boxes,
        outbox,
        routing,
        executor,
        clock,
        properties.toSettings(),
        ZoneId.of(zone),
        jobConfigs,
    )
}
