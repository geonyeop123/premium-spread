package io.premiumspread.domain.notification

import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.ticker.Exchange
import java.math.BigDecimal

class NotificationSubscriptionCommand private constructor() {

    data class Create(
        val memberId: Long,
        val pair: MarketPair,
        val direction: ThresholdDirection,
        val threshold: BigDecimal,
    )

    data class Update(
        val id: Long,
        val memberId: Long,
        val status: SubscriptionStatus?,
        val direction: ThresholdDirection?,
        val threshold: BigDecimal?,
        val koreaExchange: Exchange? = null,
        val foreignExchange: Exchange? = null,
    ) {
        init {
            require((koreaExchange == null) == (foreignExchange == null)) {
                "koreaExchange and foreignExchange must be changed together."
            }
        }
    }
}
