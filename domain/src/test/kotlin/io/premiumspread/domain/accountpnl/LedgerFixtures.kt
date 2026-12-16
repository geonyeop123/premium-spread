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

internal val FIXTURE_OBSERVED_AT: Instant = Instant.parse("2026-10-20T00:00:00Z")

/** 빗썸 현물 스냅샷. 테스트마다 다른 값은 이름 붙인 인자로 넘긴다 — 기본값에 기대어 단언하지 않는다. */
internal fun koreaSpot(
    quantity: BigDecimal = BigDecimal.ONE,
    averageBuyPrice: BigDecimal = BigDecimal("100000000"),
    averageBuyPriceModified: Boolean = false,
    entryFeeKrw: BigDecimal? = null,
    sellFeeRate: BigDecimal = BigDecimal("0.0004"),
    bidLevels: List<PriceLevel> = emptyList(),
    lastPrice: BigDecimal = BigDecimal("100000000"),
    bidObservedAt: Instant = FIXTURE_OBSERVED_AT,
    krwBalance: BigDecimal? = null,
    usdtLastPriceKrw: BigDecimal? = null,
) = KoreaSpotAccountSnapshot(
    quantity = quantity,
    averageBuyPrice = averageBuyPrice,
    averageBuyPriceModified = averageBuyPriceModified,
    entryFeeKrw = entryFeeKrw,
    sellFeeRate = sellFeeRate,
    bidLevels = bidLevels,
    lastPrice = lastPrice,
    bidObservedAt = bidObservedAt,
    krwBalance = krwBalance,
    usdtLastPriceKrw = usdtLastPriceKrw,
)

/** 바이낸스 선물 스냅샷. 기본은 숏 1개. */
internal fun foreignPerp(
    signedQuantity: BigDecimal = BigDecimal.ONE.negate(),
    entryPrice: BigDecimal = BigDecimal("70000"),
    entryCommissionUsdt: BigDecimal? = null,
    fundingUsdt: BigDecimal? = null,
    takerFeeRate: BigDecimal = BigDecimal("0.0005"),
    askLevels: List<PriceLevel> = emptyList(),
    lastPrice: BigDecimal = BigDecimal("70000"),
    askObservedAt: Instant = FIXTURE_OBSERVED_AT,
    positionSource: ForeignPerpPositionSource = ForeignPerpPositionSource.EXCHANGE_API,
    balance: ForeignPerpBalance? = null,
    positionRisk: ForeignPerpPositionRisk? = null,
    symbolConfig: ForeignPerpSymbolConfig? = null,
) = ForeignPerpAccountSnapshot(
    signedQuantity = signedQuantity,
    entryPrice = entryPrice,
    entryCommissionUsdt = entryCommissionUsdt,
    fundingUsdt = fundingUsdt,
    takerFeeRate = takerFeeRate,
    askLevels = askLevels,
    lastPrice = lastPrice,
    askObservedAt = askObservedAt,
    positionSource = positionSource,
    balance = balance,
    positionRisk = positionRisk,
    symbolConfig = symbolConfig,
)

/** 정규화 leg — [KoreaLeg.of] 를 거친다(dust → EMPTY, stripTrailingZeros). */
internal fun koreaLeg(quantity: String, average: String = "100000000") = KoreaLeg.of(BigDecimal(quantity), BigDecimal(average))

/** 정규화 leg — [ForeignLeg.of] 를 거친다. 숏은 음수 수량으로 넘긴다. */
internal fun foreignLeg(quantity: String, entry: String = "70000") = ForeignLeg.of(BigDecimal(quantity), BigDecimal(entry))
