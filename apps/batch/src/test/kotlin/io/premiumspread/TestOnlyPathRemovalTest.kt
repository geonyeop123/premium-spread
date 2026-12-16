package io.premiumspread

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.boot.env.YamlPropertySourceLoader
import org.springframework.core.env.EnumerablePropertySource
import org.springframework.core.io.ClassPathResource

/**
 * 운영 경로에서 쓰지 않고 테스트만 부르던 진입점이 되살아나지 않게 막는다(이슈 #220 AC5).
 * 지운 타입·멤버를 컴파일 의존 없이 이름으로 확인한다 — 다시 생기면 이 테스트가 빨개진다.
 */
class TestOnlyPathRemovalTest {

    @Test
    fun `제네릭 AggregationJob 클래스가 없다`() {
        assertThatThrownBy { Class.forName("io.premiumspread.application.job.aggregation.AggregationJob") }
            .isInstanceOf(ClassNotFoundException::class.java)
    }

    @Test
    fun `NotificationDeliveryTransactionService 에 scrubSentPii 와 redriveFailed 가 없다`() {
        val names = methodNames("io.premiumspread.application.notification.NotificationDeliveryTransactionService")
        assertThat(names).doesNotContain("scrubSentPii", "redriveFailed")
    }

    @Test
    fun `ExchangeRateClient 에 fetchConfiguredRate 가 없고 properties 에 base·quote 가 없다`() {
        assertThat(methodNames("io.premiumspread.infrastructure.batch.exchange.ExchangeRateClient"))
            .doesNotContain("fetchConfiguredRate")
        val properties = Class.forName("io.premiumspread.infrastructure.batch.exchange.ExchangeRateClientProperties")
        assertThat(properties.declaredFields.map { it.name }).doesNotContain("base", "quote")
        assertThat(properties.declaredMethods.map { it.name }).doesNotContain("getBase", "getQuote")
    }

    @Test
    fun `OwnerAlertProperties Webhook 에 isAnyConfigured 가 없다`() {
        assertThat(methodNames("io.premiumspread.infrastructure.batch.owneralert.OwnerAlertProperties\$Webhook"))
            .doesNotContain("isAnyConfigured")
    }

    @Test
    fun `WebSocket client 에 외부 sink 진입점이 없다`() {
        listOf(
            "io.premiumspread.infrastructure.batch.exchange.binance.BinanceWebSocketClient",
            "io.premiumspread.infrastructure.batch.exchange.bithumb.BithumbWebSocketClient",
            "io.premiumspread.infrastructure.batch.websocket.TickerWebSocketClient",
        ).forEach { name ->
            val type = Class.forName(name)
            val sinkStarts = generateSequence(type) { it.superclass }
                .flatMap { it.declaredMethods.asSequence() }
                .filter { it.name == "start" && it.parameterTypes.any { p -> p.simpleName.endsWith("Sink") } }
                .toList()
            assertThat(sinkStarts).describedAs("%s start(sink)", name).isEmpty()
            val fields = generateSequence(type) { it.superclass }.flatMap { it.declaredFields.asSequence() }.map { it.name }
            assertThat(fields.toList()).describedAs("%s fields", name).doesNotContain("externalSink")
        }
    }

    @Test
    fun `AccountRealizedPnlConfiguration 에 NO_CHANNEL_ROUTING 이 없다`() {
        val type = Class.forName("io.premiumspread.config.AccountRealizedPnlConfiguration")
        val names = (listOf(type) + type.declaredClasses).flatMap { c ->
            c.declaredFields.map { it.name } + c.declaredMethods.map { it.name }
        }
        assertThat(names.filter { it.contains("NO_CHANNEL_ROUTING", ignoreCase = true) }).isEmpty()
    }

    @Test
    fun `application yml 에 exchange-rate base·quote 키가 없다`() {
        val keys = YamlPropertySourceLoader().load("application", ClassPathResource("application.yml"))
            .filterIsInstance<EnumerablePropertySource<*>>()
            .flatMap { it.propertyNames.toList() }
        assertThat(keys).contains("exchange-rate.endpoint")
        assertThat(keys).doesNotContain("exchange-rate.base", "exchange-rate.quote")
    }

    private fun methodNames(className: String): List<String> =
        Class.forName(className).declaredMethods.map { it.name }
}
