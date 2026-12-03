package io.premiumspread.domain.owneralert

import io.premiumspread.domain.owneralert.DiscordPush.HERE
import io.premiumspread.domain.owneralert.DiscordPush.SILENT
import io.premiumspread.domain.owneralert.DiscordPush.SOUND
import io.premiumspread.domain.owneralert.DiscordTarget.OPS
import io.premiumspread.domain.owneralert.DiscordTarget.PNL
import io.premiumspread.domain.owneralert.OwnerAlertKind.BOX_UNAVAILABLE
import io.premiumspread.domain.owneralert.OwnerAlertKind.HOURLY_REPORT
import io.premiumspread.domain.owneralert.OwnerAlertKind.PROFIT
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class OwnerAlertRoutingTest {

    private val both = OwnerAlertChannels(email = true, discord = true)
    private val discordOnly = OwnerAlertChannels(email = false, discord = true)
    private val emailOnly = OwnerAlertChannels(email = true, discord = false)

    @Test
    fun `종류 목록과 기본 경로는 설계 표와 같다`() {
        assertThat(OwnerAlertKind.entries.map { it.name })
            .containsExactly("PROFIT", "HOURLY_REPORT", "MONITORING_OUTAGE", "MONITORING_RECOVERED", "POSITION_CHANGED", "NET_PERCENT_SWING", "UNRECOVERED_REMINDER", "REFERENCE_STEP", "LIQUIDATION_PROXIMITY", "LIQUIDATION_EASED", "FX_INGESTION_DELAYED", "MARKET_STREAM_DOWN", "JOB_CONSECUTIVE_FAILURES", "OPS_RECOVERED", "PREMIUM_SWING", "PREMIUM_THRESHOLD_CROSSED", "PREMIUM_NEW_EXTREME", "DAILY_SUMMARY", "BOX_UNAVAILABLE", "HEDGE_BROKEN", "BOX_TIMEOUT", "BOX_ENTRY", "BOX_EXIT", "BOX_APPROACH", "PREMIUM_BOX_EXTREME", "BOX_HOURLY", "REALIZED_PNL_SETTLED")
        val expected = mapOf(
            "PROFIT" to DiscordRoute(PNL, SILENT),
            "HOURLY_REPORT" to DiscordRoute(PNL, SILENT),
            "MONITORING_OUTAGE" to DiscordRoute(OPS, SOUND),
            "MONITORING_RECOVERED" to DiscordRoute(OPS, SOUND),
            "POSITION_CHANGED" to DiscordRoute(PNL, SILENT),
            "NET_PERCENT_SWING" to null,
            "UNRECOVERED_REMINDER" to DiscordRoute(PNL, SILENT),
            "REFERENCE_STEP" to DiscordRoute(PNL, SILENT),
            "LIQUIDATION_PROXIMITY" to DiscordRoute(PNL, HERE),
            "LIQUIDATION_EASED" to DiscordRoute(PNL, SILENT),
            "FX_INGESTION_DELAYED" to DiscordRoute(OPS, SOUND),
            "MARKET_STREAM_DOWN" to DiscordRoute(OPS, SOUND),
            "JOB_CONSECUTIVE_FAILURES" to DiscordRoute(OPS, SOUND),
            "OPS_RECOVERED" to DiscordRoute(OPS, SILENT),
            "PREMIUM_SWING" to null,
            "PREMIUM_THRESHOLD_CROSSED" to DiscordRoute(DiscordTarget.MARKET, SOUND),
            "PREMIUM_NEW_EXTREME" to null,
            "DAILY_SUMMARY" to DiscordRoute(DiscordTarget.MARKET, SILENT),
            "BOX_UNAVAILABLE" to DiscordRoute(OPS, SOUND),
            "HEDGE_BROKEN" to DiscordRoute(PNL, HERE),
            "BOX_TIMEOUT" to DiscordRoute(PNL, SOUND),
            "BOX_ENTRY" to DiscordRoute(DiscordTarget.MARKET, HERE),
            "BOX_EXIT" to DiscordRoute(PNL, HERE),
            "BOX_APPROACH" to DiscordRoute(DiscordTarget.MARKET, SILENT),
            "PREMIUM_BOX_EXTREME" to DiscordRoute(DiscordTarget.MARKET, SILENT),
            "BOX_HOURLY" to DiscordRoute(DiscordTarget.MARKET, SILENT),
            "REALIZED_PNL_SETTLED" to DiscordRoute(PNL, SILENT),
        )
        assertThat(OwnerAlertKind.entries.associate { it.name to it.defaultRoute })
            .isEqualTo(expected.mapValues { OwnerAlertRoute(false, it.value) })
    }

    @Test
    fun `박스 신호 3종은 기본 경로가 메일 없이 정해지고 fromKey 로 찾아진다`() {
        assertThat(OwnerAlertKind.BOX_ENTRY.defaultRoute)
            .isEqualTo(OwnerAlertRoute(false, DiscordRoute(DiscordTarget.MARKET, HERE)))
        assertThat(OwnerAlertKind.BOX_EXIT.defaultRoute)
            .isEqualTo(OwnerAlertRoute(false, DiscordRoute(PNL, HERE)))
        assertThat(OwnerAlertKind.BOX_APPROACH.defaultRoute)
            .isEqualTo(OwnerAlertRoute(false, DiscordRoute(DiscordTarget.MARKET, SILENT)))
        assertThat(OwnerAlertKind.fromKey("box-entry")).isEqualTo(OwnerAlertKind.BOX_ENTRY)
        assertThat(OwnerAlertKind.fromKey("box-exit")).isEqualTo(OwnerAlertKind.BOX_EXIT)
        assertThat(OwnerAlertKind.fromKey("box-approach")).isEqualTo(OwnerAlertKind.BOX_APPROACH)
    }

    @Test
    fun `박스 밖 극단은 메일 없이 MARKET SILENT 이고 fromKey 로 찾아진다`() {
        assertThat(OwnerAlertKind.PREMIUM_BOX_EXTREME.defaultRoute)
            .isEqualTo(OwnerAlertRoute(false, DiscordRoute(DiscordTarget.MARKET, SILENT)))
        assertThat(OwnerAlertKind.fromKey("premium-box-extreme")).isEqualTo(OwnerAlertKind.PREMIUM_BOX_EXTREME)
    }

    @Test
    fun `BOX_HOURLY 기본 경로는 메일 없이 market 무음이고 box-hourly key 로 되돌아온다`() {
        assertThat(OwnerAlertKind.BOX_HOURLY.defaultRoute)
            .isEqualTo(OwnerAlertRoute(false, DiscordRoute(DiscordTarget.MARKET, SILENT)))
        assertThat(OwnerAlertKind.fromKey("box-hourly")).isEqualTo(OwnerAlertKind.BOX_HOURLY)
    }

    @Test
    fun `모든 종류의 기본 경로는 메일을 쓰지 않는다`() {
        OwnerAlertKind.entries.forEach { assertThat(it.defaultRoute.email).isFalse() }
    }

    @Test
    fun `key 는 소문자 kebab 이고 fromKey 로 되돌아온다`() {
        assertThat(OwnerAlertKind.entries.map { it.key })
            .containsExactly("profit", "hourly-report", "monitoring-outage", "monitoring-recovered", "position-changed", "net-percent-swing", "unrecovered-reminder", "reference-step", "liquidation-proximity", "liquidation-eased", "fx-ingestion-delayed", "market-stream-down", "job-consecutive-failures", "ops-recovered", "premium-swing", "premium-threshold-crossed", "premium-new-extreme", "daily-summary", "box-unavailable", "hedge-broken", "box-timeout", "box-entry", "box-exit", "box-approach", "premium-box-extreme", "box-hourly", "realized-pnl-settled")
        OwnerAlertKind.entries.forEach { assertThat(OwnerAlertKind.fromKey(it.key)).isEqualTo(it) }
        assertThat(OwnerAlertKind.fromKey(" Hourly-Report ")).isEqualTo(HOURLY_REPORT)
        assertThat(OwnerAlertKind.fromKey("nope")).isNull()
    }

    @Test
    fun `EMAIL_ONLY 는 모든 종류가 메일만`() {
        OwnerAlertKind.entries.forEach {
            assertThat(OwnerAlertRouting.EMAIL_ONLY.resolve(it)).isEqualTo(OwnerAlertRoute(true, null))
        }
    }

    @Test
    fun `메일과 Discord 를 모두 쓰면 기본 표대로`() {
        val routing = OwnerAlertRouting(both)
        OwnerAlertKind.entries.forEach { assertThat(routing.resolve(it)).isEqualTo(it.defaultRoute) }
    }

    @Test
    fun `Discord 만 쓰면 메일 없이 Discord 기본값`() {
        val routing = OwnerAlertRouting(discordOnly)
        OwnerAlertKind.entries.forEach {
            assertThat(routing.resolve(it)).isEqualTo(OwnerAlertRoute(false, it.defaultRoute.discord))
        }
    }

    @Test
    fun `Discord 가 없고 override 가 없으면 메일 행이 없다`() {
        val routing = OwnerAlertRouting(emailOnly)
        OwnerAlertKind.entries.forEach { assertThat(routing.resolve(it)).isEqualTo(OwnerAlertRoute(false, null)) }
    }

    @Test
    fun `Discord 가 없을 때 같은 종류에 email=true override 만 주면 메일로 간다`() {
        val without = OwnerAlertRouting(emailOnly)
        val with = OwnerAlertRouting(emailOnly, mapOf(HOURLY_REPORT to OwnerAlertRouteOverride(email = true)))
        assertThat(without.resolve(HOURLY_REPORT)).isEqualTo(OwnerAlertRoute(false, null))
        assertThat(with.resolve(HOURLY_REPORT)).isEqualTo(OwnerAlertRoute(true, null))
        assertThat(with.resolve(PROFIT)).isEqualTo(OwnerAlertRoute(false, null))
    }

    @Test
    fun `메일과 Discord 를 모두 쓸 때 email=true override 면 메일도 간다`() {
        val routing = OwnerAlertRouting(both, mapOf(PROFIT to OwnerAlertRouteOverride(email = true)))
        assertThat(routing.resolve(PROFIT)).isEqualTo(OwnerAlertRoute(true, DiscordRoute(PNL, SILENT)))
        assertThat(routing.resolve(HOURLY_REPORT).email).isFalse()
    }

    @Test
    fun `override 는 지정한 필드만 바꾼다`() {
        val routing = OwnerAlertRouting(
            both,
            mapOf(HOURLY_REPORT to OwnerAlertRouteOverride(email = true)),
        )
        assertThat(routing.resolve(HOURLY_REPORT)).isEqualTo(OwnerAlertRoute(true, DiscordRoute(PNL, SILENT)))

        val target = OwnerAlertRouting(both, mapOf(PROFIT to OwnerAlertRouteOverride(discordTarget = OPS)))
        assertThat(target.resolve(PROFIT)).isEqualTo(OwnerAlertRoute(false, DiscordRoute(OPS, SILENT)))

        val push = OwnerAlertRouting(both, mapOf(PROFIT to OwnerAlertRouteOverride(push = SOUND)))
        assertThat(push.resolve(PROFIT)).isEqualTo(OwnerAlertRoute(false, DiscordRoute(PNL, SOUND)))
    }

    @Test
    fun `discordDisabled 면 Discord 가 없다`() {
        val routing = OwnerAlertRouting(both, mapOf(PROFIT to OwnerAlertRouteOverride(discordDisabled = true)))
        assertThat(routing.resolve(PROFIT)).isEqualTo(OwnerAlertRoute(false, null))
    }

    @Test
    fun `discordDisabled 와 discordTarget 을 함께 주면 거부`() {
        assertThatThrownBy { OwnerAlertRouteOverride(discordDisabled = true, discordTarget = OPS) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `채널이 모두 없으면 모든 종류가 빈 경로`() {
        val routing = OwnerAlertRouting(OwnerAlertChannels(email = false, discord = false))
        OwnerAlertKind.entries.forEach { assertThat(routing.resolve(it)).isEqualTo(OwnerAlertRoute(false, null)) }
    }

    @Test
    fun `box unavailable default route is ops sound without email`() {
        assertThat(BOX_UNAVAILABLE.defaultRoute).isEqualTo(OwnerAlertRoute(false, DiscordRoute(OPS, SOUND)))
        assertThat(OwnerAlertKind.fromKey("box-unavailable")).isEqualTo(BOX_UNAVAILABLE)
        assertThat(OwnerAlertRouting(both).resolve(BOX_UNAVAILABLE)).isEqualTo(OwnerAlertRoute(false, DiscordRoute(OPS, SOUND)))
        // Discord 를 쓸 수 없어도 명시적 email=true override 가 없으면 메일로 대체하지 않는다 (#157 D1)
        assertThat(OwnerAlertRouting(emailOnly).resolve(BOX_UNAVAILABLE)).isEqualTo(OwnerAlertRoute(false, null))
        assertThat(
            OwnerAlertRouting(emailOnly, mapOf(BOX_UNAVAILABLE to OwnerAlertRouteOverride(email = true))).resolve(BOX_UNAVAILABLE),
        ).isEqualTo(OwnerAlertRoute(true, null))
    }
}
