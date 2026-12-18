package io.premiumspread.domain.premium.backfill

import io.premiumspread.domain.batch.BatchMarket
import java.math.BigDecimal
import java.time.Instant

/** 원천 1분봉. `minuteAt`은 봉이 시작하는 UTC 분이다. */
data class SourceCandle(
    val minuteAt: Instant,
    val open: BigDecimal,
    val high: BigDecimal,
    val low: BigDecimal,
    val close: BigDecimal,
)

/** 환율 1분 관측점. */
data class FxPoint(val at: Instant, val rate: BigDecimal)

/** 한 구간의 한국 거래소·해외 거래소 1분봉과 환율. */
data class PremiumSourceHistory(
    val korea: List<SourceCandle>,
    val foreign: List<SourceCandle>,
    val fx: List<FxPoint>,
)

/** 과거 원천 시세를 받는다. 세 원천을 모두 받거나 예외를 던진다. */
interface PremiumSourceHistoryPort {
    fun supports(market: BatchMarket): Boolean

    fun load(market: BatchMarket, from: Instant, to: Instant): PremiumSourceHistory
}
