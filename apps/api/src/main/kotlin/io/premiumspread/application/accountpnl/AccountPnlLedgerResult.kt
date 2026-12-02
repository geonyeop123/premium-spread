package io.premiumspread.application.accountpnl

import java.math.BigDecimal
import java.time.Instant
import java.time.YearMonth

/**
 * 확정 손익 장부 조회 결과 (#183 design D3). 금액은 실계정 값이라 toString 에 넣지 않는다.
 *
 * Facade 공개 계약이라 Domain 타입을 노출하지 않는다(root `architectureTest`) — 상태 enum 은 이름 문자열로 싣고
 * Domain → Result 변환은 Facade 가 한다.
 */
class AccountPnlLedgerResult private constructor() {

    data class EpisodePage(val episodes: List<Episode>, val nextCursor: String?)

    /** [ledgerState] 는 `CONFIRMED|MANUAL|PENDING|NONE`, 정산 상태는 `PENDING|CONFIRMED|MANUAL` 이름이다. */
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
    }

    data class Counts(val confirmed: Int, val manual: Int, val pending: Int)

    data class Month(val month: YearMonth, val totalKrw: BigDecimal, val count: Int) {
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
    }
}
