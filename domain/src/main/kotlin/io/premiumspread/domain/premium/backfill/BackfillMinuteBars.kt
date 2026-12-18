package io.premiumspread.domain.premium.backfill

import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.premium.PremiumAggregationSnapshot
import io.premiumspread.domain.premium.PremiumPolicy
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.SortedMap

/**
 * 원천 시세로 공백 구간의 김프 분봉을 만든다.
 *
 * - 한 분의 김프는 open·high·low·close 네 쌍으로 계산한다. 봉의 high/low는 그 넷의 최대/최소,
 *   avg는 넷의 평균(4자리 HALF_UP), count는 표본 수 4다. count=4가 백필 봉의 표식이다.
 * - 환율은 그 분까지 관측된 마지막 값, 앞에 관측이 없으면 첫 관측값이다. 저장값은 4자리 HALF_UP이다.
 * - 한국 거래소 봉이 없는 분은 연속 결측이 [flatFillMaxMinutes] 이하일 때만 직전 종가로 채운다(체결 없음).
 *   그보다 길면 점검으로 보고 봉을 만들지 않는다. 연속 길이는 공백 앞 결측까지 센다.
 * - 해외 거래소 봉이 없는 분은 만들지 않는다.
 */
object BackfillMinuteBars {
    const val SAMPLE_COUNT = 4
    private const val AVG_SCALE = 4
    private const val FX_SCALE = 4
    private val ONE_MINUTE: Duration = Duration.ofMinutes(1)

    fun build(
        pair: MarketPair,
        gap: MinuteGap,
        history: PremiumSourceHistory,
        flatFillMaxMinutes: Int,
    ): List<PremiumAggregationSnapshot> {
        require(flatFillMaxMinutes >= 0) { "flatFillMaxMinutes must not be negative" }
        check(history.fx.isNotEmpty()) { "no fx observation for $gap" }

        val korea = history.korea.associateBy { it.minuteAt.truncatedTo(ChronoUnit.MINUTES) }.toSortedMap()
        val foreign = history.foreign.associateBy { it.minuteAt.truncatedTo(ChronoUnit.MINUTES) }
        val fx = history.fx.sortedBy { it.at }

        return generateSequence(gap.from) { it.plus(ONE_MINUTE) }
            .takeWhile { it < gap.to }
            .mapNotNull { minute ->
                val k = korea[minute] ?: flatFill(korea, minute, gap.to, flatFillMaxMinutes) ?: return@mapNotNull null
                val f = foreign[minute] ?: return@mapNotNull null
                bar(pair, minute, k, f, rateAt(fx, minute))
            }
            .toList()
    }

    private fun flatFill(
        korea: SortedMap<Instant, SourceCandle>,
        minute: Instant,
        gapTo: Instant,
        maxMinutes: Int,
    ): SourceCandle? {
        val before = korea.headMap(minute)
        if (before.isEmpty()) return null
        val prev = before.getValue(before.lastKey())
        val after = korea.tailMap(minute)
        // 원천에 뒤 봉이 없으면 결측이 적어도 공백 끝까지 이어진 것으로 본다.
        val next = if (after.isEmpty()) gapTo else after.firstKey()
        val missing = Duration.between(prev.minuteAt.truncatedTo(ChronoUnit.MINUTES), next).toMinutes() - 1
        if (missing > maxMinutes) return null
        return SourceCandle(minute, prev.close, prev.close, prev.close, prev.close)
    }

    private fun rateAt(fx: List<FxPoint>, minute: Instant): BigDecimal =
        (fx.lastOrNull { it.at <= minute } ?: fx.first()).rate

    private fun bar(
        pair: MarketPair,
        minute: Instant,
        korea: SourceCandle,
        foreign: SourceCandle,
        rate: BigDecimal,
    ): PremiumAggregationSnapshot {
        fun premium(k: BigDecimal, f: BigDecimal) = PremiumPolicy.calculate(k, f, rate).storagePremiumRate
        val open = premium(korea.open, foreign.open)
        val high = premium(korea.high, foreign.high)
        val low = premium(korea.low, foreign.low)
        val close = premium(korea.close, foreign.close)
        val all = listOf(open, high, low, close)
        return PremiumAggregationSnapshot(
            pair = pair,
            high = all.max(),
            low = all.min(),
            open = open,
            close = close,
            avg = all.fold(BigDecimal.ZERO, BigDecimal::add)
                .divide(BigDecimal(SAMPLE_COUNT), AVG_SCALE, RoundingMode.HALF_UP),
            count = SAMPLE_COUNT,
            observedAt = minute,
            fxRate = rate.setScale(FX_SCALE, RoundingMode.HALF_UP),
        )
    }
}
