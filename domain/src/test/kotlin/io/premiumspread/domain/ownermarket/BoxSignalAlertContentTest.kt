package io.premiumspread.domain.ownermarket

import io.premiumspread.domain.accountpnl.AccountCash
import io.premiumspread.domain.accountpnl.AccountPnlLatest
import io.premiumspread.domain.alertmessage.EmbedCell
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.premium.PremiumSnapshot
import io.premiumspread.domain.ticker.Symbol
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** 문구 정본 message-spec.md "시장 알림" 의 박스 3절과 같은 값·같은 문구를 단정한다. */
class BoxSignalAlertContentTest {
    private val zone = ZoneId.of("Asia/Seoul")
    private val pair = MarketPair.default(Symbol("BTC"))
    private val at = Instant.parse("2026-10-29T00:00:30Z") // 09:00 KST
    private val barAt = Instant.parse("2026-10-28T23:59:00Z") // 08:59 KST
    private val settings = MarketAlertSettings()

    private val box = PremiumBox(
        pair, LocalDate.parse("2026-10-29"), Instant.parse("2026-09-28T15:00:00Z"), Instant.parse("2026-10-28T15:00:00Z"),
        BoxLevel(BigDecimal("0.30"), BigDecimal("1.00")),
        BoxLevel(BigDecimal("0.50"), BigDecimal("1.50")),
        BoxLevel(BigDecimal("0.80"), BigDecimal("2.00")),
        BigDecimal("5"), BigDecimal("-1"), 40000, 43200, Instant.parse("2026-10-28T15:05:00Z"),
    )

    private val current = PremiumSnapshot(
        pair,
        BigDecimal("0.88"),
        BigDecimal("90000000"),
        BigDecimal("60000"),
        BigDecimal("90000000"),
        BigDecimal("1400"),
        Instant.parse("2026-10-29T00:00:29Z"),
    )

    private fun plan(krw: String, usdt: String): BoxTransferPlan = BoxTransferPlanner.plan(
        AccountCash(BigDecimal(krw), BigDecimal(usdt), BigDecimal("1500")),
        current.koreaPrice,
        current.foreignPrice,
        BoxSignalSettings(),
    )

    private fun entry(transfer: BoxTransferPlan, current: PremiumSnapshot? = this.current) =
        MarketNotice.BoxEntry(pair, at, box, BigDecimal("0.90"), barAt, BigDecimal(3), current, transfer)

    private val boxRow = listOf(
        EmbedCell("P30", "+1.00%"),
        EmbedCell("P50", "+1.50%"),
        EmbedCell("P80", "+2.00%"),
    )

    @Test
    fun `event key 는 분봉 시각 epoch second 로 같은 분봉의 중복을 막는다`() {
        assertThat(OwnerMarketAlertContent.eventKey(entry(BoxTransferPlan.Unavailable)))
            .isEqualTo("owner-market.btc-bithumb-binance.box-entry.1793231940")
        assertThat(
            OwnerMarketAlertContent.eventKey(
                MarketNotice.BoxExit(pair, at, box, BigDecimal("2.1"), barAt, holding()),
            ),
        ).isEqualTo("owner-market.btc-bithumb-binance.box-exit.1793231940")
        assertThat(
            OwnerMarketAlertContent.eventKey(
                MarketNotice.BoxApproach(pair, at, box, BigDecimal("1.05"), barAt, BigDecimal("0.10")),
            ),
        ).isEqualTo("owner-market.btc-bithumb-binance.box-approach.1793231940")
    }

