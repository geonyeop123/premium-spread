package io.premiumspread.infrastructure.batch.cache

import io.premiumspread.domain.premium.PremiumRealtimeWritePort
import io.premiumspread.infrastructure.common.cache.premium.PremiumCacheReader
import io.premiumspread.infrastructure.common.cache.premium.PremiumCacheWriter
import io.premiumspread.redis.RedisKeyGenerator
import io.premiumspread.redis.RedisTtl
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** 이슈 #214: premium history ZSet 정의가 코드에서 사라졌는지 확인한다. */
class PremiumRedisContractTest {

    @Test
    fun `history key and ttl definitions are gone`() {
        assertThat(RedisKeyGenerator::class.java.declaredMethods.map { it.name })
            .noneMatch { it.contains("History") }
        assertThat(RedisTtl::class.java.declaredFields.map { it.name } + RedisTtl::class.java.declaredMethods.map { it.name })
            .noneMatch { it.contains("PREMIUM_HISTORY") }
    }

    @Test
    fun `history write and read methods are gone`() {
        assertThat(PremiumRealtimeWritePort::class.java.methods.map { it.name })
            .noneMatch { it.startsWith("saveHistory") }
        assertThat(PremiumCacheWriter::class.java.declaredMethods.map { it.name })
            .noneMatch { it.startsWith("saveHistory") }
        assertThat(PremiumCacheReader::class.java.declaredMethods.map { it.name })
            .doesNotContain("findAllArchived", "getBtcHistory")
    }
}
