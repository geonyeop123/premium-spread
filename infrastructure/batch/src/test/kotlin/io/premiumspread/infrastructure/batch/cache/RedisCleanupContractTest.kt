package io.premiumspread.infrastructure.batch.cache

import io.premiumspread.domain.market.MarketPair
import io.premiumspread.infrastructure.common.cache.exchangerate.FxCacheReader
import io.premiumspread.infrastructure.common.cache.exchangerate.FxCacheWriter
import io.premiumspread.infrastructure.common.cache.premium.PremiumCacheReader
import io.premiumspread.infrastructure.common.cache.premium.PremiumCacheWriter
import io.premiumspread.infrastructure.common.cache.ticker.TickerCacheReader
import io.premiumspread.infrastructure.common.cache.ticker.TickerCacheWriter
import io.premiumspread.infrastructure.common.persistence.jdbc.notification.ActiveSubscriptionReadRepository
import io.premiumspread.infrastructure.common.persistence.jdbc.premium.PremiumAggregationRepository
import io.premiumspread.infrastructure.common.persistence.jdbc.ticker.TickerAggregationRepository
import io.premiumspread.redis.RedisKeyGenerator
import io.premiumspread.redis.RedisTtl
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.util.ClassUtils

/**
 * 이슈 #221 에서 지운 Redis·cache 코드가 되살아나지 않는지 본다.
 * 운영 경로가 쓰지 않던 key·reader·락이라 컴파일만으로는 재등장을 알아챌 수 없다.
 */
class RedisCleanupContractTest {

    @Test
    fun `unused redis keys and lock ttl are gone from the redis module`() {
        assertThat(methodNames(RedisKeyGenerator::class.java)).doesNotContain(
            "tickerSecondsKey",
            "premiumSecondsKey",
            "premiumMinutesKey",
            "premiumHoursKey",
            "premiumDaysKey",
            "lockFxKey",
            "lockPremiumKey",
            "batchHealthKey",
        )
        assertThat(RedisTtl::class.java.declaredClasses.map { it.simpleName }).doesNotContain("Lock")
    }

    @Test
    fun `redisson and the distributed lock classes are not loadable`() {
        listOf(
            "org.redisson.api.RedissonClient",
            "io.premiumspread.redis.DistributedLockManager",
            "io.premiumspread.redis.RedissonConfig",
            "io.premiumspread.infrastructure.common.cache.CommonCacheMarker",
            "io.premiumspread.infrastructure.common.cache.AfterCommitCacheExecutor",
        ).forEach { name ->
            assertThat(ClassUtils.isPresent(name, javaClass.classLoader)).describedAs(name).isFalse()
        }
    }

    @Test
    fun `batch cache services drop the unused read and write entry points`() {
        assertThat(methodNames(TickerCacheService::class.java)).doesNotContain("saveAll", "saveToSeconds", "get")
        assertThat(methodNames(FxCacheService::class.java))
            .doesNotContain("getUsdKrw", "getUsdKrwData", "getUsdKrwSnapshot")
    }

    @Test
    fun `shared cache readers keep only the pair aware reads and writers only write immediately`() {
        assertThat(methodNames(PremiumCacheReader::class.java)).doesNotContain("getBtc", "exists")
        assertThat(PremiumCacheReader::class.java.declaredMethods.filter { it.name == "get" }.map { it.parameterTypes.toList() })
            .containsExactly(listOf(MarketPair::class.java))
        assertThat(methodNames(TickerCacheReader::class.java)).doesNotContain("getBithumbBtc", "getBinanceBtc", "exists")
        assertThat(methodNames(FxCacheReader::class.java))
            .doesNotContain("getUsdKrw", "getUsdKrwRate", "getUsdKrwSnapshot", "exists")
        listOf(PremiumCacheWriter::class.java, TickerCacheWriter::class.java, FxCacheWriter::class.java).forEach { writer ->
            assertThat(methodNames(writer)).describedAs(writer.simpleName).doesNotContain("saveAfterCommit")
        }
    }

    @Test
    fun `aggregation and subscription repositories drop the test only latest and symbol only reads`() {
        val latest = arrayOf("findLatestMinute", "findLatestHour", "findLatestDay")
        assertThat(methodNames(PremiumAggregationRepository::class.java)).doesNotContain(*latest)
        assertThat(methodNames(TickerAggregationRepository::class.java)).doesNotContain(*latest)
        assertThat(methodNames(ActiveSubscriptionReadRepository::class.java)).doesNotContain("findActiveBySymbol")
    }

    private fun methodNames(type: Class<*>): Set<String> = type.declaredMethods.map { it.name }.toSet()
}
