package io.premiumspread.application.accountpnl

import io.premiumspread.application.common.ApplicationError
import io.premiumspread.application.common.ApplicationException
import io.premiumspread.domain.accountpnl.AccountLivePosition
import io.premiumspread.domain.accountpnl.AccountLivePositionReadPort
import io.premiumspread.domain.accountpnl.AccountLiveSeriesWindow
import io.premiumspread.domain.accountpnl.AccountOpenEpisodeReadPort
import io.premiumspread.domain.accountpnl.AccountPnlOwnerPolicy
import io.premiumspread.domain.accountpnl.RecordedPositionEvent
import io.premiumspread.domain.member.MemberService
import org.springframework.stereotype.Service
import java.time.Clock

/**
 * 실계정 열린 포지션 조회 유스케이스 (#198 design D1·D2).
 *
 * 장부 조회([AccountPnlLedgerFacade])와 같이 **첫 줄에서** owner 를 판정한다 — 비 owner·회원 없음·허가 목록 빔은 모두
 * `ACCOUNT_PNL_NOT_FOUND`(404)이고 port 를 읽지 않는다. 입력 검증(`to <= from` → `INVALID_ARGUMENT`)은 판정 뒤다.
 * 판정 세 줄은 장부 Facade 와 중복이지만 장부 Facade 를 건드리지 않으려고 공유 컴포넌트로 빼지 않았다(design D1).
 */
@Service
class AccountLivePositionFacade(
    private val memberService: MemberService,
    private val ownerPolicy: AccountPnlOwnerPolicy,
    private val livePositionReadPort: AccountLivePositionReadPort,
    private val openEpisodeReadPort: AccountOpenEpisodeReadPort,
    private val clock: Clock,
) {

    fun live(criteria: AccountLivePositionCriteria.Live): AccountLivePositionResult.Live {
        rejectWhenNotOwner(criteria.memberId)

        return AccountLivePosition.of(livePositionReadPort.live(), clock.instant()).toResult()
    }

    fun series(criteria: AccountLivePositionCriteria.Series): AccountLivePositionResult.Series {
        rejectWhenNotOwner(criteria.memberId)

        val from = criteria.from
        val to = criteria.to
        if (from != null && to != null && !to.isAfter(from)) {
            throw ApplicationException(ApplicationError.INVALID_ARGUMENT)
        }
        val open = openEpisodeReadPort.findOpenEpisode() ?: return AccountLivePositionResult.Series.NO_OPEN_EPISODE
        val window = AccountLiveSeriesWindow.of(open.openedAt, from, to, clock.instant())
        val points = if (window.empty) {
            emptyList()
        } else {
            livePositionReadPort.series(open.id, window.from, window.to, window.bucketSeconds)
        }
        return AccountLivePositionResult.Series(
            episodeId = open.id,
            from = window.from,
            to = window.to,
            bucketSeconds = window.bucketSeconds,
            points = points.map {
                AccountLivePositionResult.Point(it.observedAt, it.netKrw, it.netPercent, it.premiumGapPercentPoint)
            },
        )
    }

    private fun rejectWhenNotOwner(memberId: Long) {
        if (!ownerPolicy.isAuthorized(memberService.findById(memberId)?.email)) {
            throw ApplicationException(ApplicationError.ACCOUNT_PNL_NOT_FOUND)
        }
    }
}

// Domain → Result 변환. Facade 공개 계약에 Domain 타입이 나오지 않도록 이 파일 안의 private 함수로 둔다.

private fun AccountLivePosition.toResult() = AccountLivePositionResult.Live(
    state = state.name,
    asOf = asOf,
    cash = cash?.let {
        AccountLivePositionResult.Cash(it.bithumbKrwBalance, it.binanceAvailableUsdt, it.bithumbUsdtPriceKrw, it.observedAt)
    },
    holding = holding?.toResult(),
    flat = flat?.toResult(),
)

