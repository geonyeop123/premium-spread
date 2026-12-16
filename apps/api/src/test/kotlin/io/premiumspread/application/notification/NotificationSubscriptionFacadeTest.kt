package io.premiumspread.application.notification

import io.mockk.every
import io.mockk.justRun
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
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
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class NotificationSubscriptionFacadeTest {
    private val deletedAt = Instant.parse("2026-07-14T03:00:00Z")
    private val service = mockk<NotificationSubscriptionService>()
    private val facade = NotificationSubscriptionFacade(service, Clock.fixed(deletedAt, ZoneOffset.UTC))

    @Test
    fun `삭제 Criteria와 주입 Clock의 시각을 도메인에 전달한다`() {
        justRun { service.delete(10L, 1L, deletedAt) }

        facade.delete(NotificationSubscriptionCriteria.Delete(10L, 1L))

        verify(exactly = 1) { service.delete(10L, 1L, deletedAt) }
    }

    @Test
    fun `잘못된 enum은 DOMAIN_ERROR Application 오류로 변환한다`() {
        assertApplicationError(ApplicationError.DOMAIN_ERROR) {
            facade.create(create(direction = "WRONG"))
        }
        verify(exactly = 0) { service.create(any()) }
    }

    @Test
    fun `거래소 쌍을 MarketPair로 도메인 command에 전달하고 결과에 보존한다`() {
        val command = slot<NotificationSubscriptionCommand.Create>()
        every { service.create(capture(command)) } returns subscription(Exchange.UPBIT)

        val result = facade.create(create(koreaExchange = "UPBIT"))

        assertThat(command.captured.pair).isEqualTo(MarketPair(Symbol("BTC"), Exchange.UPBIT, Exchange.BINANCE))
        assertThat(result.koreaExchange).isEqualTo("UPBIT")
        assertThat(result.foreignExchange).isEqualTo("BINANCE")
    }

    @Test
    fun `생성 입력의 거래소 지역 위반과 공백 symbol은 service를 부르지 않고 DOMAIN_ERROR다`() {
        assertApplicationError(ApplicationError.DOMAIN_ERROR) {
            facade.create(create(koreaExchange = "BINANCE"))
        }
        assertApplicationError(ApplicationError.DOMAIN_ERROR) {
            facade.create(create(symbol = " "))
        }
        verify(exactly = 0) { service.create(any()) }
    }

    @Test
    fun `service의 IllegalArgumentException은 사용자 입력 오류로 바꾸지 않는다`() {
        every { service.create(any()) } throws IllegalArgumentException("domain invariant")

        assertThatThrownBy { facade.create(create()) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .isNotInstanceOf(ApplicationException::class.java)
    }

    @Test
    fun `도메인 미발견 예외는 안정된 Application 오류로 변환한다`() {
        every { service.update(any()) } throws NotificationSubscriptionNotFoundException("internal")

        assertApplicationError(ApplicationError.NOTIFICATION_SUBSCRIPTION_NOT_FOUND) {
            facade.update(update(status = "ACTIVE"))
        }
    }

    @Test
    fun `없는 구독의 거래소를 바꾸면 404 오류다`() {
        every { service.findByIdAndMemberId(10L, 1L) } returns null

        assertApplicationError(ApplicationError.NOTIFICATION_SUBSCRIPTION_NOT_FOUND) {
            facade.update(update(koreaExchange = "UPBIT", foreignExchange = "BINANCE"))
        }
        verify(exactly = 0) { service.update(any()) }
    }

    @Test
    fun `있는 구독에 지역이 맞지 않는 거래소를 주면 DOMAIN_ERROR다`() {
        every { service.findByIdAndMemberId(10L, 1L) } returns subscription(Exchange.BITHUMB)

        assertApplicationError(ApplicationError.DOMAIN_ERROR) {
            facade.update(update(koreaExchange = "BITHUMB", foreignExchange = "UPBIT"))
        }
        verify(exactly = 0) { service.update(any()) }
    }

    /** 저장된 symbol 은 사용자 입력이 아니다. 손상돼 있으면 422 로 가리지 않고 불변식 위반으로 드러낸다(design D8). */
    @Test
    fun `저장된 구독의 symbol 불변식 위반은 사용자 입력 오류로 바꾸지 않는다`() {
        val corrupted = subscription(Exchange.UPBIT)
        every { corrupted.symbol } returns " "
        every { service.findByIdAndMemberId(10L, 1L) } returns corrupted

        assertThatThrownBy { facade.update(update(koreaExchange = "BITHUMB", foreignExchange = "BINANCE")) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .isNotInstanceOf(ApplicationException::class.java)
        verify(exactly = 0) { service.update(any()) }
    }

    @Test
    fun `수정 거래소는 쌍으로 입력해야 한다`() {
        assertApplicationError(ApplicationError.DOMAIN_ERROR) {
            facade.update(update(koreaExchange = "UPBIT"))
        }
    }

    @Test
    fun `Result Detail은 memberId를 갖지 않는다`() {
        val names = NotificationSubscriptionResult.Detail::class.java.declaredFields.map { it.name }

        assertThat(names).doesNotContain("memberId")
    }

    private fun create(
        symbol: String = "BTC",
        direction: String = "ABOVE",
        koreaExchange: String = "BITHUMB",
        foreignExchange: String = "BINANCE",
    ) = NotificationSubscriptionCriteria.Create(1L, symbol, direction, BigDecimal("5"), koreaExchange, foreignExchange)

    private fun update(
        status: String? = null,
        koreaExchange: String? = null,
        foreignExchange: String? = null,
    ) = NotificationSubscriptionCriteria.Update(10L, 1L, status, null, null, koreaExchange, foreignExchange)

    private fun subscription(koreaExchange: Exchange): NotificationSubscription {
        val subscription = mockk<NotificationSubscription>()
        every { subscription.id } returns 10L
        every { subscription.memberId } returns 1L
        every { subscription.symbol } returns "BTC"
        every { subscription.direction } returns ThresholdDirection.ABOVE
        every { subscription.threshold } returns BigDecimal("5")
        every { subscription.status } returns SubscriptionStatus.ACTIVE
        every { subscription.marketPair } returns MarketPair(Symbol("BTC"), koreaExchange, Exchange.BINANCE)
        return subscription
    }

    private fun assertApplicationError(expected: ApplicationError, block: () -> Unit) {
        assertThatThrownBy { block() }
            .isInstanceOf(ApplicationException::class.java)
            .hasFieldOrPropertyWithValue("error", expected)
    }
}
