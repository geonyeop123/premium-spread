package io.premiumspread.domain.accountpnl

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

class PositionGuardContentTest {

    private val zone = ZoneId.of("Asia/Seoul")
    private val at = Instant.parse("2026-10-20T03:00:00Z")

    private val korea = KoreaLeg.of(BigDecimal("0.5"), BigDecimal("100000000"))
    private val foreign = ForeignLeg.of(BigDecimal("-0.5"), BigDecimal("70000"))
    private val koreaOnly = AccountAlert.HedgeBroken(PositionLegs(korea, ForeignLeg.FLAT), 2, 7, at)
    private val foreignOnly = AccountAlert.HedgeBroken(PositionLegs(KoreaLeg.EMPTY, foreign), 3, 7, at)

    private val openedAt = Instant.parse("2026-08-01T00:00:00Z")
    private val timeout = AccountAlert.BoxTimeout(
        7,
        openedAt,
        Duration.ofDays(60),
        openedAt.plus(Duration.ofDays(61)).plusSeconds(3_600),
    )

    @Test
    fun `빗썸만 남으면 제목이 빗썸 현물 즉시 매도 필요다`() {
        val m = AccountAlertContent.message(koreaOnly, zone)

        assertThat(m.discord.title).isEqualTo("🚨 헤지 풀림 · 빗썸 현물 즉시 매도 필요")
        assertThat(m.mail.subject).isEqualTo("[실계정] 헤지 풀림 · 빗썸 현물 즉시 매도 필요")
        assertThat(m.discord.author).isEqualTo("실계정 · BTC")
        assertThat(m.discord.timestamp).isEqualTo(at)
        val cells = m.discord.rows.flatten().associate { it.name to it.value }
        assertThat(cells["빗썸 현물"]).contains("0.5 BTC").contains("100,000,000원")
        assertThat(cells["바이낸스 선물"]).isEqualTo("포지션 없음")
        assertThat(cells["연속 회차"]).isEqualTo("2회")
    }

    @Test
    fun `바이낸스만 남으면 제목이 바이낸스 선물 정리 필요이고 빗썸 현물 즉시 매도 문구가 없다`() {
        val m = AccountAlertContent.message(foreignOnly, zone)

        assertThat(m.discord.title).isEqualTo("🚨 헤지 풀림 · 바이낸스 선물 정리 필요")
        assertThat(m.mail.subject).contains("바이낸스 선물 정리 필요")
        assertThat(m.discord.title).doesNotContain("빗썸 현물 즉시 매도")
        assertThat(m.mail.body()).doesNotContain("빗썸 현물 즉시 매도")
        assertThat(m.discord.rows.flatten().joinToString("\n") { it.value }).doesNotContain("빗썸 현물 즉시 매도")
        val cells = m.discord.rows.flatten().associate { it.name to it.value }
        assertThat(cells["빗썸 현물"]).isEqualTo("포지션 없음")
        assertThat(cells["바이낸스 선물"]).contains("0.5 BTC").contains("70,000 USDT")
        assertThat(cells["연속 회차"]).isEqualTo("3회")
    }

    @Test
    fun `HEDGE_BROKEN eventKey 는 observedAt 밀리초다`() {
        val key = "account-pnl-hedge-broken-${at.toEpochMilli()}"
        assertThat(AccountAlertContent.eventKey(koreaOnly)).isEqualTo(key)
        assertThat(AccountAlertContent.message(koreaOnly, zone).eventKey).isEqualTo(key)
        assertThat(key).matches("[A-Za-z0-9._-]{1,128}")
    }

    @Test
    fun `BOX_TIMEOUT 제목과 eventKey 와 보유 일수`() {
        val m = AccountAlertContent.message(timeout, zone)

        assertThat(m.discord.title).isEqualTo("⏰ 보유 60일 경과 · 정리 검토")
        assertThat(m.mail.subject).isEqualTo("[실계정] 보유 60일 경과 · 정리 검토")
        val key = "account-pnl-box-timeout-7-${openedAt.toEpochMilli()}"
        assertThat(AccountAlertContent.eventKey(timeout)).isEqualTo(key)
        assertThat(m.eventKey).isEqualTo(key)
        assertThat(key).matches("[A-Za-z0-9._-]{1,128}")
        val cells = m.discord.rows.flatten().associate { it.name to it.value }
        assertThat(cells["진입 시각"]).isEqualTo("2026-08-01 09:00 KST")
        assertThat(cells["보유 일수"]).isEqualTo("61일")
        assertThat(cells["보유 기한"]).isEqualTo("60일")
    }

    @Test
    fun `BOX_TIMEOUT 보유 일수는 일 단위 미만을 버린다`() {
        val alert = timeout.copy(observedAt = openedAt.plus(Duration.ofDays(60)).plusSeconds(86_399))

        assertThat(alert.heldDays).isEqualTo(60)
        assertThat(AccountAlertContent.message(alert, zone).discord.rows.flatten().first { it.name == "보유 일수" }.value)
            .isEqualTo("60일")
    }
}