private fun AccountLivePosition.Holding.toResult() = AccountLivePositionResult.Holding(
    episodeId = episodeId,
    openedAt = openedAt,
    hedgeStatus = hedgeStatus.name,
    observation = observation?.toResult(),
    events = events.map { it.toResult() },
)

private fun AccountLivePosition.Observation.toResult() = AccountLivePositionResult.Observation(
    observedAt = observedAt,
    stale = stale,
    netKrw = netKrw,
    netPercent = netPercent,
    fxRate = fxRate,
    premium = premium.toResult(),
    breakdown = breakdown?.toResult(),
    risk = risk?.toResult(),
)

private fun AccountLivePosition.Premium.toResult() =
    AccountLivePositionResult.Premium(entryPercent, currentPercent, gapPercentPoint, observedAt)

private fun AccountLivePosition.Breakdown.toResult() = AccountLivePositionResult.Breakdown(
    koreaPnlKrw = koreaPnlKrw,
    foreignPnlKrw = foreignPnlKrw,
    costKrw = costKrw,
    grossKrw = grossKrw,
    koreaValueKrw = koreaValueKrw,
    costs = AccountLivePositionResult.Costs(
        koreaEntryFeeKrw = costs.koreaEntryFeeKrw,
        foreignEntryFeeKrw = costs.foreignEntryFeeKrw,
        koreaExitFeeKrw = costs.koreaExitFeeKrw,
        foreignExitFeeKrw = costs.foreignExitFeeKrw,
        fundingKrw = costs.fundingKrw,
        koreaEntryFeeUnrecovered = costs.koreaEntryFeeUnrecovered,
        foreignEntryFeeUnrecovered = costs.foreignEntryFeeUnrecovered,
        fundingUnrecovered = costs.fundingUnrecovered,
    ),
    korea = AccountLivePositionResult.KoreaLeg(korea.quantity, korea.averagePrice, korea.exitPrice, korea.pnlKrw),
    foreign = AccountLivePositionResult.ForeignLeg(
        quantity = foreign.quantity,
        entryPrice = foreign.entryPrice,
        exitPrice = foreign.exitPrice,
        pnlUsdt = foreign.pnlUsdt,
        pnlKrw = foreign.pnlKrw,
        entryFeeUsdt = foreign.entryFeeUsdt,
        exitFeeUsdt = foreign.exitFeeUsdt,
        fundingUsdt = foreign.fundingUsdt,
    ),
)

private fun AccountLivePosition.Risk.toResult() = AccountLivePositionResult.Risk(
    leverage = leverage,
    marginType = marginType?.name,
    markPrice = markPrice,
    liquidationPrice = liquidationPrice,
    liquidationProgressPercent = liquidationProgressPercent,
    nextAlertLevel = nextAlertLevel,
    isolatedMargin = isolatedMargin,
    maintMargin = maintMargin,
)

private fun RecordedPositionEvent.toResult() = AccountLivePositionResult.Event(
    seq = seq,
    type = event.type.name,
    occurredAt = event.occurredAt,
    koreaQuantity = event.legs.korea.quantity,
    koreaAveragePrice = event.legs.korea.averageBuyPrice,
    foreignSignedQuantity = event.legs.foreign.signedQuantity,
    foreignEntryPrice = event.legs.foreign.entryPrice,
    hedged = event.hedged,
)

private fun AccountLivePosition.Flat.toResult() = AccountLivePositionResult.Flat(
    lastClosed = lastClosed?.let {
        AccountLivePositionResult.LastClosed(
            episodeId = it.episodeId,
            openedAt = it.openedAt,
            closedAt = it.closedAt,
            ledgerState = it.ledgerState.name,
            koreaKrw = it.koreaKrw,
            foreignKrw = it.foreignKrw,
            costKrw = it.costKrw,
            totalKrw = it.totalKrw,
        )
    },
    reentryPremium = reentryPremium?.toResult(),
)
