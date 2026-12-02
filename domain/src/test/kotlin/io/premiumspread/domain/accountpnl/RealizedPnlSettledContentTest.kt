package io.premiumspread.domain.accountpnl

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId

class RealizedPnlSettledContentTest {
    private val zone = ZoneId.of("Asia/Seoul")
    private val decidedAt = Instant.parse("2026-10-20T03:00:00Z")

    private fun bd(v: String) = BigDecimal(v)

    private val target = SettlementTarget(
        episodeId = 7,
        seq = 3,
        occurredAt = Instant.parse("2026-10-20T00:00:00Z"),
        legs = PositionLegs(KoreaLeg.EMPTY, ForeignLeg.FLAT),
        source = ForeignPerpPositionSource.EXCHANGE_API,
        lowerExclusive = Instant.parse("2026-10-19T00:00:00Z"),
        attempts = 1,
    )

    private fun outcome(
        korea: String? = "1500000",
        foreignStatus: SettlementStatus = SettlementStatus.CONFIRMED,
        net: String? = "-851.2",
        total: String? = "1234",
        koreaStatus: SettlementStatus = SettlementStatus.CONFIRMED,
    ) = SettlementOutcome(
        target = target,
        koreaStatus = koreaStatus,
        korea = korea?.let { KoreaRealized(bd(it)) },
        foreignStatus = foreignStatus,
        foreign = net?.let { ForeignRealized(bd(it), BigDecimal.ZERO, BigDecimal.ZERO) },
        fx = AppliedFx(bd("1400"), decidedAt),
        totalKrw = total?.let { bd(it) },
        failure = null,
        decidedAt = decidedAt,
    )

    @Test
    fun `eventKey 는 건과 seq 로 만든다`() {
        assertThat(RealizedPnlSettledContent.eventKey(7, 3)).isEqualTo("account-realized-pnl-settled-7-3")
    }

    @Test
    fun `CONFIRMED 는 합계 제목과 빗썸 바이낸스 환율 칸을 낸다`() {
        val message = RealizedPnlSettledContent.message(outcome(), zone)

        assertThat(message.eventKey).isEqualTo("account-realized-pnl-settled-7-3")
        val embed = message.discord
        assertThat(embed.title).isEqualTo("💰 확정 손익 +1,234원")
        assertThat(embed.author).isEqualTo(AccountPnlAlertContent.AUTHOR)
        assertThat(embed.color).isEqualTo(AccountAlertContent.COLOR_SWING_UP)
        assertThat(embed.rows.flatten().map { it.name to it.value }).containsExactly(
            "빗썸" to "+1,500,000원",
            "바이낸스" to "-851.20 USDT",
            "환율" to "1,400.00",
        )
        assertThat(embed.footer).isEqualTo("건 #7 · 정산 3")
        assertThat(embed.timestamp).isEqualTo(decidedAt)
        assertThat(message.mail.subject).isEqualTo("[실계정] 확정 손익 +1,234원")
        assertThat(message.mail.body()).contains("+1,500,000원", "-851.20 USDT", "1,400.00", "건 #7 · 정산 3")
        assertThat(message.mail.basis).isEqualTo(decidedAt)
    }

    @Test
    fun `합계가 음수면 부호와 하락 색을 쓴다`() {
        val embed = RealizedPnlSettledContent.message(outcome(total = "-9876.4"), zone).discord

        assertThat(embed.title).isEqualTo("💰 확정 손익 -9,876원")
        assertThat(embed.color).isEqualTo(AccountAlertContent.COLOR_SWING_DOWN)
    }

    @Test
    fun `MANUAL 은 빗썸만 제목에 쓰고 합계 제외 문구를 낸다`() {
        val manual = outcome(foreignStatus = SettlementStatus.MANUAL, net = null, total = null, korea = "-250000")
        val message = RealizedPnlSettledContent.message(manual, zone)

        val embed = message.discord
        assertThat(embed.title).isEqualTo("💰 확정 손익(빗썸) -250,000원")
        assertThat(embed.color).isEqualTo(AccountAlertContent.COLOR_SWING_DOWN)
        assertThat(embed.rows.flatten().map { it.name to it.value }).containsExactly(
            "빗썸" to "-250,000원",
            "바이낸스" to "수동 — 합계 제외",
        )
        assertThat(embed.footer).isEqualTo("건 #7 · 정산 3")
        assertThat(embed.timestamp).isEqualTo(decidedAt)
        assertThat(message.mail.subject).isEqualTo("[실계정] 확정 손익(빗썸) -250,000원")
        assertThat(message.mail.body()).contains("-250,000원", "수동 — 합계 제외", "건 #7 · 정산 3")
    }

    @Test
    fun `확정되지 않은 결과는 거절한다`() {
        val pending = outcome(foreignStatus = SettlementStatus.PENDING, net = null, total = null)
        val koreaPending = outcome(koreaStatus = SettlementStatus.PENDING, korea = null)

        assertThatThrownBy { RealizedPnlSettledContent.message(pending, zone) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { RealizedPnlSettledContent.message(koreaPending, zone) }.isInstanceOf(IllegalArgumentException::class.java)
    }
}
