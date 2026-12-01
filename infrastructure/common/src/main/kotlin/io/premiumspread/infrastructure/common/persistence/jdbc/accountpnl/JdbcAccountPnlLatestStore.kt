package io.premiumspread.infrastructure.common.persistence.jdbc.accountpnl

import io.premiumspread.domain.accountpnl.AccountCash
import io.premiumspread.domain.accountpnl.AccountPnlLatest
import io.premiumspread.domain.accountpnl.AccountPnlLatestStore
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.Timestamp
import java.time.Clock

/**
 * 실계정 최신 순수익률·현금 단일 행(account_pnl_latest, id = 1) upsert (owner-market-alerts design §6.2, #160 E8).
 * 기존 행보다 이른 calculated_at 기록은 어떤 열도 바꾸지 않는다(한 문장 안에서 원자적). 금액은 로그에 남기지 않는다.
 */
@Repository
class JdbcAccountPnlLatestStore(private val jdbcTemplate: JdbcTemplate, private val clock: Clock) : AccountPnlLatestStore {

    override fun record(latest: AccountPnlLatest) {
        jdbcTemplate.update(
            RECORD_SQL,
            latest.position,
            latest.netPercent,
            latest.netKrw,
            latest.cash.bithumbKrwBalance,
            latest.cash.binanceAvailableUsdt,
            latest.cash.bithumbUsdtPriceKrw,
            Timestamp.from(latest.calculatedAt),
            Timestamp.from(clock.instant()),
        )
    }

    override fun find(): AccountPnlLatest? =
        jdbcTemplate.query(
            "SELECT has_position, net_percent, net_krw, bithumb_krw_balance, binance_available_usdt, " +
                "bithumb_usdt_price_krw, calculated_at FROM account_pnl_latest WHERE id = 1",
        ) { rs, _ ->
            AccountPnlLatest(
                position = rs.getBoolean("has_position"),
                netPercent = rs.getBigDecimal("net_percent"),
                netKrw = rs.getBigDecimal("net_krw"),
                calculatedAt = rs.getTimestamp("calculated_at").toInstant(),
                cash = AccountCash(
                    bithumbKrwBalance = rs.getBigDecimal("bithumb_krw_balance"),
                    binanceAvailableUsdt = rs.getBigDecimal("binance_available_usdt"),
                    bithumbUsdtPriceKrw = rs.getBigDecimal("bithumb_usdt_price_krw"),
                ),
            )
        }.firstOrNull()

    private companion object {
        /**
         * 대입 순서가 의미를 가진다 — calculated_at 을 마지막에 대입해야 앞 열의 IF 가 갱신 전 calculated_at 과 비교한다.
         * has_position·net_* 가 같은 조건으로 함께 움직이므로 ck_account_pnl_latest_values 는 깨지지 않는다.
         */
        const val RECORD_SQL = """
            INSERT INTO account_pnl_latest (id, has_position, net_percent, net_krw, bithumb_krw_balance,
                                            binance_available_usdt, bithumb_usdt_price_krw, calculated_at, updated_at)
            VALUES (1, ?, ?, ?, ?, ?, ?, ?, ?) AS new
            ON DUPLICATE KEY UPDATE
                has_position           = IF(new.calculated_at >= account_pnl_latest.calculated_at, new.has_position, account_pnl_latest.has_position),
                net_percent            = IF(new.calculated_at >= account_pnl_latest.calculated_at, new.net_percent, account_pnl_latest.net_percent),
                net_krw                = IF(new.calculated_at >= account_pnl_latest.calculated_at, new.net_krw, account_pnl_latest.net_krw),
                bithumb_krw_balance    = IF(new.calculated_at >= account_pnl_latest.calculated_at, new.bithumb_krw_balance, account_pnl_latest.bithumb_krw_balance),
                binance_available_usdt = IF(new.calculated_at >= account_pnl_latest.calculated_at, new.binance_available_usdt, account_pnl_latest.binance_available_usdt),
                bithumb_usdt_price_krw = IF(new.calculated_at >= account_pnl_latest.calculated_at, new.bithumb_usdt_price_krw, account_pnl_latest.bithumb_usdt_price_krw),
                updated_at             = IF(new.calculated_at >= account_pnl_latest.calculated_at, new.updated_at, account_pnl_latest.updated_at),
                calculated_at          = IF(new.calculated_at >= account_pnl_latest.calculated_at, new.calculated_at, account_pnl_latest.calculated_at)
        """
    }
}
