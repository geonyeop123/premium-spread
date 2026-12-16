package io.premiumspread.infrastructure.batch.ingestion.bithumb

import io.premiumspread.domain.job.OperatorAlert
import io.premiumspread.infrastructure.batch.cache.TickerCacheService
import io.premiumspread.infrastructure.batch.ingestion.TickerIngestion
import io.premiumspread.infrastructure.batch.websocket.WebSocketMetrics
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * 빗썸 WebSocket ingestion. 공통 규칙은 [TickerIngestion] 참고.
 *
 * 빗썸 응답은 HHmmss 정밀도이므로 동일 second 내 새 메시지가 정상이라 같은 timestamp 를 수용한다.
 */
@Component
@Profile("!test")
class BithumbTickerIngestion(
    tickerCacheService: TickerCacheService,
    metrics: WebSocketMetrics,
    operatorAlert: OperatorAlert,
    clock: Clock,
) : TickerIngestion(EXCHANGE, tickerCacheService, metrics, operatorAlert, clock) {
    private companion object {
        const val EXCHANGE = "bithumb"
    }
}
