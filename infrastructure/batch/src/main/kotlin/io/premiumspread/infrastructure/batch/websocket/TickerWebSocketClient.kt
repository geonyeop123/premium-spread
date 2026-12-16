package io.premiumspread.infrastructure.batch.websocket

import io.micrometer.core.instrument.Counter
import io.micrometer.core.instrument.MeterRegistry
import io.premiumspread.domain.job.OperatorAlert
import io.premiumspread.infrastructure.batch.alert.sendCritical
import io.premiumspread.infrastructure.batch.exchange.TickerData
import io.premiumspread.infrastructure.batch.ingestion.TickerIngestion
import jakarta.annotation.PostConstruct
import jakarta.annotation.PreDestroy
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationListener
import org.springframework.context.event.ContextClosedEvent
import org.springframework.core.Ordered
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * 거래소 ticker WebSocket client 공통 뼈대.
 *
 * - 생명주기: `@PostConstruct` 시작, `@PreDestroy`·루트 `ContextClosedEvent` 정지(멱등), [Ordered.HIGHEST_PRECEDENCE].
 * - payload 는 [parse] 결과를 ingestion 으로 넘긴다. 종료 신호 이후 도착한 payload 는 버린다.
 * - parse 실패는 `ws.parse.error{exchange}` counter 증가 + 5회 연속 시 critical alert.
 *
 * 서브클래스는 [parse], 구독 메시지, ping 정책([heartbeat])만 정한다.
 */
abstract class TickerWebSocketClient(
    private val exchange: String,
    private val ingestion: TickerIngestion,
    private val metrics: WebSocketMetrics,
    private val operatorAlert: OperatorAlert,
    meterRegistry: MeterRegistry,
    private val endpoint: String,
    subscribeMessage: String?,
    heartbeat: HeartbeatPolicy,
    connection: WebSocketStreamProperties.Connection,
) : ApplicationListener<ContextClosedEvent>,
    Ordered {
    private val log = LoggerFactory.getLogger(javaClass)
    private val consecutiveParseErrors = AtomicInteger(0)
    private val parseErrorCounter: Counter = Counter.builder("ws.parse.error")
        .tag("exchange", exchange)
        .register(meterRegistry)
    private val stopped = AtomicBoolean(false)

    private val manager = WebSocketConnectionManager(
        config = WebSocketConnectionConfig(
            exchange = exchange,
            url = endpoint,
            subscribeMessage = subscribeMessage,
            firstMessageTimeout = connection.firstMessageTimeout,
            idleTimeout = connection.idleTimeout,
            heartbeat = heartbeat,
            onMessage = ::handlePayload,
        ),
        metrics = metrics,
        operatorAlert = operatorAlert,
        initialBackoff = connection.initialBackoff,
        maxBackoff = connection.maxBackoff,
        watchdogCheckInterval = connection.watchdogInterval,
    )

    @PostConstruct
    fun startDefault() {
        log.info("Starting {} WebSocket client: {}", exchange, endpoint)
        manager.start()
    }

    /**
     * 자식 컨텍스트(management 등) 종료 이벤트는 부모 리스너로 전파되므로 루트 컨텍스트 종료만 받는다.
     * 판정 규칙은 `JobExecutor` 와 같다.
     */
    private fun isOwnContextEvent(event: ContextClosedEvent): Boolean = event.applicationContext.parent == null

    override fun onApplicationEvent(event: ContextClosedEvent) {
        if (isOwnContextEvent(event)) stop()
    }

    override fun getOrder(): Int = Ordered.HIGHEST_PRECEDENCE

    @PreDestroy
    fun stop() {
        // ContextClosedEvent 와 @PreDestroy 가 모두 부르므로 멱등. 종료 신호 이후 도착 tick 은 handlePayload 에서 버린다.
        if (stopped.compareAndSet(false, true)) {
            log.info("Stopping {} WebSocket client", exchange)
        }
        manager.stop()
    }

    internal fun handlePayload(payload: String) {
        if (stopped.get()) return
        // parse 가 null 이면 parse 실패와 구독 응답 등 정상 비-ticker 메시지를 구분하지 않고 "수용 불가 메시지"로 버린다.
        val ticker = parse(payload) ?: return
        consecutiveParseErrors.set(0)
        ingestion.onMessage(ticker)
    }

    internal abstract fun parse(payload: String): TickerData?

    protected fun parseFailure(reason: String): TickerData? {
        parseErrorCounter.increment()
        val failures = consecutiveParseErrors.incrementAndGet()
        log.warn("{} parse error ({}): {}", exchange, failures, reason)
        if (failures >= PARSE_FAILURE_ALERT_THRESHOLD) {
            operatorAlert.sendCritical(
                code = "websocket.parse.failure",
                message = "[$exchange] WebSocket 메시지 parse 5회 연속 실패: $reason",
                occurredAt = Instant.ofEpochMilli(metrics.currentEpochMilli()),
                attributes = mapOf("exchange" to exchange),
            )
            consecutiveParseErrors.set(0)
        }
        return null
    }

    private companion object {
        const val PARSE_FAILURE_ALERT_THRESHOLD = 5
    }
}
