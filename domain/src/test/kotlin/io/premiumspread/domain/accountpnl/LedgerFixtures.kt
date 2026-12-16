package io.premiumspread.domain.accountpnl

import java.math.BigDecimal
import java.time.Instant

internal fun ledgerEpisode(
    id: Long = 1,
    status: LedgerEpisodeStatus = LedgerEpisodeStatus.CLOSED,
    openedAt: Instant = Instant.parse("2026-01-01T00:00:00Z"),
    koreaSettlement: SettlementStatus? = SettlementStatus.CONFIRMED,
    foreignSettlement: SettlementStatus? = SettlementStatus.CONFIRMED,
    settledSeq: Int? = 1,
    settledAt: Instant? = Instant.parse("2026-01-02T00:00:00Z"),
    koreaRealizedKrw: BigDecimal? = BigDecimal("999"),
    total: BigDecimal? = BigDecimal("100"),
) = LedgerEpisode(
    id = id,
    status = status,
    openedAt = openedAt,
    closedAt = if (status == LedgerEpisodeStatus.CLOSED) openedAt.plusSeconds(60) else null,
    koreaSettlement = koreaSettlement,
    foreignSettlement = foreignSettlement,
    settlementFailure = null,
    settledSeq = settledSeq,
    settledAt = settledAt,
    koreaRealizedKrw = koreaRealizedKrw,
    foreignRealizedPnlUsdt = null,
    foreignCommissionUsdt = null,
    foreignFundingUsdt = null,
    fxRate = null,
    fxObservedAt = null,
    totalRealizedKrw = total,
)
