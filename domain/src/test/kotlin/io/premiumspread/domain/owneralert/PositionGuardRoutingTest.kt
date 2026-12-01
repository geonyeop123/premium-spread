package io.premiumspread.domain.owneralert

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class PositionGuardRoutingTest {

    @Test
    fun `hedge-broken 기본 경로는 메일 없이 PNL here 다`() {
        val kind = OwnerAlertKind.fromKey("hedge-broken")

        assertThat(kind).isNotNull()
        assertThat(kind!!.defaultRoute).isEqualTo(
            OwnerAlertRoute(email = false, discord = DiscordRoute(DiscordTarget.PNL, DiscordPush.HERE)),
        )
    }

    @Test
    fun `box-timeout 기본 경로는 메일 없이 PNL sound 다`() {
        val kind = OwnerAlertKind.fromKey("box-timeout")

        assertThat(kind).isNotNull()
        assertThat(kind!!.defaultRoute).isEqualTo(
            OwnerAlertRoute(email = false, discord = DiscordRoute(DiscordTarget.PNL, DiscordPush.SOUND)),
        )
    }
}
