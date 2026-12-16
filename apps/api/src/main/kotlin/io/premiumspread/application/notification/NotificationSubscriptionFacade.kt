package io.premiumspread.application.notification

import io.premiumspread.application.common.ApplicationError
import io.premiumspread.application.common.ApplicationException
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.notification.NotificationSubscription
import io.premiumspread.domain.notification.NotificationSubscriptionCommand
import io.premiumspread.domain.notification.NotificationSubscriptionNotFoundException
import io.premiumspread.domain.notification.NotificationSubscriptionService
import io.premiumspread.domain.notification.SubscriptionStatus
import io.premiumspread.domain.notification.ThresholdDirection
import io.premiumspread.domain.ticker.Exchange
import io.premiumspread.domain.ticker.Symbol
import org.springframework.stereotype.Service
import java.time.Clock

/**
 * 사용자 입력을 해석하는 단계(enum·symbol·MarketPair)의 [IllegalArgumentException] 만 `DOMAIN_ERROR` 로 바꾼다.
 * service 안에서 난 [IllegalArgumentException] 은 domain 불변식 위반이므로 변환하지 않는다.
 */
@Service
class NotificationSubscriptionFacade(private val service: NotificationSubscriptionService, private val clock: Clock) {
    fun create(criteria: NotificationSubscriptionCriteria.Create): NotificationSubscriptionResult.Detail {
        val pair = parseInput {
            MarketPair(
                Symbol(criteria.symbol),
                enumValueOf<Exchange>(criteria.koreaExchange),
                enumValueOf<Exchange>(criteria.foreignExchange),
            )
        }
        val direction = parseInput { enumValueOf<ThresholdDirection>(criteria.direction) }
        return toDetail(
            service.create(
                NotificationSubscriptionCommand.Create(
                    memberId = criteria.memberId,
                    pair = pair,
                    direction = direction,
                    threshold = criteria.threshold,
                ),
            ),
        )
    }

    fun find(criteria: NotificationSubscriptionCriteria.Find): NotificationSubscriptionResult.Detail {
        val subscription = service.findByIdAndMemberId(criteria.id, criteria.memberId)
            ?: throw ApplicationException(ApplicationError.NOTIFICATION_SUBSCRIPTION_NOT_FOUND)
        return toDetail(subscription)
    }

    fun findAll(criteria: NotificationSubscriptionCriteria.FindAll): NotificationSubscriptionResult.Details =
        NotificationSubscriptionResult.Details(
            service.findAllByMemberId(criteria.memberId).map(::toDetail),
        )

    fun update(criteria: NotificationSubscriptionCriteria.Update): NotificationSubscriptionResult.Detail {
        if ((criteria.koreaExchange == null) != (criteria.foreignExchange == null)) {
            throw ApplicationException(ApplicationError.DOMAIN_ERROR)
        }
        val status = criteria.status?.let { parseInput { enumValueOf<SubscriptionStatus>(it) } }
        val direction = criteria.direction?.let { parseInput { enumValueOf<ThresholdDirection>(it) } }
        val pair = if (criteria.koreaExchange != null && criteria.foreignExchange != null) {
            val current = service.findByIdAndMemberId(criteria.id, criteria.memberId)
                ?: throw ApplicationException(ApplicationError.NOTIFICATION_SUBSCRIPTION_NOT_FOUND)
            // 저장된 symbol 은 사용자 입력이 아니다 — 손상돼 있으면 불변식 위반 그대로 드러낸다.
            val symbol = Symbol(current.symbol)
            parseInput {
                MarketPair(
                    symbol,
                    enumValueOf<Exchange>(criteria.koreaExchange),
                    enumValueOf<Exchange>(criteria.foreignExchange),
                )
            }
        } else {
            null
        }
        return translateNotFound {
            toDetail(
                service.update(
                    NotificationSubscriptionCommand.Update(
                        id = criteria.id,
                        memberId = criteria.memberId,
                        status = status,
                        direction = direction,
                        threshold = criteria.threshold,
                        koreaExchange = pair?.koreaExchange,
                        foreignExchange = pair?.foreignExchange,
                    ),
                ),
            )
        }
    }

    fun delete(criteria: NotificationSubscriptionCriteria.Delete) {
        translateNotFound { service.delete(criteria.id, criteria.memberId, clock.instant()) }
    }

    private inline fun <T> parseInput(block: () -> T): T =
        try {
            block()
        } catch (ex: IllegalArgumentException) {
            throw ApplicationException(ApplicationError.DOMAIN_ERROR, ex)
        }

    private inline fun <T> translateNotFound(block: () -> T): T =
        try {
            block()
        } catch (ex: NotificationSubscriptionNotFoundException) {
            throw ApplicationException(ApplicationError.NOTIFICATION_SUBSCRIPTION_NOT_FOUND, ex)
        }

    private fun toDetail(entity: NotificationSubscription): NotificationSubscriptionResult.Detail =
        NotificationSubscriptionResult.Detail(
            id = entity.id,
            symbol = entity.symbol,
            direction = entity.direction.name,
            threshold = entity.threshold,
            status = entity.status.name,
            koreaExchange = entity.marketPair.koreaExchange.name,
            foreignExchange = entity.marketPair.foreignExchange.name,
        )
}
