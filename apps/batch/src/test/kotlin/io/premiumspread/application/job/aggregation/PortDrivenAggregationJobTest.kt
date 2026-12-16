package io.premiumspread.application.job.aggregation

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.premiumspread.application.common.JobExecutor
import io.premiumspread.application.common.JobResult
import io.premiumspread.config.AggregationProperties
import io.premiumspread.domain.aggregation.AggregationUnit
import io.premiumspread.domain.aggregation.PremiumAggregatePort
import io.premiumspread.domain.aggregation.PremiumSummaryPeriod
import io.premiumspread.domain.aggregation.TickerAggregatePort
import io.premiumspread.domain.aggregation.TickerAggregationSnapshot
import io.premiumspread.domain.batch.BatchMarket
import io.premiumspread.domain.batch.BatchMarketProvider
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.premium.PremiumAggregationSnapshot
import io.premiumspread.domain.ticker.Currency
import io.premiumspread.domain.ticker.Exchange
import io.premiumspread.domain.ticker.Quote
import io.premiumspread.domain.ticker.Symbol
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class PortDrivenAggregationJobTest {
    private val premiumPort = mockk<PremiumAggregatePort>(relaxed = true)
    private val tickerPort = mockk<TickerAggregatePort>(relaxed = true)
    private val marketProvider = mockk<BatchMarketProvider>()
    private val executor = mockk<JobExecutor>()
    private val clock = Clock.fixed(Instant.parse("2026-07-14T12:34:56Z"), ZoneOffset.UTC)
    private val windowPolicy = AggregationWindowPolicy(AggregationProperties())
    private val market = market()

    @BeforeEach
    fun setUp() {
        every { executor.execute(any(), any()) } answers { secondArg<() -> JobResult>().invoke() }
        every { marketProvider.defaultMarket() } returns market
    }

    @Test
    fun `premium minute job은 raw aggregate를 읽고 같은 window에 저장한다`() {
        val snapshot = premiumSnapshot()
        every { premiumPort.aggregate(market.pair, null, any()) } returns snapshot
        val job = PremiumAggregationJob(premiumPort, marketProvider, executor, clock, windowPolicy)

        assertThat(job.aggregateMinute()).isEqualTo(JobResult.Success)
        verify { premiumPort.save(AggregationUnit.MINUTE, any(), snapshot) }
    }

    @Test
    fun `ticker hour job은 configured 양 거래소를 minute source에서 집계한다`() {
        every { tickerPort.aggregate(any(), any(), AggregationUnit.MINUTE, any()) } answers {
            tickerSnapshot(firstArg(), secondArg())
        }
        val job = TickerAggregationJob(tickerPort, marketProvider, executor, clock, windowPolicy)

        assertThat(job.aggregateHour()).isEqualTo(JobResult.Success)
        verify(exactly = 1) { tickerPort.aggregate(Exchange.BITHUMB, market.koreaQuote, AggregationUnit.MINUTE, any()) }
        verify(exactly = 1) { tickerPort.aggregate(Exchange.BINANCE, market.foreignQuote, AggregationUnit.MINUTE, any()) }
        verify(exactly = 2) { tickerPort.save(AggregationUnit.HOUR, any(), any()) }
    }

    @Test
    fun `ticker 첫 거래소가 실패해도 둘째 거래소를 저장하고 Failure를 반환한다`() {
        val failure = IllegalStateException("bithumb down")
        every { tickerPort.aggregate(Exchange.BITHUMB, any(), any(), any()) } throws failure
        every { tickerPort.aggregate(Exchange.BINANCE, any(), any(), any()) } answers { tickerSnapshot(firstArg(), secondArg()) }
        val job = TickerAggregationJob(tickerPort, marketProvider, executor, clock, windowPolicy)

        val result = job.aggregateMinute()

        assertThat(result).isEqualTo(JobResult.Failure(failure))
        verify(exactly = 1) { tickerPort.save(AggregationUnit.MINUTE, any(), match { it.exchange == Exchange.BINANCE }) }
    }

    @Test
    fun `ticker 두 거래소가 모두 실패하면 첫 예외가 원인이고 둘째는 suppressed다`() {
        val first = IllegalStateException("bithumb down")
        val second = IllegalStateException("binance down")
        every { tickerPort.aggregate(Exchange.BITHUMB, any(), any(), any()) } throws first
        every { tickerPort.aggregate(Exchange.BINANCE, any(), any(), any()) } throws second
        val job = TickerAggregationJob(tickerPort, marketProvider, executor, clock, windowPolicy)

        val result = job.aggregateMinute() as JobResult.Failure

        assertThat(result.exception).isSameAs(first)
        assertThat(result.exception.suppressed).containsExactly(second)
    }

    @Test
    fun `ticker 두 거래소 모두 데이터가 없으면 no_data로 건너뛴다`() {
        every { tickerPort.aggregate(any(), any(), any(), any()) } returns null
        val job = TickerAggregationJob(tickerPort, marketProvider, executor, clock, windowPolicy)

        assertThat(job.aggregateMinute()).isEqualTo(JobResult.Skipped("no_data"))
        verify(exactly = 0) { tickerPort.save(any(), any(), any()) }
    }

    @Test
    fun `summary period 하나가 실패하면 Failure이고 나머지 period는 저장된다`() {
        val failure = IllegalStateException("redis down")
        val snapshot = premiumSnapshot()
        every { premiumPort.calculateSummary(market.pair, any(), any()) } returns snapshot
        every { premiumPort.calculateSummary(market.pair, PremiumSummaryPeriod.TEN_MINUTES, any()) } throws failure
        val job = PremiumAggregationJob(premiumPort, marketProvider, executor, clock, windowPolicy)

        val result = job.updateSummary()

        assertThat(result).isEqualTo(JobResult.Failure(failure))
        PremiumSummaryPeriod.entries.filterNot { it == PremiumSummaryPeriod.TEN_MINUTES }.forEach { period ->
            verify(exactly = 1) { premiumPort.saveSummary(period, snapshot) }
        }
        verify(exactly = 0) { premiumPort.saveSummary(PremiumSummaryPeriod.TEN_MINUTES, any()) }
    }

    @Test
    fun `summary가 모든 period에서 실패하면 첫 예외가 원인이고 나머지는 suppressed다`() {
        val failures = PremiumSummaryPeriod.entries.associateWith { IllegalStateException("redis down $it") }
        failures.forEach { (period, failure) ->
            every { premiumPort.calculateSummary(market.pair, period, any()) } throws failure
        }
        val job = PremiumAggregationJob(premiumPort, marketProvider, executor, clock, windowPolicy)

        val result = job.updateSummary() as JobResult.Failure

        val ordered = PremiumSummaryPeriod.entries.map { failures.getValue(it) }
        assertThat(result.exception).isSameAs(ordered.first())
        assertThat(result.exception.suppressed).containsExactlyElementsOf(ordered.drop(1))
    }

    @Test
    fun `summary가 모든 period에서 성공하면 Success다`() {
        val snapshot = premiumSnapshot()
        every { premiumPort.calculateSummary(market.pair, any(), any()) } returns snapshot
        val job = PremiumAggregationJob(premiumPort, marketProvider, executor, clock, windowPolicy)

        assertThat(job.updateSummary()).isEqualTo(JobResult.Success)
        PremiumSummaryPeriod.entries.forEach { period ->
            verify(exactly = 1) { premiumPort.saveSummary(period, snapshot) }
        }
    }

    @Test
    fun `summary가 모든 period에서 데이터가 없으면 no_data로 건너뛴다`() {
        every { premiumPort.calculateSummary(market.pair, any(), any()) } returns null
        val job = PremiumAggregationJob(premiumPort, marketProvider, executor, clock, windowPolicy)

        assertThat(job.updateSummary()).isEqualTo(JobResult.Skipped("no_data"))
        verify(exactly = 0) { premiumPort.saveSummary(any(), any()) }
    }

    private fun premiumSnapshot() = PremiumAggregationSnapshot(
        pair = market.pair,
        high = BigDecimal("2"),
        low = BigDecimal("1"),
        open = BigDecimal("1"),
        close = BigDecimal("2"),
        avg = BigDecimal("1.5"),
        count = 2,
        observedAt = clock.instant(),
    )

    private fun tickerSnapshot(exchange: Exchange, quote: Quote) = TickerAggregationSnapshot(
        exchange,
        quote,
        BigDecimal("2"),
        BigDecimal("1"),
        BigDecimal("1"),
        BigDecimal("2"),
        BigDecimal("1.5"),
        2,
        clock.instant(),
    )

    private fun market(): BatchMarket {
        val symbol = Symbol("BTC")
        return BatchMarket(
            MarketPair.default(symbol),
            Quote.coin(symbol, Currency.KRW),
            Quote.coin(symbol, Currency.USD),
            Currency.USD,
            Currency.KRW,
        )
    }
}
