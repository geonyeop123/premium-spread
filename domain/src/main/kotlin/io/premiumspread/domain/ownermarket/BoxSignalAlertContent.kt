package io.premiumspread.domain.ownermarket

import io.premiumspread.domain.alertmessage.AlertFormat
import io.premiumspread.domain.alertmessage.EmbedCell
import io.premiumspread.domain.alertmessage.EmbedDocument
import io.premiumspread.domain.alertmessage.MailBlock
import io.premiumspread.domain.alertmessage.MailDocument
import io.premiumspread.domain.alertmessage.MailPair
import io.premiumspread.domain.alertmessage.OwnerAlertMessage
import io.premiumspread.domain.premium.PremiumSnapshot
import java.math.BigDecimal
import java.math.MathContext
import java.time.Instant
import java.time.ZoneId

/** 박스 진입·정리·근접 신호(#161)와 박스 밖 극단(#162)의 메일·Discord 문구. 문구 정본 message-spec.md "시장 알림" 박스 절. */
internal object BoxSignalAlertContent {
    const val ENTRY_COLOR = 0x2ECC71
    const val EXIT_COLOR = 0xE67E22
    const val APPROACH_COLOR = 0xF1C40F

    private const val GREEN_CIRCLE = "🟢"
    private const val RED_CIRCLE = "🔴"
    private const val YELLOW_CIRCLE = "🟡"
    private const val ARROW_UP = "⬆️"
    private const val ARROW_DOWN = "⬇️"
    private const val UNAVAILABLE = "잔고 확인 불가"
    private val HUNDRED = BigDecimal(100)

    fun message(notice: MarketNotice, eventKey: String, zone: ZoneId): OwnerAlertMessage {
        val parts = when (notice) {
            is MarketNotice.BoxEntry -> entry(notice, zone)
            is MarketNotice.BoxExit -> exit(notice, zone)
            is MarketNotice.BoxApproach -> approach(notice, zone)
            is MarketNotice.BoxExtreme -> extreme(notice, zone)
            else -> throw IllegalArgumentException("not a box notice.")
        }
        return OwnerAlertMessage(
            eventKey = eventKey,
            mail = MailDocument(
                subject = "[시장] ${parts.core} (${notice.pair.symbol.code})",
                blocks = parts.blocks,
                basis = notice.at,
                zone = zone,
            ),
            discord = EmbedDocument(
                author = "시장 · ${notice.pair.symbol.code} ${pairText(notice)}",
                title = "${parts.emoji} ${parts.core}",
                color = parts.color,
                rows = parts.rows,
                footer = parts.footer,
                timestamp = notice.at,
            ),
        )
    }

    private class Parts(
        val emoji: String,
        val core: String,
        val color: Int,
        val blocks: List<MailBlock>,
        val rows: List<List<EmbedCell>>,
        val footer: String,
    )