    @Test
    fun `진입 - 빗썸 쪽이 많아 Binance 로 보내는 경우의 본문 전체`() {
        val message = OwnerMarketAlertContent.message(entry(plan("9000000", "1000")), settings, zone)

        assertThat(message.mail.subject).isEqualTo("[시장] 박스 진입 신호 +0.90% (BTC)")
        assertThat(message.mail.body()).isEqualTo(
            """
            BTC 김프가 박스 진입선(P30) 아래입니다. (빗썸/바이낸스)

            판정 김프  +0.90% (08:59 분봉)
            현재 김프  +0.88% (09:00 관측)

            ■ 박스
            P30 (진입선)  +1.00%
            P50 (중간)    +1.50%
            P80 (정리선)  +2.00%

            ■ 잔고
            빗썸 원화          9,000,000원
            Binance 사용 가능  1,000.00 USDT

            ■ 진입 계획
            이동               빗썸 → Binance 1,125,000원 (받는 750.00 USDT)
            이동 뒤 진입 금액  7,875,000원
            예약 손절          약 +31.67% (79,000 USDT)

            기준: 레버리지 3배. 예약 손절은 유지증거금을 무시한 근사입니다.

            기준 시각 2026-10-29 09:00 KST
            """.trimIndent(),
        )
        val discord = message.discord
        assertThat(discord.author).isEqualTo("시장 · BTC 빗썸/바이낸스")
        assertThat(discord.title).isEqualTo("🟢 박스 진입 신호 +0.90%")
        assertThat(discord.color).isEqualTo(0x2ECC71)
        assertThat(discord.footer).isEqualTo("레버리지 3배 · 예약 손절은 유지증거금을 무시한 근사")
        assertThat(discord.timestamp).isEqualTo(at)
        assertThat(discord.rows).containsExactly(
            listOf(EmbedCell("빗썸 원화", "9,000,000원"), EmbedCell("Binance 사용 가능", "1,000.00 USDT")),
            listOf(
                EmbedCell("이동", "빗썸 → Binance 1,125,000원 (받는 750.00 USDT)"),
                EmbedCell("이동 뒤 진입 금액", "7,875,000원"),
            ),
            listOf(EmbedCell("예약 손절", "약 +31.67% (79,000 USDT)")),
            boxRow,
            listOf(EmbedCell("판정 김프", "+0.90% (08:59 분봉)"), EmbedCell("현재 김프", "+0.88%")),
        )
        assertThat(message.eventKey).isEqualTo("owner-market.btc-bithumb-binance.box-entry.1793231940")
    }

    @Test
    fun `진입 - Binance 쪽이 많아 빗썸으로 보내는 경우`() {
        val message = OwnerMarketAlertContent.message(entry(plan("900000", "1000")), settings, zone)
        val move = "Binance → 빗썸 600.00 USDT (받는 900,000원)"

        assertThat(message.mail.body()).contains("이동               $move")
        assertThat(message.mail.body()).contains("이동 뒤 진입 금액  1,800,000원")
        assertThat(message.discord.rows[1]).containsExactly(
            EmbedCell("이동", move),
            EmbedCell("이동 뒤 진입 금액", "1,800,000원"),
        )
    }

    @Test
    fun `진입 - 이동이 필요 없으면 잔고와 현재 원화 잔고 기준 진입 금액을 보인다`() {
        val message = OwnerMarketAlertContent.message(entry(plan("9000000", "2000")), settings, zone)

        assertThat(message.mail.body()).contains("이동               이동 필요 없음")
        assertThat(message.mail.body()).contains("이동 뒤 진입 금액  9,000,000원")
        assertThat(message.mail.body()).contains("Binance 사용 가능  2,000.00 USDT")
        assertThat(message.discord.rows[1]).containsExactly(
            EmbedCell("이동", "이동 필요 없음"),
            EmbedCell("이동 뒤 진입 금액", "9,000,000원"),
        )
    }

    @Test
    fun `진입 - 잔고 확인 불가여도 알림은 만들어지고 문구가 나온다`() {
        val message = OwnerMarketAlertContent.message(entry(BoxTransferPlan.Unavailable), settings, zone)

        assertThat(message.mail.body()).contains("■ 잔고\n잔고 확인 불가")
        assertThat(message.mail.body()).contains("■ 진입 계획\n예약 손절  약 +31.67% (79,000 USDT)")
        assertThat(message.mail.body()).doesNotContain("이동 뒤 진입 금액")
        assertThat(message.discord.rows.first()).containsExactly(EmbedCell("이동 금액", "잔고 확인 불가"))
        assertThat(message.discord.title).isEqualTo("🟢 박스 진입 신호 +0.90%")
    }

    @Test
    fun `진입 - 1초 현재값이 없으면 현재 김프 줄과 예약 손절 가격이 빠진다`() {
        val message = OwnerMarketAlertContent.message(entry(BoxTransferPlan.Unavailable, current = null), settings, zone)

        assertThat(message.mail.body()).doesNotContain("현재 김프")
        assertThat(message.mail.body()).contains("예약 손절  약 +31.67%\n")
        assertThat(message.discord.rows.last()).containsExactly(EmbedCell("판정 김프", "+0.90% (08:59 분봉)"))
    }

    @Test
    fun `진입 - 예약 손절은 레버리지에 따라 95 나누기 L 이다`() {
        val five = entry(BoxTransferPlan.Unavailable).copy(leverage = BigDecimal(5))
        val message = OwnerMarketAlertContent.message(five, settings, zone)

        // 95/5 = 19%, 60,000 × 1.19 = 71,400
        assertThat(message.mail.body()).contains("예약 손절  약 +19.00% (71,400 USDT)")
        assertThat(message.discord.footer).isEqualTo("레버리지 5배 · 예약 손절은 유지증거금을 무시한 근사")
    }

