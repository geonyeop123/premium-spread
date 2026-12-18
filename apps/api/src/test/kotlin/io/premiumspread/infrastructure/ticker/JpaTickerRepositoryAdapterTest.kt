package io.premiumspread.infrastructure.ticker

import io.premiumspread.infrastructure.common.cache.ticker.CachedTicker
import io.premiumspread.infrastructure.common.cache.ticker.TickerCacheReader
import io.premiumspread.infrastructure.common.persistence.jdbc.ticker.TickerAggregationSnapshot

import io.premiumspread.infrastructure.common.persistence.jdbc.ticker.TickerAggregationQueryRepository
import io.premiumspread.infrastructure.common.persistence.jpa.ticker.JpaTickerRepositoryAdapter
import io.premiumspread.infrastructure.common.persistence.jpa.ticker.SpringDataTickerRepository
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.premiumspread.domain.ticker.Currency
import io.premiumspread.domain.ticker.Exchange
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant

class JpaTickerRepositoryAdapterTest {

    private lateinit var tickerJpaRepository: SpringDataTickerRepository
    private lateinit var tickerCacheReader: TickerCacheReader
    private lateinit var tickerAggregationQueryRepository: TickerAggregationQueryRepository
    private lateinit var repository: JpaTickerRepositoryAdapter

    @BeforeEach
    fun setUp() {
        tickerJpaRepository = mockk()
        tickerCacheReader = mockk()
        tickerAggregationQueryRepository = mockk()
        repository = JpaTickerRepositoryAdapter(
            tickerJpaRepository = tickerJpaRepository,
            tickerCacheReader = tickerCacheReader,
            tickerAggregationQueryRepository = tickerAggregationQueryRepository,
        )
    }

