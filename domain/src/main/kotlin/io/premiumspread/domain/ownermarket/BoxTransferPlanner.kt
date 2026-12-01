package io.premiumspread.domain.ownermarket

import io.premiumspread.domain.accountpnl.AccountCash
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/** 박스 진입 전 잔고 균형 이동 계획(#161 design B8). 금액은 실계정 값이므로 toString 에 넣지 않는다. */
sealed interface BoxTransferPlan {
    /** 빗썸 원화 [krw] 를 USDT 로 바꿔 Binance 로 보낸다. 수수료를 뺀 [usdtReceived] 가 도착한다. */
    data class ToBinance(
        val krw: BigDecimal,
        val usdtReceived: BigDecimal,
        val entryKrw: BigDecimal,
        val bithumbKrw: BigDecimal,
        val binanceUsdt: BigDecimal,
    ) : BoxTransferPlan {
        override fun toString(): String = "ToBinance"
    }

    /** Binance USDT [usdt] 를 빗썸으로 보낸다. 수수료를 뺀 만큼 원화로 [krwReceived] 가 늘어난다. */
    data class ToBithumb(
        val usdt: BigDecimal,
        val krwReceived: BigDecimal,
        val entryKrw: BigDecimal,
        val bithumbKrw: BigDecimal,
        val binanceUsdt: BigDecimal,
    ) : BoxTransferPlan {
        override fun toString(): String = "ToBithumb"
    }

    data class NotNeeded(
        val entryKrw: BigDecimal,
        val bithumbKrw: BigDecimal,
        val binanceUsdt: BigDecimal,
    ) : BoxTransferPlan {
        override fun toString(): String = "NotNeeded"
    }

    /** 잔고·가격이 없거나 범위를 벗어났다. */
    data object Unavailable : BoxTransferPlan
}

/** 반올림 전 이동 계산 결과. 항등식 검증과 [BoxTransferPlanner.plan] 이 쓴다. */
internal data class ExactTransfer(
    val toBinance: Boolean,
    /** 보내는 금액 - 원화(ToBinance) 또는 USDT(ToBithumb). */
    val moved: BigDecimal,
    /** 받는 금액(수수료 차감 뒤) - USDT(ToBinance) 또는 원화(ToBithumb). */
    val received: BigDecimal,
    val entryKrw: BigDecimal,
    val krwAfter: BigDecimal,
    val usdtAfter: BigDecimal,
)

/**
 * 박스 진입 전 빗썸 원화·Binance USDT 를 "원화 × F/(K·L) = USDT" 로 맞추는 이동 금액(design B8·B9·B10).
 * 방향은 수수료 전 불균형 d = KRW·r − USDT 의 부호로 정하고, 수수료는 정해진 방향의 받는 쪽에서만 뺀다.
 */
object BoxTransferPlanner {
    private val MC = MathContext.DECIMAL64

    fun plan(
        cash: AccountCash,
        koreaPrice: BigDecimal?,
        foreignPrice: BigDecimal?,
        settings: BoxSignalSettings,
    ): BoxTransferPlan {
        val krw = cash.bithumbKrwBalance
        val usdt = cash.binanceAvailableUsdt
        val price = cash.bithumbUsdtPriceKrw
        if (krw == null || usdt == null || price == null || koreaPrice == null || foreignPrice == null) {
            return BoxTransferPlan.Unavailable
        }
        if (krw.signum() < 0 || usdt.signum() < 0 ||
            koreaPrice.signum() <= 0 || foreignPrice.signum() <= 0 || price.signum() <= 0
        ) {
            return BoxTransferPlan.Unavailable
        }
        val exact = exact(krw, usdt, koreaPrice, foreignPrice, price, settings)
            ?: return BoxTransferPlan.NotNeeded(krw.toKrw(), krw, usdt)
        return if (exact.toBinance) {
            BoxTransferPlan.ToBinance(
                krw = exact.moved.toKrw(),
                usdtReceived = exact.received.toUsdt(),
                entryKrw = exact.entryKrw.toKrw(),
                bithumbKrw = krw,
                binanceUsdt = usdt,
            )
        } else {
            BoxTransferPlan.ToBithumb(
                usdt = exact.moved.toUsdt(),
                krwReceived = exact.received.toKrw(),
                entryKrw = exact.entryKrw.toKrw(),
                bithumbKrw = krw,
                binanceUsdt = usdt,
            )
        }
    }

    /** 입력은 이미 범위 검사를 통과했다. null = 이동 불필요. 결과는 반올림하지 않는다. */
    internal fun exact(
        krw: BigDecimal,
        usdt: BigDecimal,
        koreaPrice: BigDecimal,
        foreignPrice: BigDecimal,
        usdtPriceKrw: BigDecimal,
        settings: BoxSignalSettings,
    ): ExactTransfer? {
        val fee = settings.transferFeeUsdt
        val r = foreignPrice.divide(koreaPrice.multiply(settings.leverage, MC), MC)
        val d = krw.multiply(r, MC).subtract(usdt, MC)
        val result = when {
            d.signum() > 0 -> toBinance(krw, usdt, d, r, usdtPriceKrw, fee)
            d.signum() < 0 -> toBithumb(krw, usdt, d, r, usdtPriceKrw, fee)
            else -> null
        } ?: return null
        val movedKrw = if (result.toBinance) result.moved else result.moved.multiply(usdtPriceKrw, MC)
        val minMoved = result.entryKrw.multiply(BoxSignalSettings.MIN_TRANSFER_RATIO, MC)
        return if (movedKrw < minMoved) null else result
    }

    private fun toBinance(
        krw: BigDecimal,
        usdt: BigDecimal,
        d: BigDecimal,
        r: BigDecimal,
        u: BigDecimal,
        fee: BigDecimal,
    ): ExactTransfer? {
        val x = d.add(fee, MC).divide(BigDecimal.ONE.divide(u, MC).add(r, MC), MC)
        val received = x.divide(u, MC).subtract(fee, MC)
        // 받는 금액이 없거나 가진 원화보다 많이 보내야 하면 권하지 않는다.
        if (received.signum() <= 0 || x > krw) return null
        val entry = krw.subtract(x, MC)
        return ExactTransfer(true, x, received, entry, entry, usdt.add(received, MC))
    }

    private fun toBithumb(
        krw: BigDecimal,
        usdt: BigDecimal,
        d: BigDecimal,
        r: BigDecimal,
        u: BigDecimal,
        fee: BigDecimal,
    ): ExactTransfer? {
        val ur = u.multiply(r, MC)
        val y = d.negate().add(fee.multiply(ur, MC), MC).divide(BigDecimal.ONE.add(ur, MC), MC)
        val receivedUsdt = y.subtract(fee, MC)
        if (receivedUsdt.signum() <= 0 || y > usdt) return null
        val received = receivedUsdt.multiply(u, MC)
        val entry = krw.add(received, MC)
        return ExactTransfer(false, y, received, entry, entry, usdt.subtract(y, MC))
    }

    private fun BigDecimal.toKrw(): BigDecimal = setScale(0, RoundingMode.HALF_UP)

    private fun BigDecimal.toUsdt(): BigDecimal = setScale(2, RoundingMode.HALF_UP)
}
