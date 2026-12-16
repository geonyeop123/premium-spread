package io.premiumspread.infrastructure.batch.ingestion.binance

import io.premiumspread.domain.job.OperatorAlert
import io.premiumspread.infrastructure.batch.cache.TickerCacheService
import io.premiumspread.infrastructure.batch.ingestion.TickerIngestion
import io.premiumspread.infrastructure.batch.websocket.WebSocketMetrics
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * 바이낸스 WebSocket(@bookTicker) ingestion. 공통 규칙은 [TickerIngestion] 참고.
 *
 * bookTicker 는 동일 eventTime ms 에 복수 push 가 정상이라 같은 timestamp 를 수용한다.
 */
@Component
@Profile("!test")
class BinanceTickerIngestion(
    tickerCacheService: TickerCacheService,
    metrics: WebSocketMetrics,
    operatorAlert: OperatorAlert,
    clock: Clock,
) : TickerIngestion(EXCHANGE, tickerCacheService, metrics, operatorAlert, clock) {
    private companion object {
        const val EXCHANGE = "binance"
    }
}
