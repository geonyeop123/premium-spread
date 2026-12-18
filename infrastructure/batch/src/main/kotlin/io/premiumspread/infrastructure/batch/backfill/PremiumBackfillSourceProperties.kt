package io.premiumspread.infrastructure.batch.backfill

import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.validation.annotation.Validated
import java.net.URI
import java.time.Duration

/**
 * 백필 원천(빗썸·바이낸스 1분봉) 설정. Twelve Data는 기존 `exchange-rate.*`의 endpoint·api-key를 쓴다.
 */
@Validated
@ConfigurationProperties(prefix = "premium-backfill.source")
data class PremiumBackfillSourceProperties(
    val bithumbBaseUrl: URI = URI.create("https://api.bithumb.com"),
    val binanceBaseUrl: URI = URI.create("https://fapi.binance.com"),
    val connectTimeout: Duration = Duration.ofSeconds(3),
    val readTimeout: Duration = Duration.ofSeconds(10),
    @field:Min(0)
    @field:Max(10)
    val maxRetries: Int = 3,
    val initialBackoff: Duration = Duration.ofSeconds(1),
    val maxBackoff: Duration = Duration.ofSeconds(10),
    /** 페이지 요청 사이 쉬는 시간. 거래소 요청 한도를 넘지 않게 한다. */
    val requestPause: Duration = Duration.ofMillis(200),
    /** 환율을 공백 시작보다 이만큼 앞에서부터 받는다(as-of 값). */
    val fxLead: Duration = Duration.ofMinutes(30),
) {
    init {
        listOf("bithumb-base-url" to bithumbBaseUrl, "binance-base-url" to binanceBaseUrl).forEach { (name, uri) ->
            require(uri.scheme == "http" || uri.scheme == "https") { "premium-backfill.source.$name must use http or https" }
            require(uri.host != null) { "premium-backfill.source.$name must be absolute" }
        }
        require(connectTimeout.isPositive) { "premium-backfill.source.connect-timeout must be positive" }
        require(readTimeout.isPositive) { "premium-backfill.source.read-timeout must be positive" }
        require(initialBackoff.isPositive) { "premium-backfill.source.initial-backoff must be positive" }
        require(maxBackoff >= initialBackoff) { "premium-backfill.source.max-backoff must be >= initial-backoff" }
        require(!requestPause.isNegative) { "premium-backfill.source.request-pause must not be negative" }
        require(!fxLead.isNegative) { "premium-backfill.source.fx-lead must not be negative" }
    }

    /** 한 요청(재시도 포함)이 넘지 않을 상한. */
    fun requestDeadline(): Duration {
        val attempts = maxRetries.toLong() + 1
        return connectTimeout.plus(readTimeout).multipliedBy(attempts)
            .plus(maxBackoff.multipliedBy(maxRetries.toLong()))
            .plusSeconds(5)
    }
}
