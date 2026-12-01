package io.premiumspread.domain.accountpnl

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant

/**
 * PnL 모니터의 최신 관측 한 건 (account_pnl_latest). [position] false = 포지션 없음(금액 null).
 * [cash] 는 같은 관측의 현금 잔고(포지션 유무와 무관). 금액은 실계정 값이므로 toString 에 넣지 않는다.
 */
data class AccountPnlLatest(
    val position: Boolean,
    val netPercent: BigDecimal?,
    val netKrw: BigDecimal?,
    val calculatedAt: Instant,
    val cash: AccountCash = AccountCash.NONE,
) {
    init {
        require(position == (netPercent != null) && position == (netKrw != null)) {
            "net values must be present exactly when a position exists."
        }
    }

    override fun toString(): String = "AccountPnlLatest(position=$position, calculatedAt=$calculatedAt)"

    companion object {
        /** netPercent = pnl.netPercent 그대로, netKrw = pnl.netKrw 의 scale 0 HALF_UP, calculatedAt = pnl.calculatedAt. */
        fun computed(pnl: AccountNetPnl): AccountPnlLatest =
            AccountPnlLatest(
                true,
                pnl.netPercent,
                pnl.netKrw.setScale(0, RoundingMode.HALF_UP),
                pnl.calculatedAt,
                AccountCash.of(pnl.position.korea, pnl.position.foreign),
            )

        fun noPosition(calculatedAt: Instant, cash: AccountCash = AccountCash.NONE): AccountPnlLatest =
            AccountPnlLatest(false, null, null, calculatedAt, cash)
    }
}

/** 실계정 최신 순수익률 read model. PnL 모니터가 쓰고 시장 일일 요약이 읽는다. */
interface AccountPnlLatestStore {
    /** 단일 행 upsert. [AccountPnlLatest.calculatedAt] 이 저장된 행과 같거나 늦을 때만 갱신하고, 더 이른 기록은 행을 바꾸지 않는다. */
    fun record(latest: AccountPnlLatest)

    /** 행이 없으면 null. */
    fun find(): AccountPnlLatest?
}
