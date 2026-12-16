package io.premiumspread.application.job.accountpnl

import io.premiumspread.domain.batch.BatchMarket
import io.premiumspread.domain.batch.BatchMarketProvider
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.ticker.Currency
import io.premiumspread.domain.ticker.Quote
import io.premiumspread.domain.ticker.Symbol

/** 실계정 Job 테스트의 BTC 기본 시장. FX 통화쌍만 바꿔 준다(기본 USD/KRW = 운영 기본값). */
fun testBatchMarket(fxBase: Currency = Currency.USD, fxQuote: Currency = Currency.KRW): BatchMarketProvider {
    val btc = Symbol("BTC")
    val market = BatchMarket(
        MarketPair.default(btc),
        Quote.coin(btc, Currency.KRW),
        Quote.coin(btc, Currency.USD),
        fxBase,
        fxQuote,
    )
    return BatchMarketProvider { market }
}
