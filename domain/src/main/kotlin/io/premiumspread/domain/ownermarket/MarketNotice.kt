package io.premiumspread.domain.ownermarket

import io.premiumspread.domain.accountpnl.AccountPnlLatest
import io.premiumspread.domain.exchangerate.ExchangeRateSnapshot
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.owneralert.OwnerAlertKind
import io.premiumspread.domain.premium.PremiumAggregationSnapshot
import io.premiumspread.domain.premium.PremiumSnapshot
import io.premiumspread.domain.ticker.Currency
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

enum class MarketDirection { UP, DOWN }

enum class ExtremeWindow(val duration: Duration) {
    ONE_HOUR(Duration.ofHours(1)),
    ONE_DAY(Duration.ofHours(24)),
}

enum class ThresholdLine { UPPER, LOWER }

/** 이번 회차에 보낼 시장 알림. [kind] 가 라우팅 종류. */
sealed interface MarketNotice {
    val pair: MarketPair
    val at: Instant
    val kind: OwnerAlertKind

    /** reference = 창 안 분봉 종가 저점(UP)·고점(DOWN). delta = current - reference (UP 양수, DOWN 음수). */
    data class Swing(
        override val pair: MarketPair,
        override val at: Instant,
        val direction: MarketDirection,
        val window: Duration,
        val reference: BigDecimal,
        val current: BigDecimal,
        val currentObservedAt: Instant,
        val delta: BigDecimal,
    ) : MarketNotice {
        override val kind: OwnerAlertKind get() = OwnerAlertKind.PREMIUM_SWING
    }

    /** threshold = 넘은 기준선 값. */
    data class ThresholdCrossed(
        override val pair: MarketPair,
        override val at: Instant,
        val line: ThresholdLine,
        val threshold: BigDecimal,
        val hysteresis: BigDecimal,
        val current: BigDecimal,
        val currentObservedAt: Instant,
    ) : MarketNotice {
        override val kind: OwnerAlertKind get() = OwnerAlertKind.PREMIUM_THRESHOLD_CROSSED
    }

    /** previous = 창의 직전 고점(UP)·저점(DOWN). */
    data class NewExtreme(
        override val pair: MarketPair,
        override val at: Instant,
        val window: ExtremeWindow,
        val direction: MarketDirection,
        val previous: BigDecimal,
        val current: BigDecimal,
        val currentObservedAt: Instant,
    ) : MarketNotice {
        override val kind: OwnerAlertKind get() = OwnerAlertKind.PREMIUM_NEW_EXTREME
    }

    /**
     * date = 대상일(전일). day null = 전일 집계 없음, fx null = 현재 환율 없음.
     * fxBase·fxQuote = 환율 통화쌍 표기 재료 - fx 가 null 이어도 라벨을 낸다.
     * box = 오늘(KST) 박스(null = 박스 없음), currentRate = 요약 회차의 1초 현재 김프(null = 모름),
     * openedAt = 열린 포지션 에피소드 시작 시각(null = 모름, #162 design C7~C9).
     */
    data class DailySummary(
        override val pair: MarketPair,
        override val at: Instant,
        val date: LocalDate,
        val day: PremiumAggregationSnapshot?,
        val fxBase: Currency,
        val fxQuote: Currency,
        val fx: ExchangeRateSnapshot?,
        val pnl: SummaryPnl,
        val box: PremiumBox? = null,
        val currentRate: BigDecimal? = null,
        val openedAt: Instant? = null,
    ) : MarketNotice {
        override val kind: OwnerAlertKind get() = OwnerAlertKind.DAILY_SUMMARY
    }

    /**
     * 매시 정각 박스 정시 보고(#185). [hour] = 보고 정시(zone 기준 floorHour(at)), [box] null = 박스 없음,
     * [currentRate] null = 현재 김프 모름, [lastHour] null = 직전 1시간 집계 부족, [openedAt] null = 열린 에피소드 모름.
     */
    data class BoxHourly(
        override val pair: MarketPair,
        override val at: Instant,
        val hour: Instant,
        val box: PremiumBox?,
        val currentRate: BigDecimal?,
        val lastHour: HourBar?,
        val pnl: SummaryPnl,
        val openedAt: Instant?,
    ) : MarketNotice {
        override val kind: OwnerAlertKind get() = OwnerAlertKind.BOX_HOURLY
    }

    /** 박스 진입 신호(#161). [close] = 판정한 직전 완성 분봉 종가, [barAt] = 그 분봉 시각, [current] = 1초 현재값(표시용). */
    data class BoxEntry(
        override val pair: MarketPair,
        override val at: Instant,
        val box: PremiumBox,
        val close: BigDecimal,
        val barAt: Instant,
        val leverage: BigDecimal,
        val current: PremiumSnapshot? = null,
        val transfer: BoxTransferPlan = BoxTransferPlan.Unavailable,
    ) : MarketNotice {
        override val kind: OwnerAlertKind get() = OwnerAlertKind.BOX_ENTRY
    }

    /** 박스 정리 신호. [pnl] = 보유 중 최신 관측. */
    data class BoxExit(
        override val pair: MarketPair,
        override val at: Instant,
        val box: PremiumBox,
        val close: BigDecimal,
        val barAt: Instant,
        val pnl: AccountPnlLatest,
        val current: PremiumSnapshot? = null,
    ) : MarketNotice {
        override val kind: OwnerAlertKind get() = OwnerAlertKind.BOX_EXIT
    }

    /** 박스 진입선 근접 신호. [margin] = 진입선 위 근접 폭(%p). */
    data class BoxApproach(
        override val pair: MarketPair,
        override val at: Instant,
        val box: PremiumBox,
        val close: BigDecimal,
        val barAt: Instant,
        val margin: BigDecimal,
        val current: PremiumSnapshot? = null,
    ) : MarketNotice {
        override val kind: OwnerAlertKind get() = OwnerAlertKind.BOX_APPROACH
    }

    /**
     * 30일 박스 밖 극단(#162). [close] = 판정한 직전 완성 분봉 종가, [cooldown] = 같은 방향 재알림 간격(본문 안내용),
     * [current] = 1초 현재값(표시용).
     */
    data class BoxExtreme(
        override val pair: MarketPair,
        override val at: Instant,
        val box: PremiumBox,
        val direction: MarketDirection,
        val close: BigDecimal,
        val barAt: Instant,
        val cooldown: Duration,
        val current: PremiumSnapshot? = null,
    ) : MarketNotice {
        override val kind: OwnerAlertKind get() = OwnerAlertKind.PREMIUM_BOX_EXTREME

        /** 넘은 기준값 — UP 은 30일 최고, DOWN 은 30일 최저(그날 저장값). */
        val reference: BigDecimal get() = if (direction == MarketDirection.UP) box.high else box.low
    }
}

/** 요약의 실계정 줄. */
sealed interface SummaryPnl {
    /** 금액은 실계정 값이므로 toString 에 넣지 않는다. */
    data class Value(val netPercent: BigDecimal, val netKrw: BigDecimal, val calculatedAt: Instant) : SummaryPnl {
        override fun toString(): String = "Value(calculatedAt=$calculatedAt)"
    }

    data class NoPosition(val calculatedAt: Instant) : SummaryPnl

    /** 모니터 꺼짐·기록 없음·오래됨. */
    data object Unavailable : SummaryPnl
}

/** 정책 결과. next = 쓸 상태(빈 목록 = 쓰지 않음). */
data class MarketDecision(val next: List<MarketAlertState>, val notices: List<MarketNotice>) {
    companion object {
        val NONE: MarketDecision = MarketDecision(emptyList(), emptyList())
    }
}
