package io.premiumspread.config

import io.premiumspread.domain.aggregation.AggregationZone
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * 집계 zone 배선. 값은 [AggregationProperties] 가 소유하고 이 클래스는 그것을 Domain 값
 * [AggregationZone] 으로 옮기기만 한다. Facade 는 `config` 타입 대신 이 값을 받는다.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AggregationProperties::class)
class AggregationConfiguration {

    @Bean
    fun aggregationZone(properties: AggregationProperties): AggregationZone = properties.aggregationZone
}
