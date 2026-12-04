package io.premiumspread.domain.ownermarket

import io.premiumspread.domain.accountpnl.AccountPnlLatest
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.owneralert.OwnerAlertKind
import io.premiumspread.domain.premium.PremiumAggregationSnapshot
import io.premiumspread.domain.premium.PremiumSnapshot
import io.premiumspread.domain.ticker.Symbol
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId

class BoxHourlyPolicyTest {
    private val zone = ZoneId.of("Asia/Seoul")
    private val settings = MarketAlertSettings()
    private val pair = MarketPair.default(Symbol("BTC"))
    private val key = MarketKeys.boxHourly(MarketKeys.pairKey(pair))

    /** 2026-10-29 KST 시각 문자열 → Instant. */
    private fun kst(time: String): Instant = Instant.parse("2026-10-29T${time}Z").minusSeconds(9 * 3600)

    private fun state(lastNotifiedAt: Instant?, signalKey: String = key) =
        MarketAlertState(signalKey, OwnerAlertKind.BOX_HOURLY, lastNotifiedAt, null, null, null, 1)

    private fun bd(value: String) = BigDecimal(value)

    private fun bar(at: Instant, open: String = "1", high: String = "2", low: String = "0", close: String = "1") =
        PremiumAggregationSnapshot(pair, bd(high), bd(low), bd(open), bd(close), bd("1"), 60, at)

    private fun bars(from: Instant, count: Int) = (0 until count).map { bar(from.plusSeconds(60L * it)) }

    @Test
    fun `due 는 보낸 적 없으면 참이다`() {
        assertThat(BoxHourlyPolicy.due(state(null), kst("14:00:00"), zone)).isTrue()
    }

    @Test
    fun `due 는 같은 시간 안이면 거짓이고 정시가 되면 참이다`() {
        val last = kst("13:00:30")
        assertThat(BoxHourlyPolicy.due(state(last), kst("13:59:59"), zone)).isFalse()
        assertThat(BoxHourlyPolicy.due(state(last), kst("14:00:00"), zone)).isTrue()
    }

    @Test
    fun `due 는 여러 시간 전에 보냈어도 늦게 깨면 참이다`() {
        assertThat(BoxHourlyPolicy.due(state(kst("10:00:30")), kst("14:00:30"), zone)).isTrue()
    }

    private val current = PremiumSnapshot(
        pair,
        bd("1.0"),
        bd("100"),
        bd("1"),
        bd("99"),
        bd("1385.20"),
        kst("14:00:09"),
    )

    @Test
    fun `ready 는 13시 59분 봉과 current 가 있으면 참이다`() {
        val withBar = listOf(bar(kst("13:59:00")))
        assertThat(BoxHourlyPolicy.ready(withBar, current, kst("14:00:10"), zone)).isTrue()
    }

    @Test
    fun `ready 는 13시 59분 봉이 없으면 유예 5분 전까지 거짓이다`() {
        val without = listOf(bar(kst("13:58:00")))
        assertThat(BoxHourlyPolicy.ready(without, current, kst("14:00:10"), zone)).isFalse()
        assertThat(BoxHourlyPolicy.ready(without, current, kst("14:04:59"), zone)).isFalse()
        assertThat(BoxHourlyPolicy.ready(without, current, kst("14:05:00"), zone)).isTrue()
        assertThat(BoxHourlyPolicy.ready(null, current, kst("14:04:59"), zone)).isFalse()
        assertThat(BoxHourlyPolicy.ready(null, current, kst("14:05:00"), zone)).isTrue()
    }

    @Test
    fun `ready 는 13시 59분 봉이 있어도 current 가 없으면 유예 5분 전까지 거짓이다`() {
        val withBar = listOf(bar(kst("13:59:00")))
        assertThat(BoxHourlyPolicy.ready(withBar, null, kst("14:00:10"), zone)).isFalse()
        assertThat(BoxHourlyPolicy.ready(withBar, null, kst("14:04:59"), zone)).isFalse()
        assertThat(BoxHourlyPolicy.ready(withBar, null, kst("14:05:00"), zone)).isTrue()
        assertThat(BoxHourlyPolicy.ready(null, null, kst("14:05:00"), zone)).isTrue()
    }