    private fun entry(notice: MarketNotice.BoxEntry, zone: ZoneId): Parts {
        val symbol = notice.pair.symbol.code
        val leverage = AlertFormat.plain(notice.leverage)
        val plan = notice.transfer
        val stop = reservedStop(notice.leverage, notice.current)
        val move = moveText(plan)
        val balanceRows = balances(plan)
        val entryAmount = entryKrw(plan)

        val planPairs = buildList {
            move?.let { add(MailPair("이동", it)) }
            entryAmount?.let { add(MailPair("이동 뒤 진입 금액", it)) }
            add(MailPair("예약 손절", stop))
        }
        val balanceBlock = if (balanceRows == null) {
            MailBlock.Section("잔고", listOf(MailBlock.Text(listOf(UNAVAILABLE))))
        } else {
            MailBlock.Section("잔고", listOf(MailBlock.Pairs(balanceRows.map { MailPair(it.name, it.value) })))
        }
        val discordBalance = balanceRows?.map { EmbedCell(it.name, it.value) } ?: listOf(EmbedCell("이동 금액", UNAVAILABLE))
        val discordPlan = buildList {
            if (balanceRows != null) {
                move?.let { add(EmbedCell("이동", it)) }
            }
            entryAmount?.let { add(EmbedCell("이동 뒤 진입 금액", it)) }
        }
        val rows = buildList {
            add(discordBalance)
            if (discordPlan.isNotEmpty()) add(discordPlan)
            add(listOf(EmbedCell("예약 손절", stop)))
            add(boxCells(notice.box))
            add(closeCells(notice.close, notice.barAt, notice.current, notice.at, zone))
        }
        return Parts(
            emoji = GREEN_CIRCLE,
            core = "박스 진입 신호 ${AlertFormat.percent(notice.close)}",
            color = ENTRY_COLOR,
            blocks = listOf(
                MailBlock.Text(listOf("$symbol 김프가 박스 진입선(P30) 아래입니다. (${pairText(notice)})")),
                closePairs(notice.close, notice.barAt, notice.current, notice.at, zone),
                boxSection(notice.box),
                balanceBlock,
                MailBlock.Section("진입 계획", listOf(MailBlock.Pairs(planPairs))),
                MailBlock.Text(listOf("기준: 레버리지 ${leverage}배. 예약 손절은 유지증거금을 무시한 근사입니다.")),
            ),
            rows = rows,
            footer = "레버리지 ${leverage}배 · 예약 손절은 유지증거금을 무시한 근사",
        )
    }

    private fun exit(notice: MarketNotice.BoxExit, zone: ZoneId): Parts {
        val pnl = notice.pnl
        val pnlText = "${AlertFormat.percent(checkNotNull(pnl.netPercent))} " +
            "(${AlertFormat.krw(checkNotNull(pnl.netKrw))}, ${AlertFormat.clock(pnl.calculatedAt, notice.at, zone)} 관측)"
        return Parts(
            emoji = RED_CIRCLE,
            core = "박스 정리 신호 ${AlertFormat.percent(notice.close)}",
            color = EXIT_COLOR,
            blocks = listOf(
                MailBlock.Text(listOf("${notice.pair.symbol.code} 김프가 박스 정리선(P80) 이상입니다. (${pairText(notice)})")),
                closePairs(notice.close, notice.barAt, notice.current, notice.at, zone),
                boxSection(notice.box),
                MailBlock.Section("실계정", listOf(MailBlock.Pairs(listOf(MailPair("순수익률", pnlText))))),
                MailBlock.Text(listOf("기준: 김프가 P50 이하로 내려온 뒤 다시 P80 이상이면 다시 알립니다.")),
            ),
            rows = listOf(
                boxCells(notice.box),
                closeCells(notice.close, notice.barAt, notice.current, notice.at, zone),
                listOf(EmbedCell("실계정 순수익률", pnlText)),
            ),
            footer = "P50 이하로 내려온 뒤 다시 P80 이상이면 다시 알림",
        )
    }

    private fun approach(notice: MarketNotice.BoxApproach, zone: ZoneId): Parts {
        val margin = marginText(notice.margin)
        val gap = AlertFormat.percentPoint(notice.close - notice.box.entry.value)
        return Parts(
            emoji = YELLOW_CIRCLE,
            core = "박스 진입선 근접 ${AlertFormat.percent(notice.close)}",
            color = APPROACH_COLOR,
            blocks = listOf(
                MailBlock.Text(listOf("${notice.pair.symbol.code} 김프가 박스 진입선(P30) 가까이 왔습니다. (${pairText(notice)})")),
                closePairs(notice.close, notice.barAt, notice.current, notice.at, zone),
                boxSection(notice.box),
                MailBlock.Section(
                    "근접",
                    listOf(MailBlock.Pairs(listOf(MailPair("진입선까지", gap), MailPair("근접 폭", "$margin%p")))),
                ),
                MailBlock.Text(listOf("기준: 진입선 위 $margin%p 이내. P50 이상으로 올라간 뒤 다시 들어오면 다시 알립니다.")),
            ),
            rows = listOf(
                boxCells(notice.box),
                closeCells(notice.close, notice.barAt, notice.current, notice.at, zone),
                listOf(EmbedCell("진입선까지", gap), EmbedCell("근접 폭", "$margin%p")),
            ),
            footer = "P50 이상으로 올라간 뒤 다시 들어오면 다시 알림",
        )
    }

