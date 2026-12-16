package io.premiumspread.config

import io.premiumspread.domain.batch.BatchMarketProvider
import io.premiumspread.infrastructure.batch.BatchInfrastructureAutoConfiguration
import io.premiumspread.infrastructure.batch.BatchMarketProperties
import io.premiumspread.infrastructure.batch.BatchMarketStreamConsistencyValidator
import io.premiumspread.infrastructure.batch.websocket.WebSocketStreamProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * 운영과 같은 `batch.market` 바인딩·검증기·provider 를 배선 테스트에 올린다.
 *
 * provider 와 검증기는 운영 [BatchInfrastructureAutoConfiguration] 의 bean 메서드를 그대로 부른다 —
 * 테스트용 사본을 두면 운영 검증기가 거절하는 값을 테스트가 통과시킬 수 있다.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(BatchMarketProperties::class, WebSocketStreamProperties::class)
class ProductionMarketBinding {
    private val infra = BatchInfrastructureAutoConfiguration()

    @Bean
    fun batchMarketProvider(properties: BatchMarketProperties): BatchMarketProvider = infra.batchMarketProvider(properties)

    @Bean
    fun batchMarketStreamConsistencyValidator(
        market: BatchMarketProperties,
        streams: WebSocketStreamProperties,
    ): BatchMarketStreamConsistencyValidator = infra.batchMarketStreamConsistencyValidator(market, streams)
}
