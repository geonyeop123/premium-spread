package io.premiumspread.domain.premium.backfill

import io.premiumspread.domain.premium.PremiumAggregationSnapshot
import java.time.Instant

/** 백필 분봉 쓰기. DB는 없는 분만 넣고, 캐시는 받은 봉을 그대로 쓴다. */
interface PremiumBackfillWritePort {
    /** 이미 있는 분은 건드리지 않고, 새로 넣은 분의 `observedAt` 목록을 돌려준다. */
    fun insertMinutesIfAbsent(bars: List<PremiumAggregationSnapshot>): List<Instant>

    fun cacheMinutes(bars: List<PremiumAggregationSnapshot>)
}