    /** #162 design C6. 기준값은 그날 저장된 박스의 30일 최고·최저다. */
    private fun extreme(notice: MarketNotice.BoxExtreme, zone: ZoneId): Parts {
        val up = notice.direction == MarketDirection.UP
        val label = if (up) "30일 최고" else "30일 최저"
        val action = if (up) "30일 최고를 넘었습니다" else "30일 최저 아래로 내려갔습니다"
        val diff = AlertFormat.percentPoint(notice.close - notice.reference)
        val cooldown = AlertFormat.threshold(notice.cooldown)
        return Parts(
            emoji = if (up) ARROW_UP else ARROW_DOWN,
            core = "김프 ${if (up) "30일 최고 돌파" else "30일 최저 이탈"} ${AlertFormat.percent(notice.close)}",
            color = if (up) OwnerMarketAlertContent.UP_COLOR else OwnerMarketAlertContent.DOWN_COLOR,
            blocks = listOf(
                MailBlock.Text(listOf("${notice.pair.symbol.code} 김프가 박스 $action. (${pairText(notice)})")),
                closePairs(notice.close, notice.barAt, notice.current, notice.at, zone),
                MailBlock.Section(
                    "박스",
                    listOf(
                        MailBlock.Pairs(
                            listOf(
                                MailPair(label, AlertFormat.percent(notice.reference)),
                                MailPair("차이", diff),
                                MailPair("P30 (진입선)", AlertFormat.percent(notice.box.entry.value)),
                                MailPair("P80 (정리선)", AlertFormat.percent(notice.box.exit.value)),
                            ),
                        ),
                    ),
                ),
                MailBlock.Text(listOf("기준: 오늘 박스의 $label(저장값). 같은 방향은 $cooldown 동안 다시 알리지 않습니다.")),
            ),
            rows = listOf(
                listOf(EmbedCell(label, AlertFormat.percent(notice.reference)), EmbedCell("차이", diff)),
                listOf(
                    EmbedCell("P30", AlertFormat.percent(notice.box.entry.value)),
                    EmbedCell("P80", AlertFormat.percent(notice.box.exit.value)),
                ),
                closeCells(notice.close, notice.barAt, notice.current, notice.at, zone),
            ),
            footer = "오늘 박스 $label 기준 · 같은 방향은 $cooldown 동안 다시 알리지 않음",
        )
    }

    /** 최소 소수 2자리, 그 이상은 설정 정밀도 그대로 - `0.10`. */
    private fun marginText(value: BigDecimal): String {
        val stripped = value.stripTrailingZeros()
        return (if (stripped.scale() < 2) stripped.setScale(2) else stripped).toPlainString()
    }

    private class Line(val name: String, val value: String)

    /** null = 잔고 확인 불가. */
    private fun balances(plan: BoxTransferPlan): List<Line>? = when (plan) {
        is BoxTransferPlan.ToBinance -> balanceLines(plan.bithumbKrw, plan.binanceUsdt)
        is BoxTransferPlan.ToBithumb -> balanceLines(plan.bithumbKrw, plan.binanceUsdt)
        is BoxTransferPlan.NotNeeded -> balanceLines(plan.bithumbKrw, plan.binanceUsdt)
        BoxTransferPlan.Unavailable -> null
    }

    private fun balanceLines(krw: BigDecimal, usdt: BigDecimal): List<Line> = listOf(
        Line("빗썸 원화", AlertFormat.krwPrice(krw)),
        Line("Binance 사용 가능", AlertFormat.usdt2(usdt)),
    )