    @Nested
    inner class FindLatestSnapshotByExchangeAndSymbol {

        @Test
        fun `캐시 hit이면 캐시값으로 스냅샷을 반환한다`() {
            val cached = CachedTicker(
                exchange = "BITHUMB",
                symbol = "BTC",
                currency = "KRW",
                price = BigDecimal("129555000"),
                volume = BigDecimal("10.5"),
                timestamp = Instant.parse("2024-01-01T00:00:00Z"),
            )
            every { tickerCacheReader.get("bithumb", "btc") } returns cached

            val result = repository.findLatestSnapshotByExchangeAndSymbol("bithumb", "btc")

            assertThat(result).isNotNull
            assertThat(result!!.exchange).isEqualTo("BITHUMB")
            assertThat(result.symbol).isEqualTo("BTC")
            assertThat(result.currency).isEqualTo("KRW")
            assertThat(result.price).isEqualByComparingTo(BigDecimal("129555000"))
            assertThat(result.volume).isEqualByComparingTo(BigDecimal("10.5"))
            verify(exactly = 0) { tickerAggregationQueryRepository.findLatestMinute(any(), any(), any()) }
            verify(exactly = 0) { tickerJpaRepository.findLatest(any(), any(), any()) }
        }

        @Test
        fun `캐시 miss + aggregation hit이면 close를 price로 사용하여 스냅샷을 반환한다`() {
            every { tickerCacheReader.get("bithumb", "btc") } returns null

            val aggregation = TickerAggregationSnapshot(
                exchange = "BITHUMB",
                symbol = "BTC",
                currency = "KRW",
                high = BigDecimal("130000000"),
                low = BigDecimal("128000000"),
                open = BigDecimal("129000000"),
                close = BigDecimal("129500000"),
                avg = BigDecimal("129200000"),
                count = 60,
                observedAt = Instant.parse("2024-01-01T00:00:00Z"),
            )
            every { tickerAggregationQueryRepository.findLatestMinute("bithumb", "btc", "KRW") } returns aggregation

            val result = repository.findLatestSnapshotByExchangeAndSymbol("bithumb", "btc")

            assertThat(result).isNotNull
            assertThat(result!!.exchange).isEqualTo("BITHUMB")
            assertThat(result.symbol).isEqualTo("BTC")
            assertThat(result.currency).isEqualTo("KRW")
            assertThat(result.price).isEqualByComparingTo(BigDecimal("129500000"))
            assertThat(result.volume).isNull()
            verify(exactly = 0) { tickerJpaRepository.findLatest(any(), any(), any()) }
        }

        @Test
        fun `캐시 miss + aggregation miss + DB hit이면 ticker에서 스냅샷을 반환한다`() {
            every { tickerCacheReader.get("bithumb", "btc") } returns null
            every { tickerAggregationQueryRepository.findLatestMinute("bithumb", "btc", "KRW") } returns null

            val ticker = io.premiumspread.domain.ticker.Ticker.create(
                exchange = Exchange.BITHUMB,
                quote = io.premiumspread.domain.ticker.Quote.coin(
                    io.premiumspread.domain.ticker.Symbol("BTC"),
                    Currency.KRW,
                ),
                price = BigDecimal("129555000"),
                observedAt = Instant.parse("2024-01-01T00:00:00Z"),
            )
            every {
                tickerJpaRepository.findLatest(Exchange.BITHUMB, "BTC", Currency.KRW)
            } returns ticker

            val result = repository.findLatestSnapshotByExchangeAndSymbol("bithumb", "btc")

            assertThat(result).isNotNull
            assertThat(result!!.exchange).isEqualTo("BITHUMB")
            assertThat(result.symbol).isEqualTo("BTC")
            assertThat(result.currency).isEqualTo("KRW")
            assertThat(result.price).isEqualByComparingTo(BigDecimal("129555000"))
        }

        @Test
        fun `Binance의 DB fallback은 USD ticker를 조회한다`() {
            every { tickerCacheReader.get("binance", "btc") } returns null
            every { tickerAggregationQueryRepository.findLatestMinute("binance", "btc", "USD") } returns null
            val ticker = io.premiumspread.domain.ticker.Ticker.create(
                exchange = Exchange.BINANCE,
                quote = io.premiumspread.domain.ticker.Quote.coin(
                    io.premiumspread.domain.ticker.Symbol("BTC"),
                    Currency.USD,
                ),
                price = BigDecimal("89277"),
                observedAt = Instant.parse("2024-01-01T00:00:00Z"),
            )
            every {
                tickerJpaRepository.findLatest(Exchange.BINANCE, "BTC", Currency.USD)
            } returns ticker

            val result = repository.findLatestSnapshotByExchangeAndSymbol("binance", "btc")

            assertThat(result!!.currency).isEqualTo("USD")
            assertThat(result.price).isEqualByComparingTo("89277")
        }

        @Test
        fun `모든 소스에서 조회 실패하면 null을 반환한다`() {
            every { tickerCacheReader.get("bithumb", "btc") } returns null
            every { tickerAggregationQueryRepository.findLatestMinute("bithumb", "btc", "KRW") } returns null
            every {
                tickerJpaRepository.findLatest(Exchange.BITHUMB, "BTC", Currency.KRW)
            } returns null

            val result = repository.findLatestSnapshotByExchangeAndSymbol("bithumb", "btc")

            assertThat(result).isNull()
        }

        @Test
        fun `알 수 없는 exchange이면 집계를 조회하지 않고 null을 반환한다`() {
            every { tickerCacheReader.get("unknown", "btc") } returns null

            val result = repository.findLatestSnapshotByExchangeAndSymbol("unknown", "btc")

            assertThat(result).isNull()
            verify(exactly = 0) { tickerAggregationQueryRepository.findLatestMinute(any(), any(), any()) }
        }

        @Test
        fun `Binance 캐시 miss면 USD 집계를 조회해 그 row로 스냅샷을 만든다`() {
            every { tickerCacheReader.get("binance", "btc") } returns null
            every { tickerAggregationQueryRepository.findLatestMinute("binance", "btc", "USD") } returns
                TickerAggregationSnapshot(
                    exchange = "BINANCE",
                    symbol = "BTC",
                    currency = "USD",
                    high = BigDecimal("89300"),
                    low = BigDecimal("89200"),
                    open = BigDecimal("89250"),
                    close = BigDecimal("89277"),
                    avg = BigDecimal("89260"),
                    count = 60,
                    observedAt = Instant.parse("2024-01-01T00:00:00Z"),
                )

            val result = repository.findLatestSnapshotByExchangeAndSymbol("binance", "btc")

            assertThat(result!!.currency).isEqualTo("USD")
            assertThat(result.price).isEqualByComparingTo("89277")
            verify(exactly = 0) { tickerJpaRepository.findLatest(any(), any(), any()) }
        }
    }
}
