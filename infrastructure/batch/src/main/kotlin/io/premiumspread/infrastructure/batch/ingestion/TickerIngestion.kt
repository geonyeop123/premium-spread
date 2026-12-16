package io.premiumspread.infrastructure.batch.ingestion

import io.premiumspread.domain.job.OperatorAlert
import io.premiumspread.infrastructure.batch.alert.sendCritical
import io.premiumspread.infrastructure.batch.cache.TickerCacheService
import io.premiumspread.infrastructure.batch.exchange.TickerData
import io.premiumspread.infrastructure.batch.websocket.WebSocketMetrics
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * WebSocket 으로 도착한 [TickerData] 를 in-memory 최신값으로 보관하고 hash 를 갱신하는 거래소 공통 ingestion.
 *
 * - hash 갱신은 메시지 수신 시점 (exchange timestamp 그대로). TTL freshness 의미 보존.
 * - ZSet 저장은 Application flush job 이 1초 주기로 처리 (down-sample).
 * - monotonic check 는 `updateAndGet` CAS 로 atomic — strict 하게 오래된 메시지만 폐기하고 같은 timestamp 는 수용한다.
 * - 캐시 저장 실패 5회 연속 → critical alert.
 *
 * 거래소 구현체는 [exchange] 이름(메트릭 tag·알림 attribute·로그에 쓰는 소문자 식별자)만 넘긴다.
 */
abstract class TickerIngestion(
    private val exchange: String,
    private val tickerCacheService: TickerCacheService,
    private val metrics: WebSocketMetrics,
    private val operatorAlert: OperatorAlert,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val lastTicker = AtomicReference<LatestTicker?>(null)
    private val consecutiveSaveFailures = AtomicInteger(0)

    data class LatestTicker(val ticker: TickerData, val receivedAt: Instant)

    fun onMessage(ticker: TickerData) {
        val now = clock.instant()
        val candidate = LatestTicker(ticker, now)

        // Atomic monotonic CAS — strict하게 오래된 메시지만 폐기. 같은 timestamp 는 수용한다.
        val updated = lastTicker.updateAndGet { prev ->
            if (prev != null && ticker.timestamp.isBefore(prev.ticker.timestamp)) prev else candidate
        }
        if (updated !== candidate) {
            metrics.recordOutOfOrder(exchange)
            log.debug(
                "Discard out-of-order {} ticker: prev={}, current={}",
                exchange,
                updated?.ticker?.timestamp,
                ticker.timestamp,
            )
            return
        }

        // lag 메트릭 (exchange timestamp → now)
        val lagMs = Duration.between(ticker.timestamp, now).toMillis().coerceAtLeast(0)
        metrics.recordLag(exchange, lagMs)

        // Hash 저장 — 실패 시 메트릭 + threshold alert (lastTicker는 이미 갱신됐으므로 ZSet은 다음 flush에서 가능)
        try {
            tickerCacheService.save(ticker)
            consecutiveSaveFailures.set(0)
        } catch (e: Exception) {
            metrics.recordFlushError(exchange, e)
            val failures = consecutiveSaveFailures.incrementAndGet()
            log.warn("{} ingestion hash save failed (consecutive={}): {}", exchange, failures, e.message)
            if (failures >= FAILURE_ALERT_THRESHOLD) {
                operatorAlert.sendCritical(
                    code = "websocket.ingestion.failure",
                    message = "[$exchange] WebSocket ingestion hash 저장 5회 연속 실패: ${e.message}",
                    occurredAt = now,
                    attributes = mapOf("exchange" to exchange),
                )
                consecutiveSaveFailures.set(0)
            }
        }
    }

    fun latest(): LatestTicker? = lastTicker.get()

    private companion object {
        const val FAILURE_ALERT_THRESHOLD = 5
    }
}