    /** null = 잔고 확인 불가라 이동 줄이 없다. */
    private fun moveText(plan: BoxTransferPlan): String? = when (plan) {
        is BoxTransferPlan.ToBinance ->
            "빗썸 → Binance ${AlertFormat.krwPrice(plan.krw)} (받는 ${AlertFormat.usdt2(plan.usdtReceived)})"

        is BoxTransferPlan.ToBithumb ->
            "Binance → 빗썸 ${AlertFormat.usdt2(plan.usdt)} (받는 ${AlertFormat.krwPrice(plan.krwReceived)})"

        is BoxTransferPlan.NotNeeded -> "이동 필요 없음"

        BoxTransferPlan.Unavailable -> null
    }

    private fun entryKrw(plan: BoxTransferPlan): String? = when (plan) {
        is BoxTransferPlan.ToBinance -> AlertFormat.krwPrice(plan.entryKrw)
        is BoxTransferPlan.ToBithumb -> AlertFormat.krwPrice(plan.entryKrw)
        is BoxTransferPlan.NotNeeded -> AlertFormat.krwPrice(plan.entryKrw)
        BoxTransferPlan.Unavailable -> null
    }

    /** `약 +31.67% (79,000 USDT)` — 진입가(Binance 현재가 F) 대비 +95/L %, F×(1+0.95/L). 현재가가 없으면 퍼센트만. */
    private fun reservedStop(leverage: BigDecimal, current: PremiumSnapshot?): String {
        val ratio = BoxSignalSettings.RESERVED_STOP_RATIO.divide(leverage, MathContext.DECIMAL64)
        val percent = "약 +${AlertFormat.format("0.00", ratio.multiply(HUNDRED))}%"
        val foreign = current?.foreignPrice ?: return percent
        val price = foreign.multiply(BigDecimal.ONE.add(ratio), MathContext.DECIMAL64)
        return "$percent (${AlertFormat.usdtPrice(price)})"
    }

    private fun boxCells(box: PremiumBox): List<EmbedCell> = listOf(
        EmbedCell("P30", AlertFormat.percent(box.entry.value)),
        EmbedCell("P50", AlertFormat.percent(box.mid.value)),
        EmbedCell("P80", AlertFormat.percent(box.exit.value)),
    )

    private fun boxSection(box: PremiumBox): MailBlock = MailBlock.Section(
        "박스",
        listOf(
            MailBlock.Pairs(
                listOf(
                    MailPair("P30 (진입선)", AlertFormat.percent(box.entry.value)),
                    MailPair("P50 (중간)", AlertFormat.percent(box.mid.value)),
                    MailPair("P80 (정리선)", AlertFormat.percent(box.exit.value)),
                ),
            ),
        ),
    )

    private fun closePairs(
        close: BigDecimal,
        barAt: Instant,
        current: PremiumSnapshot?,
        at: Instant,
        zone: ZoneId,
    ): MailBlock {
        val pairs = buildList {
            add(MailPair("판정 김프", "${AlertFormat.percent(close)} (${AlertFormat.clock(barAt, at, zone)} 분봉)"))
            current?.let {
                add(
                    MailPair(
                        "현재 김프",
                        "${AlertFormat.percent(it.premiumRate)} (${AlertFormat.clock(it.observedAt, at, zone)} 관측)",
                    ),
                )
            }
        }
        return MailBlock.Pairs(pairs)
    }

    private fun closeCells(
        close: BigDecimal,
        barAt: Instant,
        current: PremiumSnapshot?,
        at: Instant,
        zone: ZoneId,
    ): List<EmbedCell> = buildList {
        add(EmbedCell("판정 김프", "${AlertFormat.percent(close)} (${AlertFormat.clock(barAt, at, zone)} 분봉)"))
        current?.let { add(EmbedCell("현재 김프", AlertFormat.percent(it.premiumRate))) }
    }

    private fun pairText(notice: MarketNotice): String = AlertFormat.exchangePair(notice.pair, "/")
}
