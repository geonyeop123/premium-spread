package io.premiumspread.domain.accountpnl

import io.premiumspread.domain.alertmessage.AlertFormat
import io.premiumspread.domain.alertmessage.EmbedCell
import io.premiumspread.domain.alertmessage.EmbedDocument
import io.premiumspread.domain.alertmessage.MailBlock
import io.premiumspread.domain.alertmessage.MailDocument
import io.premiumspread.domain.alertmessage.MailPair
import io.premiumspread.domain.alertmessage.OwnerAlertMessage
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.ZoneId

/**
 * 확정 손익 정산 알림(#183)의 메일·Discord 문구. 문구 정본 message-spec.md "계정 알림 — 확정 손익".
 * 금액은 owner 전용 채널로만 가고, 로그에는 건 id·seq 만 남긴다.
 */
object RealizedPnlSettledContent {
    private const val MANUAL_FOREIGN = "수동 — 합계 제외"

    /** `account-realized-pnl-settled-{episodeId}-{seq}`. */
    fun eventKey(episodeId: Long, seq: Int): String = "account-realized-pnl-settled-$episodeId-$seq"

    fun message(outcome: SettlementOutcome, zone: ZoneId): OwnerAlertMessage {
        require(outcome.settled) { "outcome must be settled." }
        val target = outcome.target
        val korea = requireNotNull(outcome.korea) { "korea realized must exist when settled." }.realizedKrw
        val manual = outcome.foreignStatus == SettlementStatus.MANUAL

        val koreaText = AlertFormat.krw(korea)
        val headlineAmount: BigDecimal
        val headline: String
        val cells: List<EmbedCell>
        val pairs: List<MailPair>
        if (manual) {
            headlineAmount = korea
            headline = "확정 손익(빗썸) $koreaText"
            cells = listOf(EmbedCell("빗썸", koreaText), EmbedCell("바이낸스", MANUAL_FOREIGN))
            pairs = listOf(MailPair("빗썸", koreaText), MailPair("바이낸스", MANUAL_FOREIGN))
        } else {
            val total = requireNotNull(outcome.totalKrw) { "total must exist when confirmed." }
            val foreign = requireNotNull(outcome.foreign) { "foreign realized must exist when confirmed." }
            val fx = requireNotNull(outcome.fx) { "fx must exist when confirmed." }
            val foreignText = AlertFormat.signedUsdt2(foreign.netUsdt)
            val fxText = AlertFormat.rate(fx.rate)
            headlineAmount = total
            headline = "확정 손익 ${AlertFormat.krw(total)}"
            cells = listOf(EmbedCell("빗썸", koreaText), EmbedCell("바이낸스", foreignText), EmbedCell("환율", fxText))
            pairs = listOf(MailPair("빗썸", koreaText), MailPair("바이낸스", foreignText), MailPair("환율", fxText))
        }
        val footer = "건 #${target.episodeId} · 정산 ${target.seq}"
        val negative = headlineAmount.setScale(0, RoundingMode.HALF_UP).signum() < 0

        return OwnerAlertMessage(
            eventKey = eventKey(target.episodeId, target.seq),
            mail = MailDocument(
                subject = "[실계정] $headline",
                blocks = listOf(
                    MailBlock.Text(listOf(if (manual) "빗썸 확정 손익이 정산되었습니다." else "확정 손익이 정산되었습니다.")),
                    MailBlock.Pairs(pairs),
                    MailBlock.Text(listOf(footer)),
                ),
                basis = outcome.decidedAt,
                zone = zone,
            ),
            discord = EmbedDocument(
                author = AccountPnlAlertContent.AUTHOR,
                title = "💰 $headline",
                color = if (negative) AccountAlertContent.COLOR_SWING_DOWN else AccountAlertContent.COLOR_SWING_UP,
                rows = listOf(cells),
                footer = footer,
                timestamp = outcome.decidedAt,
            ),
        )
    }
}
