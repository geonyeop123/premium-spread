package io.premiumspread.infrastructure.common.cache.premium

import io.premiumspread.domain.ownermarket.MarketEvidence
import io.premiumspread.redis.RedisTtl
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

class PremiumCacheTtlContractTest {
    @Test
    fun `premium current 캐시 TTL 은 15초다`() {
        assertThat(RedisTtl.PREMIUM).isEqualTo(Duration.ofSeconds(15))
    }

    @Test
    fun `캐시가 현재값 신선도 판정보다 먼저 만료되지 않는다`() {
        val margin = RedisTtl.PREMIUM.minus(MarketEvidence.CURRENT_MAX_AGE)

        assertThat(margin).isGreaterThanOrEqualTo(Duration.ofSeconds(5))
    }

    @Test
    fun `redis 계약 runbook 의 premium current TTL 이 코드와 같다`() {
        val runbook = Files.readString(findRepoRoot().resolve("docs/runbooks/redis-contract.md"))

        assertThat(runbook).contains("| `premium:{korea}:{foreign}:{symbol}` | 15초 |")
    }

    private fun findRepoRoot(): Path {
        var dir: Path? = Path.of(System.getProperty("user.dir")).toAbsolutePath()
        while (dir != null) {
            if (Files.exists(dir.resolve("docs/runbooks/redis-contract.md"))) return dir
            dir = dir.parent
        }
        error("docs/runbooks/redis-contract.md 를 찾을 수 없다")
    }
}
