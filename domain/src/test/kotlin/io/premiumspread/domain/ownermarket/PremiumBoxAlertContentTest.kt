package io.premiumspread.domain.ownermarket

import io.premiumspread.domain.alertmessage.EmbedCell
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.ownerops.OwnerOpsAlertContent
import io.premiumspread.domain.ticker.Exchange
import io.premiumspread.domain.ticker.Symbol
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class PremiumBoxAlertContentTest {
    private val zone = ZoneId.of("Asia/Seoul")
    private val pair = MarketPair.default(Symbol("BTC"))
    private val day = LocalDate.parse("2026-12-01")
    private val window = PremiumBoxCalculator.window(day, PremiumBoxSettings(), zone)
    private val at = Instant.parse("2026-11-30T16:00:00Z") // 2026-12-01 01:00 KST
    private val windowText = "[2026-11-01 00:00, 2026-12-01 00:00) KST"

    @Test
    fun `event key is box-unavailable with pair key and date`() {
        val key = PremiumBoxAlertContent.eventKey(pair, day)

        assertThat(key).isEqualTo("box-unavailable.btc-bithumb-binance.2026-12-01")
        assertThat(key).matches("[a-z0-9._-]{1,128}")
        assertThat(PremiumBoxAlertContent.eventKey(MarketPair(Symbol("BTC"), Exchange.UPBIT, Exchange.BINANCE), day))
            .isEqualTo("box-unavailable.btc-upbit-binance.2026-12-01")
    }

    @Test
    fun `last minute missing message names the missing 23_59 minute and the window`() {
        val message = PremiumBoxAlertContent.unavailable(pair, day, BoxOutcome.LastMinuteMissing, window, at, zone)

        assertThat(message.eventKey).isEqualTo("box-unavailable.btc-bithumb-binance.2026-12-01")
        assertThat(message.mail.subject).isEqualTo("[운영] 김프 박스 계산 불가 2026-12-01 (BTC)")
        val body = message.mail.body()
        assertThat(body).startsWith("2026-12-01 BTC 김프 박스 기준선을 계산하지 못해 저장하지 않았습니다. (빗썸/바이낸스)")
        assertThat(body).contains("23:59 분봉 없음")
        assertThat(body).contains(windowText)
        assertThat(body).contains("그날 박스가 저장될 때까지 매분 다시 계산합니다.")
        assertThat(body).endsWith("기준 시각 2026-12-01 01:00 KST")

        val discord = message.discord
        assertThat(discord.author).isEqualTo("운영 · BTC 빗썸/바이낸스")
        assertThat(discord.title).isEqualTo("⚠️ 김프 박스 계산 불가 2026-12-01")
        assertThat(discord.color).isEqualTo(OwnerOpsAlertContent.ALERT_COLOR)
        assertThat(discord.rows).containsExactly(
            listOf(EmbedCell("사유", "23:59 분봉 없음")),
            listOf(EmbedCell("입력 구간", windowText)),
        )
        assertThat(discord.footer).isEqualTo("그날 박스가 저장될 때까지 매분 다시 계산")
        assertThat(discord.timestamp).isEqualTo(at)
    }

    @Test
    fun `insufficient evidence message shows sample, expected and truncated ratio`() {
        val outcome = BoxOutcome.InsufficientEvidence(actual = 34_559, expected = 43_200)

        val message = PremiumBoxAlertContent.unavailable(pair, day, outcome, window, at, zone)

        // 34559 / 43200 = 79.9976…% — 버림으로 80.00% 처럼 보이지 않게 한다.
        val reason = "표본 34559 / 기대 43200 (79.99%)"
        assertThat(message.mail.body()).contains(reason).contains(windowText)
        assertThat(message.discord.rows.first()).containsExactly(EmbedCell("사유", reason))
    }

    @Test
    fun `computed outcome is not an unavailable alert`() {
        val box = PremiumBox(
            pair = pair,
            boxDate = day,
            windowFrom = window.from,
            windowTo = window.to,
            entry = BoxLevel(BigDecimal("0.30"), BigDecimal("1.000000")),
            mid = BoxLevel(BigDecimal("0.50"), BigDecimal("1.000000")),
            exit = BoxLevel(BigDecimal("0.80"), BigDecimal("1.000000")),
            high = BigDecimal("1.0000"),
            low = BigDecimal("1.0000"),
            sampleCount = 43_200,
            expectedCount = 43_200,
            computedAt = at,
        )

        assertThatThrownBy { PremiumBoxAlertContent.unavailable(pair, day, BoxOutcome.Computed(box), window, at, zone) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }
}
