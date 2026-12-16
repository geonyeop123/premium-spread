package io.premiumspread.domain.accountpnl

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant

class PositionLegObservationTest {
    private val at = Instant.parse("2026-01-01T00:00:00Z")

    private fun risk(liquidationPrice: BigDecimal? = BigDecimal("41000.12")) =
        ForeignPerpPositionRisk(
            liquidationPrice = liquidationPrice,
            markPrice = BigDecimal("65000.5"),
            isolatedMargin = BigDecimal("321.987"),
            isolatedWallet = BigDecimal("330"),
            maintMargin = BigDecimal("12.25"),
            positionInitialMargin = BigDecimal("300"),
            notional = BigDecimal("6500"),
        )

    private val koreaBase = koreaSpot(
        quantity = BigDecimal("1.5"),
        entryFeeKrw = BigDecimal("1234.5678"),
        bidLevels = listOf(PriceLevel(BigDecimal("100000000"), BigDecimal("10"))),
        bidObservedAt = at,
    )

    private val foreignBase = foreignPerp(
        signedQuantity = BigDecimal("-1.5"),
        entryPrice = BigDecimal("65000"),
        entryCommissionUsdt = BigDecimal("2.5"),
        fundingUsdt = BigDecimal("-0.75"),
        askLevels = listOf(PriceLevel(BigDecimal("65000"), BigDecimal("10"))),
        lastPrice = BigDecimal("65000"),
        askObservedAt = at,
        positionRisk = risk(),
        symbolConfig = ForeignPerpSymbolConfig(10, ForeignPerpMarginType.ISOLATED),
    )

    @Test
    fun `거래소 API 두 레그가 있으면 스냅샷 값이 그대로 관측에 담긴다`() {
        val obs = LegObservations.of(koreaBase, foreignBase)

        assertThat(obs.korea).isEqualTo(KoreaLegObservation(BigDecimal("1234.5678")))
        assertThat(obs.foreign).isEqualTo(
            ForeignLegObservation(
                leverage = 10,
                marginType = ForeignPerpMarginType.ISOLATED,
                liquidationPrice = BigDecimal("41000.12"),
                markPrice = BigDecimal("65000.5"),
                isolatedMargin = BigDecimal("321.987"),
                maintMargin = BigDecimal("12.25"),
                entryCommissionUsdt = BigDecimal("2.5"),
                fundingUsdt = BigDecimal("-0.75"),
            ),
        )
    }

    @Test
    fun `스냅샷에 없는 값은 0 이 아니라 null 로 남는다`() {
        val obs = LegObservations.of(
            koreaBase.copy(entryFeeKrw = null),
            foreignBase.copy(entryCommissionUsdt = null, fundingUsdt = null, positionRisk = null, symbolConfig = null),
        )

        assertThat(obs.korea).isEqualTo(KoreaLegObservation(null))
        assertThat(obs.foreign).isEqualTo(ForeignLegObservation(null, null, null, null, null, null, null, null))
    }

    @Test
    fun `청산가만 없고 위험 지표가 있으면 청산가만 null 이다`() {
        val foreign = LegObservations.of(koreaBase, foreignBase.copy(positionRisk = risk(liquidationPrice = null))).foreign!!

        assertThat(foreign.liquidationPrice).isNull()
        assertThat(foreign.markPrice).isEqualByComparingTo("65000.5")
        assertThat(foreign.isolatedMargin).isEqualByComparingTo("321.987")
        assertThat(foreign.maintMargin).isEqualByComparingTo("12.25")
    }

    @Test
    fun `symbolConfig 와 positionRisk 는 서로 독립적으로 비어 있을 수 있다`() {
        val noConfig = LegObservations.of(koreaBase, foreignBase.copy(symbolConfig = null)).foreign!!
        assertThat(noConfig.leverage).isNull()
        assertThat(noConfig.marginType).isNull()
        assertThat(noConfig.markPrice).isNotNull()

        val noRisk = LegObservations.of(koreaBase, foreignBase.copy(positionRisk = null)).foreign!!
        assertThat(noRisk.markPrice).isNull()
        assertThat(noRisk.isolatedMargin).isNull()
        assertThat(noRisk.maintMargin).isNull()
        assertThat(noRisk.liquidationPrice).isNull()
        assertThat(noRisk.leverage).isEqualTo(10)
    }

