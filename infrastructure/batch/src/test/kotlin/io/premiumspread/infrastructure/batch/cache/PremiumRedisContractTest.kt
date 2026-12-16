package io.premiumspread.infrastructure.batch.cache

import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.premium.PremiumRealtimeWritePort
import io.premiumspread.domain.premium.PremiumSnapshot
import io.premiumspread.domain.ticker.Symbol
import io.premiumspread.infrastructure.common.cache.premium.PremiumCacheReader
import io.premiumspread.infrastructure.common.cache.premium.PremiumCacheWriter
import io.premiumspread.redis.RedisKeyGenerator
import io.premiumspread.redis.RedisTtl
import io.premiumspread.redis.TickerAggregationTimeUnit
import io.premiumspread.redis.support.TimeSeriesCacheSupport
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.Instant

/**
 * 이슈 #214: premium seconds member 형식과 history 제거를 코드와 runbook 양쪽에서 고정한다.
 * 이슈 #221: ticker 시계열 key 의 quote, 4 segment 호환 제거, Redisson·lock·health key 제거를 runbook 에서 고정한다.
 */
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

    @Test
    fun `runbook documents the seconds member written by the code and drops history`() {
        val runbook = readRunbook()
        val secondsRow = runbook.lines().single { it.startsWith("| `premium:{korea}:{foreign}:{symbol}:seconds` |") }
        val documentedMember = secondsRow.split("|").map(String::trim)[3].removeSurrounding("`")

        assertThat(documentedMember).isEqualTo("{epochMs}:rate:koreaPrice:foreignPrice:fxRate")
        assertThat(runbook.lines()).noneMatch { it.contains(":history") }
        assertThat(runbook).contains("segment 수가 5가 아니거나")
        assertThat(runbook).doesNotContain("4 segment", "4·5", "`DEL premium:bithumb:binance:btc:seconds`")

        val observedAt = Instant.parse("2026-07-15T00:00:00Z")
        val timeSeries = mockk<TimeSeriesCacheSupport>(relaxed = true)
        val member = slot<String>()
        PremiumSecondsCacheOperationsImpl(timeSeries, mockk(relaxed = true))
            .saveToSeconds(snapshot(observedAt))
        verify { timeSeries.add(any(), capture(member), observedAt, RedisTtl.SECONDS_DATA) }

        val writtenSegments = member.captured.split(":")
        assertThat(writtenSegments).hasSameSizeAs(documentedMember.split(":"))
        assertThat(writtenSegments.first()).isEqualTo(observedAt.toEpochMilli().toString())
    }

    @Test
    fun `runbook ticker time series rows match the quote aware key and ttl in code`() {
        val rows = readRunbook().lines().filter { it.startsWith("| `ticker:") && it.split("|").size > 4 }
            .associate { row ->
                val cells = row.split("|").map(String::trim)
                cells[1].removeSurrounding("`") to cells[2]
            }
        val documentedTtl = mapOf(
            TickerAggregationTimeUnit.SECONDS to "5분",
            TickerAggregationTimeUnit.MINUTES to "25시간",
            TickerAggregationTimeUnit.HOURS to "31일",
        )
        val codeTtl = mapOf(
            TickerAggregationTimeUnit.SECONDS to Duration.ofMinutes(5),
            TickerAggregationTimeUnit.MINUTES to Duration.ofHours(25),
            TickerAggregationTimeUnit.HOURS to Duration.ofDays(31),
        )

        TickerAggregationTimeUnit.entries.forEach { unit ->
            val key = unit.keyFor("{exchange}", "{symbol}", "{quote}")
            assertThat(rows).containsEntry(key, documentedTtl.getValue(unit))
            assertThat(unit.ttl).isEqualTo(codeTtl.getValue(unit))
        }
    }

    @Test
    fun `runbook drops the removed redisson lock health and legacy seconds keys`() {
        val runbook = readRunbook()

        assertThat(runbook).doesNotContain(
            "Redisson",
            "REDIS_POOL_SIZE",
            "lock:fx",
            "lock:premium",
            "batch:health",
            "premium:seconds:{symbol}",
        )
        assertThat(Files.readString(findRepoRoot().resolve("docs/runbooks/configuration-profiles.md")))
            .doesNotContain("Redisson", "REDIS_POOL_")
    }

    private fun readRunbook(): String = Files.readString(findRepoRoot().resolve("docs/runbooks/redis-contract.md"))

    private fun snapshot(observedAt: Instant) = PremiumSnapshot(
        pair = MarketPair.default(Symbol("BTC")),
        premiumRate = BigDecimal("1.25"),
        koreaPrice = BigDecimal("100"),
        foreignPrice = BigDecimal("90"),
        foreignPriceInKrw = BigDecimal("126000"),
        fxRate = BigDecimal("1400"),
        observedAt = observedAt,
    )

    private fun findRepoRoot(): Path {
        var dir: Path? = Path.of(System.getProperty("user.dir")).toAbsolutePath()
        while (dir != null) {
            if (Files.exists(dir.resolve("docs/runbooks/redis-contract.md"))) return dir
            dir = dir.parent
        }
        error("docs/runbooks/redis-contract.md 를 찾을 수 없다")
    }
}
