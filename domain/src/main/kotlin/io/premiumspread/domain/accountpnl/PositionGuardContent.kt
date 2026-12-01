package io.premiumspread.domain.accountpnl

import io.premiumspread.domain.alertmessage.AlertFormat
import io.premiumspread.domain.alertmessage.EmbedCell
import io.premiumspread.domain.alertmessage.EmbedDocument
import io.premiumspread.domain.alertmessage.MailBlock
import io.premiumspread.domain.alertmessage.MailDocument
import io.premiumspread.domain.alertmessage.MailPair
import io.premiumspread.domain.alertmessage.OwnerAlertMessage
import java.time.Instant
import java.time.ZoneId

/**
 * 헤지 풀림·보유 기한 알림의 메일·Discord 문구 (#163 design L9·L10). 문구 정본 message-spec.md "헤지 풀림 알림"·"보유 기한 알림".
 * 헤지 풀림은 남은 레그 수량·평단을 보여 주고(기존 포지션 변경 알림과 같은 표기), 보유 기한은 시각·일수만 담는다.
 */
object PositionGuardContent {
    const val COLOR_HEDGE_BROKEN: Int = 0xE74C3C
    const val COLOR_BOX_TIMEOUT: Int = 0xE67E22

    private const val NONE = "포지션 없음"
    private const val HEDGE_FOOTER = "연속 ${PositionGuardPolicy.HEDGE_BROKEN_ROUNDS}회 미헤지에 1번 알림 · 헤지가 회복되면 다시 알림"
    private const val BOX_FOOTER = "포지션 1건당 1번 알림"

    /** `account-pnl-hedge-broken-{observedAt ms}`. */
    fun eventKey(alert: AccountAlert.HedgeBroken): String = "account-pnl-hedge-broken-${alert.observedAt.toEpochMilli()}"

    /** `account-pnl-box-timeout-{episodeId}-{deadlineStart ms}`. */
    fun eventKey(alert: AccountAlert.BoxTimeout): String =
        "account-pnl-box-timeout-${alert.episodeId}-${alert.deadlineStart.toEpochMilli()}"

    fun message(alert: AccountAlert.HedgeBroken, zone: ZoneId): OwnerAlertMessage {
        val koreaOnly = alert.remaining == RemainingLeg.KOREA_ONLY
        val headline = "헤지 풀림 · " + if (koreaOnly) "빗썸 현물 즉시 매도 필요" else "바이낸스 선물 정리 필요"
        val intro = if (koreaOnly) {
            "바이낸스 선물 숏이 없는 채로 빗썸 현물만 남아 있습니다."
        } else {
            "빗썸 현물이 없는 채로 바이낸스 선물만 남아 있습니다."
        }
        val guide = if (koreaOnly) "빗썸 현물을 즉시 매도하세요." else "바이낸스 선물 포지션을 정리하세요."
        val cells = listOf(
            EmbedCell("빗썸 현물", koreaValue(alert.legs.korea)),
            EmbedCell("바이낸스 선물", foreignValue(alert.legs.foreign)),
            EmbedCell("연속 회차", "${alert.unhedgedRounds}회"),
        )
        val frame = Frame(eventKey(alert), headline, "🚨 ", COLOR_HEDGE_BROKEN, alert.observedAt)
        return render(frame, intro, guide, HEDGE_FOOTER, cells, zone)
    }

    fun message(alert: AccountAlert.BoxTimeout, zone: ZoneId): OwnerAlertMessage {
        val maxHoldDays = alert.maxHold.toDays()
        val headline = "보유 ${maxHoldDays}일 경과 · 정리 검토"
        val cells = listOf(
            EmbedCell("진입 시각", AlertFormat.stamp(alert.deadlineStart, zone)),
            EmbedCell("보유 일수", "${alert.heldDays}일"),
            EmbedCell("보유 기한", "${maxHoldDays}일"),
        )
        return render(
            Frame(eventKey(alert), headline, "⏰ ", COLOR_BOX_TIMEOUT, alert.observedAt),
            intro = "포지션을 ${maxHoldDays}일 넘게 들고 있습니다.",
            guide = "포지션 정리를 검토하세요.",
            footer = BOX_FOOTER,
            cells = cells,
            zone = zone,
        )
    }

    private data class Frame(
        val eventKey: String,
        val headline: String,
        val emoji: String,
        val color: Int,
        val observedAt: Instant,
    )

    private fun render(
        frame: Frame,
        intro: String,
        guide: String,
        footer: String,
        cells: List<EmbedCell>,
        zone: ZoneId,
    ): OwnerAlertMessage = OwnerAlertMessage(
        eventKey = frame.eventKey,
        mail = MailDocument(
            subject = "[실계정] ${frame.headline}",
            blocks = listOf(
                MailBlock.Text(listOf(intro)),
                MailBlock.Pairs(cells.map { MailPair(it.name, it.value) }),
                MailBlock.Text(listOf(guide)),
            ),
            basis = frame.observedAt,
            zone = zone,
        ),
        discord = EmbedDocument(
            author = AccountPnlAlertContent.AUTHOR,
            title = frame.emoji + frame.headline,
            color = frame.color,
            rows = listOf(cells),
            footer = footer,
            timestamp = frame.observedAt,
        ),
    )

    private fun koreaValue(leg: KoreaLeg): String =
        if (leg.isEmpty) NONE else "${AlertFormat.plain(leg.quantity)} BTC\n평단 ${AlertFormat.krwPrice(leg.averageBuyPrice)}"

    private fun foreignValue(leg: ForeignLeg): String =
        if (leg.isFlat) {
            NONE
        } else {
            "숏 ${AlertFormat.plain(leg.signedQuantity.abs())} BTC\n진입가 ${AlertFormat.usdtPrice(leg.entryPrice)}"
        }
}
