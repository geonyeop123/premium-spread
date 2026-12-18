package io.premiumspread.infrastructure.batch.backfill

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import io.netty.channel.ChannelOption
import io.netty.handler.timeout.ReadTimeoutHandler
import io.premiumspread.domain.batch.BatchMarket
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.premium.backfill.FxPoint
import io.premiumspread.domain.premium.backfill.PremiumSourceHistory
import io.premiumspread.domain.premium.backfill.PremiumSourceHistoryPort
import io.premiumspread.domain.premium.backfill.SourceCandle
import io.premiumspread.domain.ticker.Currency
import io.premiumspread.infrastructure.batch.exchange.ExchangeRateClientProperties
import org.slf4j.LoggerFactory
import org.springframework.http.HttpHeaders
import org.springframework.http.client.reactive.ReactorClientHttpConnector
import org.springframework.web.reactive.function.client.ClientResponse
import org.springframework.web.reactive.function.client.WebClient
import org.springframework.web.reactive.function.client.WebClientRequestException
import org.springframework.web.util.UriComponentsBuilder
import reactor.core.Exceptions
import reactor.core.publisher.Mono
import reactor.netty.http.client.HttpClient
import reactor.util.retry.Retry
import java.math.BigDecimal
import java.net.URI
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.TreeMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * 빗썸 KRW 1분봉, 바이낸스 USDT-M 선물 1분봉, Twelve Data USD/KRW 1분 환율을 받아 한 구간의 원천을 만든다.
 *
 * 세 원천을 다 받거나 [PremiumSourceHistoryException]을 던진다(D2-A). 요청마다 5xx·429·연결 오류·타임아웃만
 * 지수 backoff로 재시도한다. 예외 메시지에는 API key와 응답 본문을 넣지 않는다.
 */