    @Test
    fun `수동 환경변수 포지션이면 바이낸스 레그는 없고 빗썸 레그는 남는다`() {
        val obs = LegObservations.of(koreaBase, foreignBase.copy(positionSource = ForeignPerpPositionSource.MANUAL_ENV))

        assertThat(obs.foreign).isNull()
        assertThat(obs.korea).isEqualTo(KoreaLegObservation(BigDecimal("1234.5678")))
    }

    @Test
    fun `바이낸스 수량이 0 이면 scale 과 무관하게 바이낸스 레그가 없다`() {
        assertThat(LegObservations.of(koreaBase, foreignBase.copy(signedQuantity = BigDecimal("0"))).foreign).isNull()
        assertThat(LegObservations.of(koreaBase, foreignBase.copy(signedQuantity = BigDecimal("0.00000000"))).foreign).isNull()
        assertThat(LegObservations.of(koreaBase, foreignBase.copy(signedQuantity = BigDecimal("-0.000"))).foreign).isNull()
    }

    @Test
    fun `빗썸 수량이 0 이면 scale 과 무관하게 빗썸 레그가 없다`() {
        assertThat(LegObservations.of(koreaBase.copy(quantity = BigDecimal("0")), foreignBase).korea).isNull()
        assertThat(LegObservations.of(koreaBase.copy(quantity = BigDecimal("0.00000000")), foreignBase).korea).isNull()
        assertThat(LegObservations.of(koreaBase.copy(quantity = BigDecimal("0")), foreignBase).foreign).isNotNull()
    }

    @Test
    fun `두 레그 모두 수량이 0 이면 NONE 이다`() {
        val obs = LegObservations.of(koreaBase.copy(quantity = BigDecimal("0.0")), foreignBase.copy(signedQuantity = BigDecimal("0.0")))

        assertThat(obs).isEqualTo(LegObservations.NONE)
        assertThat(LegObservations.NONE.korea).isNull()
        assertThat(LegObservations.NONE.foreign).isNull()
    }

    @Test
    fun `toString 은 값을 노출하지 않는 고정 문자열이다`() {
        val obs = LegObservations.of(koreaBase, foreignBase)

        assertThat(obs.toString()).isEqualTo("LegObservations")
        assertThat(obs.korea.toString()).isEqualTo("KoreaLegObservation")
        assertThat(obs.foreign.toString()).isEqualTo("ForeignLegObservation")
        assertThat(LegObservations.NONE.toString()).isEqualTo("LegObservations")
    }

    private fun emptyRound(source: ForeignPerpPositionSource, legObservations: LegObservations? = null): PositionHistoryRound {
        val legs = PositionLegs(KoreaLeg.EMPTY, ForeignLeg.FLAT)
        val market = MarketQuote(
            listOf(PriceLevel(BigDecimal("100000000"), BigDecimal("1.0"))),
            listOf(PriceLevel(BigDecimal("70000"), BigDecimal("1.0"))),
            BigDecimal("1300"),
        )
        return if (legObservations == null) {
            PositionHistoryRound(legs, source, null, market, at)
        } else {
            PositionHistoryRound(legs, source, null, market, at, legObservations)
        }
    }

    @Test
    fun `PositionHistoryRound 의 기본 레그 관측은 NONE 이다`() {
        val round = emptyRound(ForeignPerpPositionSource.EXCHANGE_API)

        assertThat(round.legObservations).isSameAs(LegObservations.NONE)
    }

    @Test
    fun `MANUAL_ENV 회차에 바이낸스 레그가 있으면 거부한다`() {
        val withForeign = LegObservations.of(koreaBase, foreignBase)

        assertThatThrownBy { emptyRound(ForeignPerpPositionSource.MANUAL_ENV, withForeign) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `MANUAL_ENV 는 바이낸스 레그 없이, 거래소 API 는 레그와 함께 만들어진다`() {
        val manual = LegObservations.of(koreaBase, foreignBase.copy(positionSource = ForeignPerpPositionSource.MANUAL_ENV))
        assertThat(manual.foreign).isNull()
        assertThat(emptyRound(ForeignPerpPositionSource.MANUAL_ENV, manual).legObservations).isSameAs(manual)

        val api = LegObservations.of(koreaBase, foreignBase)
        assertThat(api.foreign).isNotNull()
        assertThat(emptyRound(ForeignPerpPositionSource.EXCHANGE_API, api).legObservations).isSameAs(api)
    }
}
