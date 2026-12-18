package io.premiumspread.infrastructure.common.persistence.jpa.ticker

import io.premiumspread.domain.ticker.Currency
import io.premiumspread.domain.ticker.Exchange
import io.premiumspread.domain.ticker.ExchangeRegion
import io.premiumspread.domain.ticker.Quote
import io.premiumspread.domain.ticker.Symbol
import io.premiumspread.domain.ticker.Ticker
import io.premiumspread.domain.ticker.TickerRepository
import io.premiumspread.domain.ticker.TickerSnapshot
import io.premiumspread.infrastructure.common.cache.ticker.TickerCacheReader
import io.premiumspread.infrastructure.common.persistence.jdbc.ticker.TickerAggregationQueryRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Repository

@Repository
class JpaTickerRepositoryAdapter(
    private val tickerJpaRepository: SpringDataTickerRepository,
    private val tickerCacheReader: TickerCacheReader? = null,
    private val tickerAggregationQueryRepository: TickerAggregationQueryRepository,
) : TickerRepository {

    private val log = LoggerFactory.getLogger(javaClass)

    override fun save(ticker: Ticker): Ticker = tickerJpaRepository.save(ticker)

    override fun findById(id: Long): Ticker? = tickerJpaRepository.findByIdAndDeletedAtIsNull(id)

    override fun findLatest(exchange: Exchange, quote: Quote): Ticker? = tickerJpaRepository.findLatest(
            exchange = exchange,
            baseCode = quote.baseCode,
            currency = quote.currency,
        )

    override fun findLatestSnapshotByExchangeAndSymbol(exchange: String, symbol: String): TickerSnapshot? {
        // 1. 캐시에서 조회
        val cached = tickerCacheReader?.get(exchange, symbol)
        if (cached != null) {
            log.debug("Ticker snapshot cache hit: {}:{}", exchange, symbol)
            return cached.toDomain()
        }

        // 2. 캐시 미스 → 거래소 지역으로 조회 currency 를 정한다. 집계와 ticker 테이블 모두 이 currency row 만 본다(#239).
        val exchangeEnum = try {
            Exchange.valueOf(exchange.uppercase())
        } catch (e: IllegalArgumentException) {
            log.warn("Unknown exchange: {}", exchange)
            return null
        }
        val currency = if (exchangeEnum.region == ExchangeRegion.KOREA) Currency.KRW else Currency.USD

        // 3. 집계 테이블 (ticker_minute)
        log.debug("Ticker snapshot cache miss, falling back to aggregation: {}:{}:{}", exchange, symbol, currency)
        val aggregation = tickerAggregationQueryRepository.findLatestMinute(exchange, symbol, currency.name)
        if (aggregation != null) {
            log.debug("Ticker snapshot found in aggregation: {}:{}", exchange, symbol)
            return TickerSnapshot(
                exchange = aggregation.exchange,
                symbol = aggregation.symbol,
                currency = aggregation.currency,
                price = aggregation.close,
                volume = null,
                observedAt = aggregation.observedAt,
            )
        }

        // 4. 집계 데이터도 없으면 ticker 테이블
        log.debug("Ticker snapshot falling back to DB: {}:{}:{}", exchange, symbol, currency)
        return tickerJpaRepository.findLatest(
            exchange = exchangeEnum,
            baseCode = symbol.uppercase(),
            currency = currency,
        )?.let { ticker ->
            TickerSnapshot(
                exchange = ticker.exchange.name,
                symbol = ticker.quote.baseCode,
                currency = ticker.quote.currency.name,
                price = ticker.price,
                volume = null,
                observedAt = ticker.observedAt,
            )
        }
    }

    override fun findAllByExchangeAndSymbol(exchange: Exchange, symbol: Symbol): List<Ticker> =
        tickerJpaRepository.findAllByExchangeAndSymbol(
            exchange = exchange,
            symbol = symbol.code,
        )
}
