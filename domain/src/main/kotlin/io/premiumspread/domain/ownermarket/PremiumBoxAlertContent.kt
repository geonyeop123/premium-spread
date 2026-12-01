package io.premiumspread.domain.ownermarket

import io.premiumspread.domain.aggregation.AggregationWindow
import io.premiumspread.domain.alertmessage.AlertFormat
import io.premiumspread.domain.alertmessage.EmbedCell
import io.premiumspread.domain.alertmessage.EmbedDocument
import io.premiumspread.domain.alertmessage.MailBlock
import io.premiumspread.domain.alertmessage.MailDocument
import io.premiumspread.domain.alertmessage.MailPair
import io.premiumspread.domain.alertmessage.OwnerAlertMessage
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.ownerops.OwnerOpsAlertContent
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** BOX_UNAVAILABLE(#159 design B9·B10) — 마감까지 그날 박스를 저장하지 못했을 때의 운영 알림 문구. */
object PremiumBoxAlertContent {
    private val WINDOW_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)
    private val HUNDRED = BigDecimal(100)

    // 경고 이모지(variation selector 포함)
    private const val WARNING = "⚠️"

    /** `box-unavailable.{pairKey}.{yyyy-MM-dd}` — 그날·pair 당 하나라 outbox (event_key, channel) 유일로 1건이 보장된다. */
    fun eventKey(pair: MarketPair, day: LocalDate): String = "box-unavailable.${MarketKeys.pairKey(pair)}.$day"

    /** [outcome] 은 Computed 가 아니어야 한다. basis = [at]. */
    fun unavailable(
        pair: MarketPair,
        day: LocalDate,
        outcome: BoxOutcome,
        window: AggregationWindow,
        at: Instant,
        zone: ZoneId,
    ): OwnerAlertMessage {
        val reason = when (outcome) {
            is BoxOutcome.Computed -> throw IllegalArgumentException("a computed box is not an unavailable alert.")
            BoxOutcome.LastMinuteMissing -> "23:59 분봉 없음"
            is BoxOutcome.InsufficientEvidence -> "표본 ${outcome.actual} / 기대 ${outcome.expected} (${ratio(outcome)}%)"
        }
        val headline = "김프 박스 계산 불가 $day"
        val pairText = AlertFormat.exchangePair(pair, "/")
        val from = WINDOW_FORMAT.format(window.from.atZone(zone))
        val to = WINDOW_FORMAT.format(window.to.atZone(zone))
        val windowText = "[$from, $to) ${AlertFormat.zoneAbbreviation(window.to, zone)}"
        return OwnerAlertMessage(
            eventKey = eventKey(pair, day),
            mail = MailDocument(
                subject = "[운영] $headline (${pair.symbol.code})",
                blocks = listOf(
                    MailBlock.Text(listOf("$day ${pair.symbol.code} 김프 박스 기준선을 계산하지 못해 저장하지 않았습니다. ($pairText)")),
                    MailBlock.Pairs(listOf(MailPair("사유", reason), MailPair("입력 구간", windowText))),
                    MailBlock.Text(listOf("그날 박스가 저장될 때까지 매분 다시 계산합니다.")),
                ),
                basis = at,
                zone = zone,
            ),
            discord = EmbedDocument(
                author = "${OwnerOpsAlertContent.AUTHOR} · ${pair.symbol.code} $pairText",
                title = "$WARNING $headline",
                color = OwnerOpsAlertContent.ALERT_COLOR,
                rows = listOf(listOf(EmbedCell("사유", reason)), listOf(EmbedCell("입력 구간", windowText))),
                footer = "그날 박스가 저장될 때까지 매분 다시 계산",
                timestamp = at,
            ),
        )
    }

    /** 버림 2자리 — 79.997% 가 기준(80%)을 채운 것처럼 `80.00%` 로 보이지 않게 한다. */
    private fun ratio(outcome: BoxOutcome.InsufficientEvidence): String =
        BigDecimal(outcome.actual).multiply(HUNDRED).divide(BigDecimal(outcome.expected), 2, RoundingMode.DOWN).toPlainString()
}