class PremiumSourceHistoryAdapter(
    private val properties: PremiumBackfillSourceProperties,
    private val fxProperties: ExchangeRateClientProperties,
) : PremiumSourceHistoryPort {
    private val log = LoggerFactory.getLogger(javaClass)
    private val mapper = ObjectMapper().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
    private val webClient: WebClient = WebClient.builder()
        .clientConnector(ReactorClientHttpConnector(httpClient()))
        .defaultHeader("User-Agent", "PremiumSpread-Batch/1.0")
        .codecs { it.defaultCodecs().maxInMemorySize(MAX_BODY_BYTES) }
        .build()

    override fun supports(market: BatchMarket): Boolean =
        market.pair == MarketPair.default(market.pair.symbol) &&
            market.fxBase == Currency.USD &&
            market.fxQuote == Currency.KRW

    override fun load(market: BatchMarket, from: Instant, to: Instant): PremiumSourceHistory {
        require(supports(market)) { "Backfill source does not support market ${market.pair}" }
        require(from < to) { "from must be before to" }
        val symbol = market.pair.symbol.code
        return PremiumSourceHistory(
            korea = source("bithumb") { bithumb("${market.fxQuote.code}-$symbol", from, to) },
            foreign = source("binance") { binance("${symbol}USDT", from, to) },
            fx = source("twelve-data") { fx("${market.fxBase.code}/${market.fxQuote.code}", from, to) },
        )
    }

    private fun <T> source(name: String, block: () -> T): T = try {
        block()
    } catch (exception: PremiumSourceHistoryException) {
        throw exception
    } catch (exception: Exception) {
        val cause = Exceptions.unwrap(exception)
        if (cause is InterruptedException) {
            Thread.currentThread().interrupt()
            throw cause
        }
        throw PremiumSourceHistoryException("$name history request failed: ${cause.javaClass.simpleName}", cause)
    }

    /**
     * 빗썸은 `to` 이전에 있는 봉을 최신순으로 준다(체결 없는 분은 건너뛴다). 가장 오래된 봉을 다음 커서로 삼아 [from]까지
     * 거꾸로 받는다. [from]에 닿기 전에 빈 페이지나 커서가 줄지 않는 페이지가 오면 끝까지 받지 못한 것이라 예외다(D2-A).
     */
    private fun bithumb(market: String, from: Instant, to: Instant): List<SourceCandle> {
        val candles = TreeMap<Instant, SourceCandle>()
        var cursor = to
        while (cursor > from) {
            val uri = UriComponentsBuilder.fromUri(properties.bithumbBaseUrl)
                .path("/v1/candles/minutes/1")
                .queryParam("market", market)
                .queryParam("count", BITHUMB_PAGE)
                .queryParam("to", KST_FORMAT.format(cursor.atZone(KST)))
                .encode().build().toUri()
            val page = get(uri).array().map { node ->
                SourceCandle(
                    minuteAt = LocalDateTime.parse(node.text("candle_date_time_utc")).toInstant(ZoneOffset.UTC),
                    open = node.decimal("opening_price"),
                    high = node.decimal("high_price"),
                    low = node.decimal("low_price"),
                    close = node.decimal("trade_price"),
                )
            }
            if (page.isEmpty()) throw PremiumSourceHistoryException("bithumb history ended before the requested start")
            page.filter { it.minuteAt >= from && it.minuteAt < to }.forEach { candles[it.minuteAt] = it }
            val oldest = page.minOf { it.minuteAt }
            if (oldest >= cursor) throw PremiumSourceHistoryException("bithumb history page did not advance")
            cursor = oldest
            pause()
        }
        return candles.values.toList()
    }

    /**
     * 바이낸스는 `startTime`부터 시간순으로 [BINANCE_PAGE]개씩 준다. 빈 페이지는 남은 구간에 봉이 없다는 뜻이라 결측으로
     * 끝낸다(D2). 봉은 있는데 `startTime`보다 진행하지 않는 페이지는 잘못된 응답이라 예외다(D2-A).
     */
    private fun binance(symbol: String, from: Instant, to: Instant): List<SourceCandle> {
        val candles = TreeMap<Instant, SourceCandle>()
        var start = from
        while (start < to) {
            val uri = UriComponentsBuilder.fromUri(properties.binanceBaseUrl)
                .path("/fapi/v1/klines")
                .queryParam("symbol", symbol)
                .queryParam("interval", "1m")
                .queryParam("startTime", start.toEpochMilli())
                .queryParam("endTime", to.toEpochMilli() - 1)
                .queryParam("limit", BINANCE_PAGE)
                .encode().build().toUri()
            val page = get(uri).array().map { node ->
                SourceCandle(
                    minuteAt = Instant.ofEpochMilli(node[0].asLong()),
                    open = BigDecimal(node[1].asText()),
                    high = BigDecimal(node[2].asText()),
                    low = BigDecimal(node[3].asText()),
                    close = BigDecimal(node[4].asText()),
                )
            }
            if (page.isEmpty()) break
            page.filter { it.minuteAt >= from && it.minuteAt < to }.forEach { candles[it.minuteAt] = it }
            val next = page.maxOf { it.minuteAt }.plus(ONE_MINUTE)
            if (next <= start) throw PremiumSourceHistoryException("binance history page did not advance")
            start = next
            pause()
        }
        return candles.values.toList()
    }

    /**
     * Twelve Data는 요청당 5000개 한도라 [FX_CHUNK] 단위로 나눠 받는다(F2). 첫 조각만 `from − fxLead`에서 시작해
     * 공백 첫 분의 as-of 환율을 확보한다. `status != ok`는 예외다.
     */
    private fun fx(symbol: String, from: Instant, to: Instant): List<FxPoint> {
        val windowFrom = from.minus(properties.fxLead)
        val points = TreeMap<Instant, BigDecimal>()
        var chunkStart = from
        var first = true
        while (chunkStart < to) {
            val chunkEnd = minOf(chunkStart.plus(FX_CHUNK), to)
            val requestStart = if (first) windowFrom else chunkStart
            val uri = UriComponentsBuilder.fromUri(fxProperties.endpoint)
                .path("/time_series")
                .queryParam("symbol", symbol)
                .queryParam("interval", "1min")
                .queryParam("timezone", "UTC")
                .queryParam("start_date", UTC_FORMAT.format(requestStart.atOffset(ZoneOffset.UTC)))
                .queryParam("end_date", UTC_FORMAT.format(chunkEnd.atOffset(ZoneOffset.UTC)))
                .queryParam("outputsize", FX_OUTPUT_SIZE)
                .encode().build().toUri()
            val body = get(uri, authorization = "apikey ${fxProperties.apiKey}")
            if (!body.path("status").asText().equals("ok", ignoreCase = true)) {
                throw PremiumSourceHistoryException(
                    "twelve-data time_series returned status=${body.path("status").asText("missing")} " +
                        "code=${body.path("code").asText("unknown")}",
                )
            }
            body.path("values").forEach { node ->
                val at = LocalDateTime.parse(node.text("datetime"), UTC_FORMAT).toInstant(ZoneOffset.UTC)
                if (at >= windowFrom && at < to) points[at] = node.decimal("close")
            }
            first = false
            chunkStart = chunkEnd
            if (chunkStart < to) pause()
        }
        if (points.isEmpty()) throw PremiumSourceHistoryException("twelve-data returned no fx points for the gap")
        return points.map { (at, rate) -> FxPoint(at, rate) }
    }

    private fun get(uri: URI, authorization: String? = null): JsonNode {
        val retry = Retry.backoff(properties.maxRetries.toLong(), properties.initialBackoff)
            .maxBackoff(properties.maxBackoff)
            .filter(::isRetryable)
            .doBeforeRetry {
                log.warn("Backfill source retry {}/{} path={}", it.totalRetries() + 1, properties.maxRetries, uri.path)
            }
            .onRetryExhaustedThrow { _, signal -> signal.failure() }
        val body = webClient.get()
            .uri(uri)
            .headers { headers -> authorization?.let { headers.set(HttpHeaders.AUTHORIZATION, it) } }
            .exchangeToMono { response -> response.bodyOrError().timeout(properties.readTimeout) }
            .retryWhen(retry)
            .block(properties.requestDeadline())
            ?: throw PremiumSourceHistoryException("empty response from ${uri.path}")
        return mapper.readTree(body)
    }

    private fun ClientResponse.bodyOrError(): Mono<String> {
        val status = statusCode()
        if (status.is2xxSuccessful) return bodyToMono(String::class.java)
        // 오류 본문은 버리고 예외에 넣지 않는다.
        val error = if (status.is5xxServerError || status.value() == TOO_MANY_REQUESTS) {
            RetryableSourceException(status.value())
        } else {
            PremiumSourceHistoryException("source returned HTTP ${status.value()}")
        }
        return releaseBody().then(Mono.error(error))
    }

    private fun isRetryable(throwable: Throwable): Boolean {
        val cause = Exceptions.unwrap(throwable)
        return cause is RetryableSourceException || cause is WebClientRequestException ||
            cause.isTimeout() || cause.cause?.isTimeout() == true
    }

    private fun Throwable.isTimeout(): Boolean = this is TimeoutException || this is io.netty.handler.timeout.TimeoutException

    private fun pause() {
        if (!properties.requestPause.isZero) Thread.sleep(properties.requestPause.toMillis())
    }

    private fun httpClient(): HttpClient = HttpClient.create()
        .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, properties.connectTimeout.toMillis().toInt())
        .responseTimeout(properties.readTimeout)
        .doOnConnected { it.addHandlerLast(ReadTimeoutHandler(properties.readTimeout.toMillis(), TimeUnit.MILLISECONDS)) }

    private fun JsonNode.array(): List<JsonNode> =
        takeIf { it.isArray }?.toList() ?: throw PremiumSourceHistoryException("expected a JSON array")

    private fun JsonNode.text(field: String): String =
        path(field).takeIf { it.isTextual }?.asText() ?: throw PremiumSourceHistoryException("missing field $field")

    private fun JsonNode.decimal(field: String): BigDecimal {
        val node = path(field)
        if (!node.isNumber && !node.isTextual) throw PremiumSourceHistoryException("missing field $field")
        return BigDecimal(node.asText())
    }

    private class RetryableSourceException(status: Int) : RuntimeException("source returned HTTP $status")

    private companion object {
        const val BITHUMB_PAGE = 200
        const val BINANCE_PAGE = 1500
        const val FX_OUTPUT_SIZE = 5000
        const val TOO_MANY_REQUESTS = 429
        const val MAX_BODY_BYTES = 4 * 1024 * 1024
        val FX_CHUNK: Duration = Duration.ofDays(3)
        val ONE_MINUTE: Duration = Duration.of(1, ChronoUnit.MINUTES)
        val KST: ZoneId = ZoneId.of("Asia/Seoul")
        val KST_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        val UTC_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    }
}

/** 원천 요청 실패. 메시지에 API key·응답 본문을 넣지 않는다. */
class PremiumSourceHistoryException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)
