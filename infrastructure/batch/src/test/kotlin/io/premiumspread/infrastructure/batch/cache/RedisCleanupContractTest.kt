package io.premiumspread.infrastructure.batch.cache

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

    private fun methodNames(type: Class<*>): Set<String> = type.declaredMethods.map { it.name }.toSet()
}
