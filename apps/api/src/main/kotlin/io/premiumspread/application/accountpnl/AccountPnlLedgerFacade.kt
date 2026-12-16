package io.premiumspread.application.accountpnl

import io.premiumspread.application.common.ApplicationError
import io.premiumspread.application.common.ApplicationException
import io.premiumspread.domain.accountpnl.AccountPnlLedgerPolicy
import io.premiumspread.domain.accountpnl.AccountPnlLedgerReadPort
import io.premiumspread.domain.accountpnl.AccountPnlOwnerPolicy
import io.premiumspread.domain.accountpnl.LedgerEpisode
import io.premiumspread.domain.accountpnl.LedgerSummary
import io.premiumspread.domain.member.Member
import io.premiumspread.domain.member.MemberService
import org.springframework.stereotype.Service

/**
 * 확정 손익 장부 조회 유스케이스 (#183 design D1·D2·D3·D5·D6).
 *
 * ## owner 판정이 모든 것보다 먼저다 (D2)
 *
 * 실계정 손익이므로 인증만으로는 볼 수 없다 — 회원 가입이 공개 endpoint 다. 두 유스케이스 모두
 * **첫 줄에서** [rejectWhenNotOwner] 로 판정하고, port 를 읽거나 입력을 검증하기 전에 거절한다.
 * owner 아님·회원 행 없음·허가 목록 비어 있음은 모두 `ACCOUNT_PNL_NOT_FOUND`(404) 하나로 모은다.
 * 입력 검증을 판정보다 앞에 두면 비owner 가 400/404 차이로 endpoint 동작을 탐색할 수 있다.
 *
 * ## 입력 검증 (D3)
 *
 * `to <= from`, size 1..500 밖, 디코딩할 수 없는 cursor 는 `INVALID_ARGUMENT`(400). 판정 뒤에 두려고
 * Controller 가 아니라 여기서 한다.
 */
@Service
class AccountPnlLedgerFacade(
    private val memberService: MemberService,
    private val ownerPolicy: AccountPnlOwnerPolicy,
    private val ledgerReadPort: AccountPnlLedgerReadPort,
    private val settings: AccountPnlLedgerSettings,
) {

    fun episodes(criteria: AccountPnlLedgerCriteria.Episodes): AccountPnlLedgerResult.EpisodePage {
        rejectWhenNotOwner(memberService.findById(criteria.memberId))

        val from = criteria.from
        val to = criteria.to
        if (from != null && to != null && !to.isAfter(from)) invalid()
        if (criteria.size !in SIZE_RANGE) invalid()
        val cursor = criteria.cursor?.let { AccountPnlLedgerCursorCodec.decode(it) ?: invalid() }

        val page = ledgerReadPort.page(from, to, cursor, criteria.size)
        return AccountPnlLedgerResult.EpisodePage(
            episodes = page.episodes.map { it.toResult() },
            nextCursor = page.next?.let(AccountPnlLedgerCursorCodec::encode),
        )
    }

    fun summary(criteria: AccountPnlLedgerCriteria.Summary): AccountPnlLedgerResult.Summary {
        rejectWhenNotOwner(memberService.findById(criteria.memberId))

        val summary = AccountPnlLedgerPolicy.summarize(ledgerReadPort.summaryInputs(), settings.seed)
        return summary.toResult()
    }

    private fun rejectWhenNotOwner(member: Member?) {
        if (!ownerPolicy.isAuthorized(member?.email)) {
            throw ApplicationException(ApplicationError.ACCOUNT_PNL_NOT_FOUND)
        }
    }

    private fun LedgerEpisode.toResult(): AccountPnlLedgerResult.Episode = AccountPnlLedgerResult.Episode(
        id = id,
        status = status.name,
        openedAt = openedAt,
        closedAt = closedAt,
        koreaSettlement = koreaSettlement?.name,
        foreignSettlement = foreignSettlement?.name,
        settlementFailure = settlementFailure?.name,
        settledSeq = settledSeq,
        settledAt = settledAt,
        koreaRealizedKrw = koreaRealizedKrw,
        foreignRealizedPnlUsdt = foreignRealizedPnlUsdt,
        foreignCommissionUsdt = foreignCommissionUsdt,
        foreignFundingUsdt = foreignFundingUsdt,
        fxRate = fxRate,
        fxObservedAt = fxObservedAt,
        totalRealizedKrw = totalRealizedKrw,
        ledgerState = ledgerState.name,
    )

    private fun LedgerSummary.toResult(): AccountPnlLedgerResult.Summary = AccountPnlLedgerResult.Summary(
        confirmedTotalKrw = confirmedTotalKrw,
        counts = AccountPnlLedgerResult.Counts(confirmedCount, manualCount, pendingCount),
        months = months.map { AccountPnlLedgerResult.Month(it.month, it.totalKrw, it.count) },
        curve = curve.map { AccountPnlLedgerResult.CurvePoint(it.at, it.episodeId, it.totalKrw, it.cumulativeKrw) },
        seedKrw = seedKrw,
        returnPercent = returnPercent,
    )

    private fun invalid(): Nothing = throw ApplicationException(ApplicationError.INVALID_ARGUMENT)

    private companion object {
        val SIZE_RANGE = 1..500
    }
}
