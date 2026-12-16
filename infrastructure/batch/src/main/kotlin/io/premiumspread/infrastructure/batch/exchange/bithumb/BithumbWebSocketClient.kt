package io.premiumspread.infrastructure.batch.exchange.bithumb

import com.fasterxml.jackson.databind.ObjectMapper
import io.micrometer.core.instrument.MeterRegistry
import io.premiumspread.domain.job.OperatorAlert
import io.premiumspread.infrastructure.batch.exchange.TickerData
import io.premiumspread.infrastructure.batch.ingestion.bithumb.BithumbTickerIngestion
import io.premiumspread.infrastructure.batch.websocket.HeartbeatPolicy
import io.premiumspread.infrastructure.batch.websocket.TickerWebSocketClient
import io.premiumspread.infrastructure.batch.websocket.WebSocketMetrics
import io.premiumspread.infrastructure.batch.websocket.WebSocketStreamProperties
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 빗썸 BTC_KRW 현물 ticker WebSocket 구독.
 *
 * - URL: wss://pubwss.bithumb.com/pub/ws
 * - 연결 직후 subscribe 메시지: {"type":"ticker","symbols":["BTC_KRW"],"tickTypes":["24H"]}
 * - idle 60초 종료 정책 대응 → ClientPing 30s 주기.
 */
@Component
@Profile("!test")
class BithumbWebSocketClient(
    ingestion: BithumbTickerIngestion,
    metrics: WebSocketMetrics,
    operatorAlert: OperatorAlert,
    private val objectMapper: ObjectMapper,
    meterRegistry: MeterRegistry,
    properties: WebSocketStreamProperties,
) : TickerWebSocketClient(
    exchange = EXCHANGE,
    ingestion = ingestion,
    metrics = metrics,
    operatorAlert = operatorAlert,
    meterRegistry = meterRegistry,
    endpoint = properties.bithumb.endpoint.toASCIIString(),
    subscribeMessage = subscribeMessage(properties.bithumb),
    heartbeat = HeartbeatPolicy.ClientPing(interval = PING_INTERVAL, pingMessage = PING_MESSAGE),
    connection = properties.connection,
) {
    private val stream = properties.bithumb

    // Every validation return drops an untrusted websocket payload before it reaches the ingestion port.
    @Suppress("ReturnCount")
    override fun parse(payload: String): TickerData? {
        return try {
            val msg = objectMapper.readValue(payload, BithumbWebSocketTickerMessage::class.java)
            if (msg.type != "ticker") return null
            val content = msg.content ?: return null
            val price = content.closePrice.toBigDecimalOrNull()
                ?: return parseFailure("invalid price: ${content.closePrice}")
            if (!content.symbol.equals(stream.pairCode(), ignoreCase = true)) {
                return parseFailure("unexpected symbol: ${content.symbol}")
            }
            val symbol = stream.symbol.uppercase()
            val currency = stream.quote.uppercase()
            // exchange timestamp 파싱 실패 시 메시지 폐기 (현재 시각 합성 금지 — stale/replay 검출 정확성 보존)
            val timestamp = parseTimestamp(content.date, content.time)
                ?: return parseFailure("missing or malformed date/time: ${content.date} ${content.time}")

            TickerData(
                exchange = EXCHANGE_UPPER,
                symbol = symbol,
                currency = currency,
                price = price,
                volume = content.volume?.toBigDecimalOrNull(),
                timestamp = timestamp,
            )
        } catch (e: Exception) {
            parseFailure("exception: ${e.javaClass.simpleName} ${e.message}")
        }
    }

    private fun parseTimestamp(date: String?, time: String?): Instant? {
        if (date.isNullOrBlank() || time.isNullOrBlank()) return null
        return try {
            val formatter = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
            val ldt = LocalDateTime.parse(date + time, formatter)
            ldt.atZone(ZoneId.of("Asia/Seoul")).toInstant()
        } catch (e: Exception) {
            null
        }
    }

    private companion object {
        const val EXCHANGE = "bithumb"
        const val EXCHANGE_UPPER = "BITHUMB"
        val PING_INTERVAL: Duration = Duration.ofSeconds(30)
        const val PING_MESSAGE = """{"type":"ping"}"""

        fun subscribeMessage(stream: WebSocketStreamProperties.Stream): String =
            """{"type":"ticker","symbols":["${stream.pairCode()}"],"tickTypes":["24H"]}"""
    }
}