    @Test
    fun `정리 - 박스 값과 close 와 최신 순수익률·순손익을 담는다`() {
        val notice = MarketNotice.BoxExit(pair, at, box, BigDecimal("2.10"), barAt, holding(), current)
        val message = OwnerMarketAlertContent.message(notice, settings, zone)

        assertThat(message.mail.subject).isEqualTo("[시장] 박스 정리 신호 +2.10% (BTC)")
        assertThat(message.mail.body()).isEqualTo(
            """
            BTC 김프가 박스 정리선(P80) 이상입니다. (빗썸/바이낸스)

            판정 김프  +2.10% (08:59 분봉)
            현재 김프  +0.88% (09:00 관측)

            ■ 박스
            P30 (진입선)  +1.00%
            P50 (중간)    +1.50%
            P80 (정리선)  +2.00%

            ■ 실계정
            순수익률  +1.23% (+123,457원, 09:00 관측)

            기준: 김프가 P50 이하로 내려온 뒤 다시 P80 이상이면 다시 알립니다.

            기준 시각 2026-10-29 09:00 KST
            """.trimIndent(),
        )
        assertThat(message.discord.title).isEqualTo("🔴 박스 정리 신호 +2.10%")
        assertThat(message.discord.color).isEqualTo(0xE67E22)
        assertThat(message.discord.footer).isEqualTo("P50 이하로 내려온 뒤 다시 P80 이상이면 다시 알림")
        assertThat(message.discord.rows).containsExactly(
            boxRow,
            listOf(EmbedCell("판정 김프", "+2.10% (08:59 분봉)"), EmbedCell("현재 김프", "+0.88%")),
            listOf(EmbedCell("실계정 순수익률", "+1.23% (+123,457원, 09:00 관측)")),
        )
    }

    @Test
    fun `근접 - 박스 값과 close 와 근접 폭을 담는다`() {
        val notice = MarketNotice.BoxApproach(pair, at, box, BigDecimal("1.05"), barAt, BigDecimal("0.10"), current)
        val message = OwnerMarketAlertContent.message(notice, settings, zone)

        assertThat(message.mail.subject).isEqualTo("[시장] 박스 진입선 근접 +1.05% (BTC)")
        assertThat(message.mail.body()).isEqualTo(
            """
            BTC 김프가 박스 진입선(P30) 가까이 왔습니다. (빗썸/바이낸스)

            판정 김프  +1.05% (08:59 분봉)
            현재 김프  +0.88% (09:00 관측)

            ■ 박스
            P30 (진입선)  +1.00%
            P50 (중간)    +1.50%
            P80 (정리선)  +2.00%

            ■ 근접
            진입선까지  +0.05%p
            근접 폭     0.10%p

            기준: 진입선 위 0.10%p 이내. P50 이상으로 올라간 뒤 다시 들어오면 다시 알립니다.

            기준 시각 2026-10-29 09:00 KST
            """.trimIndent(),
        )
        assertThat(message.discord.title).isEqualTo("🟡 박스 진입선 근접 +1.05%")
        assertThat(message.discord.color).isEqualTo(0xF1C40F)
        assertThat(message.discord.rows).containsExactly(
            boxRow,
            listOf(EmbedCell("판정 김프", "+1.05% (08:59 분봉)"), EmbedCell("현재 김프", "+0.88%")),
            listOf(EmbedCell("진입선까지", "+0.05%p"), EmbedCell("근접 폭", "0.10%p")),
        )
    }

    @Test
    fun `박스 알림의 라우팅 종류는 각각 BOX_ENTRY BOX_EXIT BOX_APPROACH`() {
        assertThat(entry(BoxTransferPlan.Unavailable).kind.name).isEqualTo("BOX_ENTRY")
        assertThat(MarketNotice.BoxExit(pair, at, box, BigDecimal("2.1"), barAt, holding()).kind.name).isEqualTo("BOX_EXIT")
        assertThat(
            MarketNotice.BoxApproach(pair, at, box, BigDecimal("1.05"), barAt, BigDecimal("0.10")).kind.name,
        ).isEqualTo("BOX_APPROACH")
    }

    private fun holding() = AccountPnlLatest(
        true,
        BigDecimal("1.234"),
        BigDecimal("123456.7"),
        Instant.parse("2026-10-29T00:00:10Z"),
    )
}
