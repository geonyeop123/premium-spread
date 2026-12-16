package io.premiumspread.domain.accountpnl

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/** 확정 손익 장부의 건 분류 (design D4). */
enum class LedgerState { CONFIRMED, MANUAL, PENDING, NONE }

/** 건의 열림·닫힘. DB `account_position_episode.status` CHECK 와 같은 두 값이다. */
enum class LedgerEpisodeStatus { OPEN, CLOSED }

/** 장부의 한 건(`account_position_episode` 한 행)의 읽기 모델. 금액은 실계정 값이므로 toString 에 넣지 않는다. */
data class LedgerEpisode(
    val id: Long,
    val status: LedgerEpisodeStatus,
    val openedAt: Instant,
    val closedAt: Instant?,
    val koreaSettlement: SettlementStatus?,
    val foreignSettlement: SettlementStatus?,
    val settlementFailure: SettlementFailure?,
    val settledSeq: Int?,
    val settledAt: Instant?,
    val koreaRealizedKrw: BigDecimal?,
    val foreignRealizedPnlUsdt: BigDecimal?,
    val foreignCommissionUsdt: BigDecimal?,
    val foreignFundingUsdt: BigDecimal?,
    val fxRate: BigDecimal?,
    val fxObservedAt: Instant?,
    val totalRealizedKrw: BigDecimal?,
) {
    /** 아직 정산할 사건이 남았는가: 어느 쪽이 PENDING 이거나, 정리됐는데 확정 seq 가 없다. */
    val hasPendingEvent: Boolean
        get() = koreaSettlement == SettlementStatus.PENDING ||
            foreignSettlement == SettlementStatus.PENDING ||
            (status == LedgerEpisodeStatus.CLOSED && settledSeq == null)

    val ledgerState: LedgerState
        get() = when {
            settledSeq != null -> if (totalRealizedKrw != null) LedgerState.CONFIRMED else LedgerState.MANUAL
            hasPendingEvent -> LedgerState.PENDING
            else -> LedgerState.NONE
        }

    override fun toString(): String = "LedgerEpisode(id=$id, status=$status, ledgerState=$ledgerState)"
}

/** 건 목록 커서. 정렬 키 `(openedAt, id)`. */
data class LedgerCursor(val openedAt: Instant, val id: Long)

data class LedgerPage(val episodes: List<LedgerEpisode>, val next: LedgerCursor?)

interface AccountPnlLedgerReadPort {
    /** `[from, to)` 범위의 건 한 페이지. */
    fun page(from: Instant?, to: Instant?, cursor: LedgerCursor?, size: Int): LedgerPage

    /** 요약 입력: 확정 seq 가 있거나 정산할 사건이 남은 건. */
    fun summaryInputs(): List<LedgerEpisode>
}

/** 수익률 분모. 양수여야 한다. */
@JvmInline
value class SeedKrw(val value: BigDecimal) {
    init {
        require(value.signum() > 0) { "seed must be positive" }
    }

    override fun toString(): String = "SeedKrw"
}

/** 월 합계. 금액은 실계정 값이므로 toString 에 넣지 않는다. */
data class LedgerMonth(val month: YearMonth, val totalKrw: BigDecimal, val count: Int) {
    override fun toString(): String = "LedgerMonth(month=$month, count=$count)"
}

/** 누적 곡선 점. 금액은 실계정 값이므로 toString 에 넣지 않는다. */
data class LedgerCurvePoint(val at: Instant, val episodeId: Long, val totalKrw: BigDecimal, val cumulativeKrw: BigDecimal) {
    override fun toString(): String = "LedgerCurvePoint(at=$at, episodeId=$episodeId)"
}

data class LedgerSummary(
    val confirmedTotalKrw: BigDecimal,
    val confirmedCount: Int,
    val manualCount: Int,
    val pendingCount: Int,
    val months: List<LedgerMonth>,
    val curve: List<LedgerCurvePoint>,
    val seedKrw: BigDecimal?,
    val returnPercent: BigDecimal?,
) {
    override fun toString(): String =
        "LedgerSummary(confirmedCount=$confirmedCount, manualCount=$manualCount, pendingCount=$pendingCount)"
}

/** 장부 합계 정책 (design D4·D5). CONFIRMED 건의 `totalRealizedKrw` 만 쓰고 쪽 값은 읽지 않는다. */
object AccountPnlLedgerPolicy {
    val ZONE: ZoneId = ZoneId.of("Asia/Seoul")

    private val HUNDRED = BigDecimal(100)

    fun summarize(episodes: List<LedgerEpisode>, seed: SeedKrw?): LedgerSummary {
        val confirmed = episodes
            .filter { it.ledgerState == LedgerState.CONFIRMED }
            .sortedWith(compareBy<LedgerEpisode> { requireNotNull(it.settledAt) }.thenBy { it.id })

        var running = BigDecimal.ZERO
        val curve = confirmed.map {
            val total = requireNotNull(it.totalRealizedKrw)
            running = running.add(total)
            LedgerCurvePoint(requireNotNull(it.settledAt), it.id, total, running)
        }
        val months = confirmed
            .groupBy { YearMonth.from(requireNotNull(it.settledAt).atZone(ZONE)) }
            .toSortedMap()
            .map { (month, list) ->
                LedgerMonth(month, list.fold(BigDecimal.ZERO) { a, e -> a.add(requireNotNull(e.totalRealizedKrw)) }, list.size)
            }

        return LedgerSummary(
            confirmedTotalKrw = running,
            confirmedCount = confirmed.size,
            manualCount = episodes.count { it.ledgerState == LedgerState.MANUAL },
            pendingCount = episodes.count { it.hasPendingEvent },
            months = months,
            curve = curve,
            seedKrw = seed?.value,
            returnPercent = seed?.let { running.multiply(HUNDRED).divide(it.value, 2, RoundingMode.HALF_UP) },
        )
    }
}
