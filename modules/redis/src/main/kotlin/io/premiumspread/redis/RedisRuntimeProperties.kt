package io.premiumspread.redis

import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.core.env.Environment
import org.springframework.validation.annotation.Validated

@Validated
@ConfigurationProperties(prefix = "redis")
data class RedisFeatureProperties(val enabled: Boolean = true)

/** Spring Data Redis(Lettuce) 단일 접속 설정 계약. */
@Validated
@ConfigurationProperties(prefix = "spring.data.redis")
data class RedisRuntimeProperties(
    @field:NotBlank val host: String = "localhost",
    @field:Min(1) @field:Max(65_535) val port: Int = 6_379,
    val password: String? = null,
)

/** 운영 profile에서 Spring Redis의 localhost/empty-password fallback을 차단한다. */
class ProductionRedisSettingsValidator(environment: Environment, properties: RedisRuntimeProperties) {
    init {
        if (environment.activeProfiles.contains("prd")) {
            require(properties.host != "localhost" && properties.host != "127.0.0.1") {
                "prd redis must not use a local address"
            }
            require(!properties.password.isNullOrBlank()) { "prd redis password must not be empty" }
        }
    }
}