    @Test
    fun `lastBarReady 는 13시 59분 봉이 있으면 참이고 없으면 거짓이다`() {
        assertThat(BoxHourlyPolicy.lastBarReady(listOf(bar(kst("13:59:00"))), kst("14:00:10"), zone)).isTrue()
        assertThat(BoxHourlyPolicy.lastBarReady(listOf(bar(kst("13:58:00"))), kst("14:00:10"), zone)).isFalse()
        assertThat(BoxHourlyPolicy.lastBarReady(null, kst("14:00:10"), zone)).isFalse()
    }

    @Test
    fun `lastHour 는 13시부터 14시 미만 분봉 60개의 OHLC 이고 범위 밖 봉은 제외한다`() {
        val inRange = (0 until 60).map {
            bar(
                kst("13:00:00").plusSeconds(60L * it),
                open = if (it == 0) "1.10" else "1.00",
                high = if (it == 30) "2.50" else "1.50",
                low = if (it == 45) "-0.50" else "0.50",
                close = if (it == 59) "1.90" else "1.00",
            )
        }
        val outside = listOf(
            bar(kst("12:59:00"), open = "7", high = "9.00", low = "-9.00", close = "7"),
            bar(kst("14:00:00"), open = "8", high = "9.00", low = "-9.00", close = "8"),
        )
        val shuffled = (inRange + outside).reversed()

        val hour = BoxHourlyPolicy.lastHour(shuffled, kst("14:00:30"), zone)!!

        assertThat(hour.from).isEqualTo(kst("13:00:00"))
        assertThat(hour.open).isEqualByComparingTo("1.10")
        assertThat(hour.high).isEqualByComparingTo("2.50")
        assertThat(hour.low).isEqualByComparingTo("-0.50")
        assertThat(hour.close).isEqualByComparingTo("1.90")
    }

    @Test
    fun `lastHour 는 48개면 값이 있고 47개면 null 이다`() {
        val now = kst("14:00:30")
        assertThat(BoxHourlyPolicy.lastHour(bars(kst("13:00:00"), 48), now, zone)).isNotNull()
        assertThat(BoxHourlyPolicy.lastHour(bars(kst("13:00:00"), 47), now, zone)).isNull()
        assertThat(BoxHourlyPolicy.lastHour(null, now, zone)).isNull()
    }

    @Test
    fun `decide 는 notice 1건과 lastNotifiedAt 이 now 인 상태 1건을 낸다`() {
        val now = kst("14:00:30")
        val previous = state(kst("10:00:30"))
        val input = BoxHourlyInput(null, bd("1.25"), null, AccountPnlLatest.noPosition(now), null)

        val decision = BoxHourlyPolicy.decide(previous, pair, input, settings, now, zone)

        assertThat(decision.next).containsExactly(previous.copy(lastNotifiedAt = now))
        val notice = decision.notices.single() as MarketNotice.BoxHourly
        assertThat(notice.hour).isEqualTo(kst("14:00:00"))
        assertThat(notice.at).isEqualTo(now)
        assertThat(notice.pair).isEqualTo(pair)
        assertThat(notice.kind).isEqualTo(OwnerAlertKind.BOX_HOURLY)
        assertThat(notice.currentRate).isEqualByComparingTo("1.25")
        assertThat(notice.pnl).isEqualTo(SummaryPnl.NoPosition(now))
    }

    @Test
    fun `decide 는 state key 가 다르면 거부한다`() {
        val input = BoxHourlyInput(null, null, null, null, null)
        assertThatThrownBy {
            BoxHourlyPolicy.decide(state(null, "market.other.box-hourly"), pair, input, settings, kst("14:00:30"), zone)
        }.isInstanceOf(IllegalArgumentException::class.java)
    }
}
