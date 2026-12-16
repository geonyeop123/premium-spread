package io.premiumspread.infrastructure.batch.exchange.bithumb

import com.fasterxml.jackson.databind.JsonNode
import io.premiumspread.domain.accountpnl.AccountReadException
import io.premiumspread.domain.accountpnl.AccountReadFailureCategory
import io.premiumspread.domain.accountpnl.KoreaSpotAccountReadPort
import io.premiumspread.domain.accountpnl.KoreaSpotAccountSnapshot
import io.premiumspread.domain.accountpnl.PriceLevel
import io.premiumspread.infrastructure.batch.exchange.AccountBalanceLog
import io.premiumspread.infrastructure.batch.exchange.BalanceItem
import io.premiumspread.infrastructure.batch.exchange.BalanceUnavailableReason
import org.springframework.web.reactive.function.client.WebClient
import java.math.BigDecimal
import java.math.MathContext
import java.time.Clock
import java.time.Duration
import java.time.Instant

/** 빗썸 read-only 계정 조회. 모든 호출은 GET 이며 실패는 [AccountReadException] 으로만 던진다. */
class BithumbPrivateAccountAdapter(
    webClient: WebClient,
    accessKey: String,
    secretKey: String,
    clock: Clock,
    timeout: Duration = Duration.ofSeconds(5),
) : KoreaSpotAccountReadPort {
    private val client = BithumbPrivateReadClient(webClient, accessKey, secretKey, clock, timeout)

    @Volatile
    private var feeCache: FeeCache? = null

    /**
     * 호가는 마지막에 조회한다 — 주문 이력 탐색(최대 10 페이지)이 길어져도 판정 호가 관측 시각이 바이낸스 호가와
     * 벌어지지 않게 한다(시세 신선도 skew 5초). 수수료 미발견(null)도 같은 보유·새 체결 없음이면 캐시를 쓴다.
     */
    @Synchronized
    override fun read(): KoreaSpotAccountSnapshot {
        val account = readAccount()
        val askFeeRate = readSellFeeRate()
        val prices = readPrices()
        val firstOrderPage = if (account.quantity.signum() > 0) readOrderPage(1) else null
        val entryFee = firstOrderPage?.let { readEntryFee(account.quantity, account.averageBuyPrice, it) }
        val orderbook = readOrderbook()
        return KoreaSpotAccountSnapshot(
            quantity = account.quantity,
            averageBuyPrice = account.averageBuyPrice,
            averageBuyPriceModified = account.modified,
            entryFeeKrw = entryFee,
            sellFeeRate = firstOrderPage?.let { effectiveFeeRate(it) } ?: askFeeRate,
            bidLevels = orderbook.first,
            lastPrice = prices.btc,
            krwBalance = account.krwBalance,
            usdtLastPriceKrw = prices.usdt,
            bidObservedAt = orderbook.second,
        )
    }

    private data class Account(
        val quantity: BigDecimal,
        val averageBuyPrice: BigDecimal,
        val modified: Boolean,
        val krwBalance: BigDecimal?,
    ) {
        override fun toString(): String = "Account"
    }

    private data class Prices(val btc: BigDecimal, val usdt: BigDecimal?) {
        override fun toString(): String = "Prices"
    }

    private data class FeeCache(
        val quantity: BigDecimal,
        val averageBuyPrice: BigDecimal,
        val newestOrderId: String?,
        val fee: BigDecimal?,
    )

    private fun readAccount(): Account {
        val root = client.get("/v1/accounts", null, signed = true)
        val rows = root.requireArray("accounts")
        val krwBalance = readKrwBalance(rows)
        val row = rows.firstOrNull { it.path("currency").asText() == "BTC" && it.path("unit_currency").asText() == "KRW" }
            ?: return Account(BigDecimal.ZERO, BigDecimal.ZERO, false, krwBalance)
        val balance = row.dec("balance")
        val locked = row.dec("locked")
        val avg = row.dec("avg_buy_price")
        if (balance.signum() < 0 || locked.signum() < 0 || avg.signum() < 0) unexpected("account value is negative")
        if (balance.add(locked).signum() > 0 && avg.signum() == 0) unexpected("average buy price is zero for a held position")
        return Account(balance.add(locked), avg, row.path("avg_buy_price_modified").asBoolean(false), krwBalance)
    }

    private fun readOrderbook(): Pair<List<PriceLevel>, Instant> {
        val root = client.get("/v1/orderbook", "markets=KRW-BTC", signed = false)
        val book = root.requireArray("orderbook").firstOrNull() ?: unexpected("orderbook is empty")
        val units = (book.get("orderbook_units") ?: unexpected("orderbook_units is missing")).requireArray("orderbook_units")
        // bid_size 가 정확히 0 인 단계는 ask 만 있는 한쪽 행이므로 bid 레벨이 아니다.
        val levels = units.mapNotNull {
            val size = it.dec("bid_size")
            if (size.signum() == 0) return@mapNotNull null
            val price = it.dec("bid_price")
            if (price.signum() <= 0 || size.signum() < 0) unexpected("orderbook level is not positive")
            PriceLevel(price, size)
        }.sortedByDescending { it.price }
        if (levels.isEmpty()) unexpected("orderbook has no bid levels")
        val timestamp = book.get("timestamp")?.takeIf { it.isNumber }?.asLong() ?: unexpected("orderbook timestamp is missing")
        return levels to Instant.ofEpochMilli(timestamp)
    }

    /** KRW 행 해석은 예외를 던지지 않는다. 행이 없으면 0, 값이 이상하면 null 과 사유 로그. */
    private fun readKrwBalance(rows: JsonNode): BigDecimal? {
        val row = rows.firstOrNull { it.path("currency").asText() == "KRW" } ?: return BigDecimal.ZERO
        val balance = row.get("balance")?.let(::lenientDecimal)
        val reason = when {
            balance == null -> BalanceUnavailableReason.NOT_NUMBER
            balance.signum() < 0 -> BalanceUnavailableReason.NEGATIVE
            else -> null
        }
        if (reason != null) AccountBalanceLog.unavailable(BalanceItem.BITHUMB_KRW, reason)
        return if (reason == null) balance else null
    }

    private fun readPrices(): Prices {
        val root = try {
            client.get("/v1/ticker", TICKER_QUERY, signed = false)
        } catch (e: AccountReadException) {
            if (e.category != AccountReadFailureCategory.UNEXPECTED || AccountBalanceLog.isCancelledOrInterrupted(e)) throw e
            AccountBalanceLog.unavailable(
                BalanceItem.BITHUMB_USDT_PRICE,
                BalanceUnavailableReason.TICKER_FALLBACK,
                AccountReadFailureCategory.UNEXPECTED,
                AccountBalanceLog.rootErrorClass(e),
            )
            return Prices(btcPrice(client.get("/v1/ticker", TICKER_FALLBACK_QUERY, signed = false)), null)
        }
        return Prices(btcPrice(root), usdtPrice(root))
    }

    private fun btcPrice(root: JsonNode): BigDecimal {
        val row = root.requireArray("ticker").firstOrNull { it.path("market").asText() == "KRW-BTC" }
            ?: unexpected("ticker has no KRW-BTC row")
        val price = row.dec("trade_price")
        if (price.signum() <= 0) unexpected("last price is not positive")
        return price
    }

    private fun usdtPrice(root: JsonNode): BigDecimal? {
        val row = root.firstOrNull { it.path("market").asText() == "KRW-USDT" }
        val price = row?.get("trade_price")?.let(::lenientDecimal)
        val reason = when {
            row == null -> BalanceUnavailableReason.MISSING
            price == null -> BalanceUnavailableReason.NOT_NUMBER
            price.signum() <= 0 -> BalanceUnavailableReason.NOT_POSITIVE
            else -> null
        }
        if (reason != null) AccountBalanceLog.unavailable(BalanceItem.BITHUMB_USDT_PRICE, reason)
        return if (reason == null) price else null
    }

    private fun lenientDecimal(node: JsonNode): BigDecimal? = try {
        when {
            node.isNumber -> node.decimalValue()
            node.isTextual -> BigDecimal(node.asText())
            else -> null
        }
    } catch (e: NumberFormatException) {
        null
    }

    private fun readSellFeeRate(): BigDecimal {
        val fee = client.get("/v1/orders/chance", "market=KRW-BTC", signed = true).dec("ask_fee")
        if (fee.signum() < 0) unexpected("ask fee is negative")
        return fee
    }

    /**
     * 가장 최근 체결 주문(매수·매도 무관)의 실효 요율 `paid_fee ÷ executed_funds` (#142).
     * `orders/chance` 의 `ask_fee` 는 쿠폰·할인 전 기본 요율이라 정리 예상 수수료를 과대 추정한다.
     * 체결 주문이 없거나 그 주문의 `executed_funds` 가 없거나 0 이면 null — 호출자가 `ask_fee` 로 대체한다.
     */
    private fun effectiveFeeRate(firstPage: List<OrderRow>): BigDecimal? {
        val latest = firstPage.firstOrNull { it.executedVolume.signum() > 0 } ?: return null
        val funds = latest.executedFunds?.takeIf { it.signum() > 0 } ?: return null
        return latest.paidFee.divide(funds, MathContext.DECIMAL64)
    }

    private fun readEntryFee(quantity: BigDecimal, averageBuyPrice: BigDecimal, firstPage: List<OrderRow>): BigDecimal? {
        val newest = firstPage.firstOrNull { it.qualifies() }?.id
        val cached = feeCache
        if (cached != null && cached.quantity.compareTo(quantity) == 0 &&
            cached.averageBuyPrice.compareTo(averageBuyPrice) == 0 && cached.newestOrderId == newest
        ) {
            return cached.fee
        }
        val fee = walkHistory(quantity, firstPage)
        feeCache = FeeCache(quantity, averageBuyPrice, newest, fee)
        return fee
    }

    private fun walkHistory(quantity: BigDecimal, firstPage: List<OrderRow>): BigDecimal? {
        var accumulated = BigDecimal.ZERO
        var fee = BigDecimal.ZERO
        var page = 1
        var rows = firstPage
        while (true) {
            for (order in rows) {
                if (!order.qualifies()) continue
                accumulated = accumulated.add(order.executedVolume)
                fee = fee.add(order.paidFee)
                val cmp = accumulated.compareTo(quantity)
                if (cmp == 0) return fee
                if (cmp > 0) return null
            }
            if (rows.size < ORDER_PAGE_SIZE || page >= MAX_ORDER_PAGES) return null
            page += 1
            rows = readOrderPage(page)
        }
    }

    private data class OrderRow(
        val id: String,
        val side: String,
        val executedVolume: BigDecimal,
        val paidFee: BigDecimal,
        /** 응답에 없으면 null. 실효 요율에만 쓴다. */
        val executedFunds: BigDecimal?,
    ) {
        fun qualifies() = side == "bid" && executedVolume.signum() > 0
    }

    private fun readOrderPage(page: Int): List<OrderRow> {
        val query = "market=KRW-BTC&states[]=done&states[]=cancel&order_by=desc&limit=$ORDER_PAGE_SIZE&page=$page"
        val root = client.get("/v1/orders", query, signed = true)
        return root.requireArray("orders").map {
            val executed = it.dec("executed_volume")
            val paid = it.dec("paid_fee")
            val funds = if (it.hasNonNull("executed_funds")) it.dec("executed_funds") else null
            if (executed.signum() < 0 || paid.signum() < 0 || (funds != null && funds.signum() < 0)) {
                unexpected("order value is negative")
            }
            OrderRow(
                it.path("uuid").asText().ifEmpty { unexpected("order id is missing") },
                it.path("side").asText(),
                executed,
                paid,
                funds,
            )
        }
    }

    private fun unexpected(message: String): Nothing = bithumbUnexpected(message)

    private companion object {
        const val ORDER_PAGE_SIZE = 100
        const val TICKER_QUERY = "markets=KRW-BTC,KRW-USDT"
        const val TICKER_FALLBACK_QUERY = "markets=KRW-BTC"
        const val MAX_ORDER_PAGES = 10
    }
}
