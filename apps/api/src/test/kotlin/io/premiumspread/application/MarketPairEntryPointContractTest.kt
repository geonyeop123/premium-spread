package io.premiumspread.application

import io.premiumspread.application.premium.PremiumFacade
import io.premiumspread.domain.aggregation.AggregationZone
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.notification.NotificationSubscription
import io.premiumspread.domain.notification.NotificationSubscriptionCommand
import io.premiumspread.domain.premium.PremiumAggregationSnapshot
import io.premiumspread.domain.premium.PremiumService
import io.premiumspread.domain.premium.PremiumSnapshot
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.lang.reflect.Modifier

/**
 * 김프·알림 조회와 생성은 MarketPair 로만 들어온다. symbol 하나만 받는 진입점이 다시 생기면
 * 기본 pair 로 조용히 보정하는 경로가 되살아나므로 리플렉션으로 막는다.
 */
@DisplayName("MarketPair 진입점 계약")
class MarketPairEntryPointContractTest {

    @Test
    fun `PremiumService 에 symbol 진입점이 없고 findAggregation 은 하나다`() {
        val names = PremiumService::class.java.declaredMethods
            .filter { Modifier.isPublic(it.modifiers) }
            .map { it.name }

        assertThat(names).doesNotContain(
            "create",
            "save",
            "findLatestBySymbol",
            "findLatestSnapshotBySymbol",
            "findAllBySymbolAndPeriod",
        )
        assertThat(names.count { it == "findAggregation" }).isEqualTo(1)
    }

    @Test
    fun `김프 스냅샷은 String 으로 시작하는 생성자를 갖지 않는다`() {
        listOf(PremiumSnapshot::class.java, PremiumAggregationSnapshot::class.java).forEach { type ->
            val firstParams = type.declaredConstructors.map { it.parameterTypes.firstOrNull() }
            assertThat(firstParams).describedAs(type.simpleName).doesNotContain(String::class.java)
        }
    }

    @Test
    fun `NotificationSubscription 은 String symbol 로 만들 수 없다`() {
        val creators = (
            NotificationSubscription.Companion::class.java.declaredMethods.toList() +
                NotificationSubscription::class.java.declaredMethods.filter { Modifier.isStatic(it.modifiers) }
            ).filter { it.name == "create" }

        assertThat(creators).isNotEmpty
        assertThat(creators.flatMap { it.parameterTypes.toList() }).doesNotContain(String::class.java)
    }

    @Test
    fun `NotificationSubscriptionCommand Create 는 MarketPair 를 받고 기본값이 없다`() {
        val paramTypes = NotificationSubscriptionCommand.Create::class.java.declaredConstructors
            .flatMap { it.parameterTypes.toList() }

        assertThat(paramTypes).contains(MarketPair::class.java)
        assertThat(paramTypes).doesNotContain(String::class.java)
        assertThat(paramTypes.map { it.name }).doesNotContain("kotlin.jvm.internal.DefaultConstructorMarker")
    }

    @Test
    fun `PremiumFacade 는 config 타입 대신 AggregationZone 을 받는다`() {
        val paramTypes = PremiumFacade::class.java.declaredConstructors.flatMap { it.parameterTypes.toList() }

        assertThat(paramTypes.map { it.name }).noneMatch { it.startsWith("io.premiumspread.config.") }
        assertThat(paramTypes).contains(AggregationZone::class.java)
    }
}
