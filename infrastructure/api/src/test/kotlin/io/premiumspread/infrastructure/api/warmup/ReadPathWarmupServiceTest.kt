package io.premiumspread.infrastructure.api.warmup

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.premium.PremiumService
import io.premiumspread.domain.ticker.Symbol
import io.premiumspread.domain.ticker.TickerService
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class ReadPathWarmupServiceTest {
    private val premiumService = mockk<PremiumService>()
    private val tickerService = mockk<TickerService>()

    @Test
    fun `기동 직후 설정된 symbol 의 기본 pair 김프 읽기 경로를 한 번 부른다`() {
        every { premiumService.findLatestSnapshot(any()) } returns null

        service(WarmupProperties(enabled = true, symbols = listOf("BTC"), exchanges = emptyList())).warmup()

        verify(exactly = 1) { premiumService.findLatestSnapshot(MarketPair.default(Symbol("BTC"))) }
    }

    @Test
    fun `설정된 거래소와 symbol 쌍마다 ticker 읽기 경로를 한 번씩 부른다`() {
        every { tickerService.findLatestSnapshot(any(), any()) } returns null

        service(WarmupProperties(enabled = true, symbols = emptyList(), exchanges = EXCHANGES)).warmup()

        verify(exactly = 1) { tickerService.findLatestSnapshot("bithumb", "btc") }
        verify(exactly = 1) { tickerService.findLatestSnapshot("binance", "btc") }
    }

    @Test
    fun `앞선 조회가 실패해도 남은 조회를 부르고 예외 없이 끝난다`() {
        every { premiumService.findLatestSnapshot(any()) } throws IllegalStateException("premium down")
        every { tickerService.findLatestSnapshot("bithumb", "btc") } throws IllegalStateException("ticker down")
        every { tickerService.findLatestSnapshot("binance", "btc") } returns null

        val service = service(WarmupProperties(enabled = true, symbols = listOf("btc"), exchanges = EXCHANGES))

        assertThatCode { service.warmup() }.doesNotThrowAnyException()
        verify(exactly = 1) { premiumService.findLatestSnapshot(any()) }
        verify(exactly = 1) { tickerService.findLatestSnapshot("bithumb", "btc") }
        verify(exactly = 1) { tickerService.findLatestSnapshot("binance", "btc") }
    }

    @Test
    fun `비활성화되면 아무 조회도 부르지 않는다`() {
        service(WarmupProperties(enabled = false)).warmup()

        verify(exactly = 0) { premiumService.findLatestSnapshot(any()) }
        verify(exactly = 0) { tickerService.findLatestSnapshot(any(), any()) }
    }

    /** 이 서비스는 캐시를 채우지 않는다 — 캐시 writer 는 batch 하나다. 이름이 그 오해를 다시 만들지 않게 한다. */
    @Test
    fun `캐시를 채우는 것처럼 읽히는 CacheWarmupService 이름은 없다`() {
        assertThatThrownBy { Class.forName("io.premiumspread.infrastructure.api.warmup.CacheWarmupService") }
            .isInstanceOf(ClassNotFoundException::class.java)
    }

    private fun service(properties: WarmupProperties) = ReadPathWarmupService(premiumService, tickerService, properties)

    private companion object {
        val EXCHANGES = listOf(
            WarmupProperties.ExchangePair("bithumb", "btc"),
            WarmupProperties.ExchangePair("binance", "btc"),
        )
    }
}
