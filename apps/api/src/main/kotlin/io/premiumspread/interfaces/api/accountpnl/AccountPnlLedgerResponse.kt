package io.premiumspread.interfaces.api.accountpnl

import io.premiumspread.application.accountpnl.AccountPnlLedgerResult
import java.math.BigDecimal
import java.time.Instant

/**
 * 확정 손익 장부 응답 DTO (#183 design D3, `.ai/rules/naming.md` inner class 패턴).
 *
 * - NULL 은 JSON `null` 그대로 낸다(필드를 빼지 않는다). 이 앱은 Jackson 전역 `NON_NULL` 을 쓰지 않는다.
 * - 시각은 ISO-8601 `Instant`, 월은 `"YYYY-MM"`(Asia/Seoul 기준 월, domain 이 이미 계산) 문자열이다.
 * - 금액은 실계정 값이라 toString 에 넣지 않는다.
 */
class AccountPnlLedgerResponse private constructor() {

    data class EpisodePage(val episodes: List<Episode>, val nextCursor: String?) {
        companion object {
            fun from(result: AccountPnlLedgerResult.EpisodePage): EpisodePage =
                EpisodePage(result.episodes.map(Episode::from), result.nextCursor)
        }
    }

    @Suppress("LongParameterList")
    data class Episode(
        val id: Long,
        val status: String,
        val openedAt: Instant,
        val closedAt: Instant?,
        val koreaSettlement: String?,
        val foreignSettlement: String?,
        val settlementFailure: String?,
        val settledSeq: Int?,
        val settledAt: Instant?,
        val koreaRealizedKrw: BigDecimal?,
        val foreignRealizedPnlUsdt: BigDecimal?,
        val foreignCommissionUsdt: BigDecimal?,
        val foreignFundingUsdt: BigDecimal?,
        val fxRate: BigDecimal?,
        val fxObservedAt: Instant?,
        val totalRealizedKrw: BigDecimal?,
        val ledgerState: String,
    ) {
        override fun toString(): String = "Episode(id=$id, status=$status, ledgerState=$ledgerState)"

        companion object {
            fun from(result: AccountPnlLedgerResult.Episode): Episode = Episode(
                id = result.id,
                status = result.status,
                openedAt = result.openedAt,
                closedAt = result.closedAt,
                koreaSettlement = result.koreaSettlement,
                foreignSettlement = result.foreignSettlement,
                settlementFailure = result.settlementFailure,
                settledSeq = result.settledSeq,
                settledAt = result.settledAt,
                koreaRealizedKrw = result.koreaRealizedKrw,
                foreignRealizedPnlUsdt = result.foreignRealizedPnlUsdt,
                foreignCommissionUsdt = result.foreignCommissionUsdt,
                foreignFundingUsdt = result.foreignFundingUsdt,
                fxRate = result.fxRate,
                fxObservedAt = result.fxObservedAt,
                totalRealizedKrw = result.totalRealizedKrw,
                ledgerState = result.ledgerState,
            )
        }
    }

    data class Counts(val confirmed: Int, val manual: Int, val pending: Int)

    data class Month(val month: String, val totalKrw: BigDecimal, val count: Int) {
        override fun toString(): String = "Month(month=$month, count=$count)"
    }

    data class CurvePoint(val at: Instant, val episodeId: Long, val totalKrw: BigDecimal, val cumulativeKrw: BigDecimal) {
        override fun toString(): String = "CurvePoint(at=$at, episodeId=$episodeId)"
    }

    data class Summary(
        val confirmedTotalKrw: BigDecimal,
        val counts: Counts,
        val months: List<Month>,
        val curve: List<CurvePoint>,
        val seedKrw: BigDecimal?,
        val returnPercent: BigDecimal?,
    ) {
        override fun toString(): String = "Summary(counts=$counts)"

        companion object {
            fun from(result: AccountPnlLedgerResult.Summary): Summary = Summary(
                confirmedTotalKrw = result.confirmedTotalKrw,
                counts = Counts(result.counts.confirmed, result.counts.manual, result.counts.pending),
                months = result.months.map { Month(it.month.toString(), it.totalKrw, it.count) },
                curve = result.curve.map { CurvePoint(it.at, it.episodeId, it.totalKrw, it.cumulativeKrw) },
                seedKrw = result.seedKrw,
                returnPercent = result.returnPercent,
            )
        }
    }
}
