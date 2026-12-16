package io.premiumspread.application.job

import io.premiumspread.domain.batch.BatchMarket
import io.premiumspread.domain.batch.BatchMarketProvider
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.ticker.Currency
import io.premiumspread.domain.ticker.Quote
import io.premiumspread.domain.ticker.Symbol

/** 실계정 Job 통합 테스트의 BTC 기본 시장(운영 기본값 USD/KRW). integrationTest 는 test 소스를 못 봐서 따로 둔다. */
fun testBatchMarket(): BatchMarketProvider {
    val btc = Symbol("BTC")
    val market = BatchMarket(
        MarketPair.default(btc),
        Quote.coin(btc, Currency.KRW),
        Quote.coin(btc, Currency.USD),
        Currency.USD,
        Currency.KRW,
    )
    return BatchMarketProvider { market }
}
