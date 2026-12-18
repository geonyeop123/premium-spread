package io.premiumspread.application.job.premium

import io.mockk.every
import io.mockk.mockk
import io.premiumspread.application.common.JobExecutor
import io.premiumspread.application.common.JobResult
import io.premiumspread.application.job.aggregation.AggregationWindowPolicy
import io.premiumspread.config.AggregationProperties
import io.premiumspread.domain.aggregation.AggregationUnit
import io.premiumspread.domain.batch.BatchMarket
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.premium.PremiumAggregationSnapshot
import io.premiumspread.domain.premium.backfill.BackfillMinuteBars
import io.premiumspread.domain.ticker.Currency
import io.premiumspread.domain.ticker.Quote
import io.premiumspread.domain.ticker.Symbol
import io.premiumspread.testing.MutableClock
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/** 김프 백필 Job (#195 dod AC6). 시각은 모두 UTC 다. */
class PremiumBackfillJobTest {
    private val btc = Symbol("BTC")
    private val pair = MarketPair.default(btc)
    private val market = BatchMarket(pair, Quote.coin(btc, Currency.KRW), Quote.coin(btc, Currency.USD), Currency.USD, Currency.KRW)
    private val store = FakeAggregationStore()
    private val sources = FakeSourceHistory()
    private val executor = mockk<JobExecutor>()

    init {
        every { executor.execute(any(), any()) } answers { secondArg<() -> JobResult>().invoke() }
    }

    private fun at(value: String): Instant = Instant.parse(value)

    private fun realtime(at: Instant) = PremiumAggregationSnapshot(pair, ONE, ONE, ONE, ONE, ONE, REALTIME_COUNT, at, BigDecimal("1400"))

    /** `[from, to)` 의 매분 실시간 분봉을 넣는다. */
    private fun realtimeMinutes(from: String, to: String) {
        generateSequence(at(from)) { it.plus(ONE_MINUTE) }.takeWhile { it < at(to) }.forEach { store.put(realtime(it)) }
    }

    private fun job(
        clock: MutableClock,
        gate: PremiumBackfillGate,
        zone: String = "UTC",
        settings: PremiumBackfillSettings = PremiumBackfillSettings(),
    ) = PremiumBackfillJob(
        aggregations = store,
        aggregates = store,
        sources = sources,
        writes = store,
        market = { market },
        gate = gate,
        executor = executor,
        clock = clock,
        windows = AggregationWindowPolicy(AggregationProperties(zone)),
        settings = settings,
    )

    private fun gate(clock: MutableClock) = PremiumBackfillGate(clock, Duration.ofMinutes(30), initiallyOpen = false)

    private fun backfilled() = store.minutes().filter { it.count == BackfillMinuteBars.SAMPLE_COUNT }

    /** 2026-12-09 22:00~23:59 공백, 그 앞 21시와 그 뒤 00시는 실시간 분봉이 있다. */
    private fun twoHourOutage() {
        realtimeMinutes("2026-12-09T21:00:00Z", "2026-12-09T22:00:00Z")
        realtimeMinutes("2026-12-10T00:00:00Z", "2026-12-10T01:00:00Z")
    }

    @Test
    fun `기동 뒤 실시간 분봉이 아직 없으면 아무것도 쓰지 않고 게이트를 닫아 둔다`() {
        realtimeMinutes("2026-12-09T21:00:00Z", "2026-12-09T22:00:00Z")
        val clock = MutableClock(at("2026-12-10T00:00:10Z"))
        val gate = gate(clock)
        val job = job(clock, gate)
        clock.advance(Duration.ofSeconds(50))

        assertThat(job.run()).isEqualTo(JobResult.Skipped(PremiumBackfillJob.AWAITING_REALTIME_MINUTE))
        clock.advance(ONE_MINUTE)
        // 대기는 다음 분에 다시 본다
        assertThat(job.run()).isEqualTo(JobResult.Skipped(PremiumBackfillJob.AWAITING_REALTIME_MINUTE))

        assertThat(sources.loads).isEmpty()
        assertThat(store.inserts).isEmpty()
        assertThat(store.caches).isEmpty()
        assertThat(store.saves).isEmpty()
        assertThat(gate.isOpen()).isFalse()
    }

    @Test
    fun `원천 load 가 실패하면 쓰지 않고 Failure 이며 scan-interval 뒤 다시 load 해 성공하면 게이트를 연다`() {
        twoHourOutage()
        val clock = MutableClock(at("2026-12-10T00:00:10Z"))
        val gate = gate(clock)
        val job = job(clock, gate)
        clock.set(at("2026-12-10T00:01:00Z"))
        sources.failure = IllegalStateException("source down")

        assertThat(job.run()).isInstanceOf(JobResult.Failure::class.java)
        assertThat(sources.loads).hasSize(1)
        assertThat(store.inserts).isEmpty()
        assertThat(store.caches).isEmpty()
        assertThat(store.saves).isEmpty()
        assertThat(gate.isOpen()).isFalse()

        // 실패도 스캔 시각을 남긴다 — 매분 재시도하지 않는다
        clock.advance(ONE_MINUTE)
        assertThat(job.run()).isEqualTo(JobResult.Skipped(PremiumBackfillJob.NOT_DUE))
        assertThat(sources.loads).hasSize(1)

        sources.failure = null
        clock.set(at("2026-12-10T00:11:00Z"))
        assertThat(job.run()).isEqualTo(JobResult.Success)

        assertThat(sources.loads).hasSize(2)
        assertThat(backfilled()).hasSize(120)
        assertThat(backfilled().first().observedAt).isEqualTo(at("2026-12-09T22:00:00Z"))
        assertThat(store.caches.flatten().map { it.observedAt }).containsExactlyElementsOf(backfilled().map { it.observedAt })
        assertThat(store.savesOf(AggregationUnit.HOUR).map { it.from })
            .containsExactly(at("2026-12-09T22:00:00Z"), at("2026-12-09T23:00:00Z"))
        assertThat(store.savesOf(AggregationUnit.DAY).map { it.from }).containsExactly(at("2026-12-09T00:00:00Z"))
        assertThat(gate.isOpen()).isTrue()
    }

    @Test
    fun `분봉을 넣은 뒤 Redis 와 시간봉 쓰기가 실패하면 재기동한 Job 이 load 없이 Redis 와 틀린 시간봉 일봉만 다시 쓴다`() {
        twoHourOutage()
        val first = MutableClock(at("2026-12-10T00:05:10Z"))
        val firstGate = gate(first)
        val firstJob = job(first, firstGate)
        first.advance(Duration.ofSeconds(50))
        store.cacheFailure = IllegalStateException("redis down")
        store.failingSaves += AggregationUnit.HOUR to at("2026-12-09T23:00:00Z")

        assertThat(firstJob.run()).isInstanceOf(JobResult.Failure::class.java)
        assertThat(backfilled()).hasSize(120)
        assertThat(store.caches).isEmpty()
        assertThat(store.savesOf(AggregationUnit.HOUR).map { it.from }).containsExactly(at("2026-12-09T22:00:00Z"))
        // 시간봉이 실패하면 일봉은 그 실행에서 쓰지 않는다
        assertThat(store.savesOf(AggregationUnit.DAY)).isEmpty()
        assertThat(firstGate.isOpen()).isFalse()

        store.cacheFailure = null
        store.failingSaves.clear()
        store.saves.clear()
        val loadsBefore = sources.loads.size
        val second = MutableClock(at("2026-12-10T00:06:10Z"))
        val secondGate = gate(second)
        val secondJob = job(second, secondGate)
        second.advance(Duration.ofSeconds(50))

        assertThat(secondJob.run()).isEqualTo(JobResult.Success)

        assertThat(sources.loads).hasSize(loadsBefore)
        assertThat(store.caches.single().map { it.observedAt }).containsExactlyElementsOf(backfilled().map { it.observedAt })
        // 22시는 count 합이 맞아 다시 쓰지 않는다
        assertThat(store.savesOf(AggregationUnit.HOUR).map { it.from }).containsExactly(at("2026-12-09T23:00:00Z"))
        assertThat(store.savesOf(AggregationUnit.DAY).map { it.from }).containsExactly(at("2026-12-09T00:00:00Z"))
        assertThat(store.rows.getValue(AggregationUnit.DAY).values.single().count).isEqualTo(120 * 4)
        assertThat(secondGate.isOpen()).isTrue()
    }

    @Test
    fun `분봉 insert 가 중간에 끊기면 이미 들어간 분봉도 Redis 에 쓰고 남은 공백은 다음 스캔에서 채운다`() {
        twoHourOutage()
        val clock = MutableClock(at("2026-12-10T00:00:10Z"))
        val gate = gate(clock)
        val job = job(clock, gate)
        clock.set(at("2026-12-10T00:01:00Z"))
        store.insertFailAfter = 30

        assertThat(job.run()).isInstanceOf(JobResult.Failure::class.java)
        assertThat(backfilled()).hasSize(30)
        assertThat(gate.isOpen()).isFalse()

        store.insertFailAfter = null
        clock.set(at("2026-12-10T00:11:00Z"))
        assertThat(job.run()).isEqualTo(JobResult.Success)

        assertThat(backfilled()).hasSize(120)
        assertThat(store.caches.flatten().map { it.observedAt }.toSet())
            .containsExactlyInAnyOrderElementsOf(backfilled().map { it.observedAt })
        assertThat(gate.isOpen()).isTrue()
    }

    @Test
    fun `끝난 지 rollup-settle 이 안 된 시간봉과 일봉은 다음 실행에 쓰고 그때까지 게이트를 닫아 둔다`() {
        realtimeMinutes("2026-12-09T22:00:00Z", "2026-12-09T22:30:00Z")
        realtimeMinutes("2026-12-09T23:59:00Z", "2026-12-10T01:00:00Z")
        val clock = MutableClock(at("2026-12-10T00:00:10Z"))
        val gate = gate(clock)
        val job = job(clock, gate)
        clock.set(at("2026-12-10T00:01:00Z"))

        assertThat(job.run()).isEqualTo(JobResult.Success)
        assertThat(backfilled()).hasSize(89)
        assertThat(store.savesOf(AggregationUnit.HOUR).map { it.from }).containsExactly(at("2026-12-09T22:00:00Z"))
        assertThat(store.savesOf(AggregationUnit.DAY)).isEmpty()
        assertThat(gate.isOpen()).isFalse()

        clock.set(at("2026-12-10T00:02:00Z"))
        assertThat(job.run()).isEqualTo(JobResult.Success)

        assertThat(sources.loads).hasSize(1)
        assertThat(store.savesOf(AggregationUnit.HOUR).map { it.from })
            .containsExactly(at("2026-12-09T22:00:00Z"), at("2026-12-09T23:00:00Z"))
        val day = store.savesOf(AggregationUnit.DAY).single()
        assertThat(day.from).isEqualTo(at("2026-12-09T00:00:00Z"))
        assertThat(day.to).isEqualTo(at("2026-12-10T00:00:00Z"))
        // 22시 30분 실시간 1800 + 백필 30분 120, 23시 백필 59분 236 + 실시간 60
        assertThat(store.rows.getValue(AggregationUnit.DAY).getValue(day.from).count).isEqualTo(1800 + 120 + 236 + 60)
        assertThat(gate.isOpen()).isTrue()
    }

    @Test
    fun `일봉 창은 aggregation zone 의 자정이다`() {
        // 2026-12-09 23:30~23:58 KST 공백, KST 12-10 00:00 = 12-09T15:00Z
        realtimeMinutes("2026-12-09T14:00:00Z", "2026-12-09T14:30:00Z")
        realtimeMinutes("2026-12-09T14:59:00Z", "2026-12-09T16:00:00Z")
        val clock = MutableClock(at("2026-12-09T15:20:10Z"))
        val gate = gate(clock)
        val job = job(clock, gate, zone = "Asia/Seoul")
        clock.set(at("2026-12-09T15:21:00Z"))

        assertThat(job.run()).isEqualTo(JobResult.Success)

        val kst = ZoneId.of("Asia/Seoul")
        assertThat(store.savesOf(AggregationUnit.DAY)).hasSize(1)
        val day = store.savesOf(AggregationUnit.DAY).single()
        assertThat(day.from).isEqualTo(at("2026-12-08T15:00:00Z"))
        assertThat(day.to).isEqualTo(at("2026-12-09T15:00:00Z"))
        assertThat(day.zone.zoneId).isEqualTo(kst)
        assertThat(store.rows.getValue(AggregationUnit.DAY).getValue(day.from).observedAt).isEqualTo(at("2026-12-08T15:00:00Z"))
    }

    @Test
    fun `게이트가 열린 뒤에는 scan-interval 전에 스캔하지 않는다`() {
        twoHourOutage()
        val clock = MutableClock(at("2026-12-10T00:10:10Z"))
        val gate = gate(clock)
        val job = job(clock, gate)
        clock.advance(Duration.ofSeconds(50))
        assertThat(job.run()).isEqualTo(JobResult.Success)
        assertThat(gate.isOpen()).isTrue()
        val reads = store.reads.size

        clock.advance(ONE_MINUTE)
        assertThat(job.run()).isEqualTo(JobResult.Skipped(PremiumBackfillJob.NOT_DUE))
        clock.advance(Duration.ofMinutes(8))
        assertThat(job.run()).isEqualTo(JobResult.Skipped(PremiumBackfillJob.NOT_DUE))
        assertThat(store.reads).hasSize(reads)

        clock.advance(ONE_MINUTE)
        assertThat(job.run()).isEqualTo(JobResult.Success)
        assertThat(store.reads.size).isGreaterThan(reads)
        assertThat(sources.loads).hasSize(1)
    }

    @Test
    fun `한 스캔의 묶음 수를 넘는 공백은 다음 분에 이어 받고 다 받기 전에는 게이트를 닫아 둔다`() {
        realtimeMinutes("2026-12-08T00:00:00Z", "2026-12-08T02:00:00Z")
        realtimeMinutes("2026-12-08T02:30:00Z", "2026-12-09T22:00:00Z")
        realtimeMinutes("2026-12-10T00:00:00Z", "2026-12-10T01:00:00Z")
        val clock = MutableClock(at("2026-12-10T00:05:10Z"))
        val gate = gate(clock)
        val job = job(clock, gate, settings = PremiumBackfillSettings(maxBatchesPerScan = 1))
        clock.advance(Duration.ofSeconds(50))

        assertThat(job.run()).isEqualTo(JobResult.Success)
        assertThat(sources.loads.map { it.second }).containsExactly(at("2026-12-08T02:30:00Z"))
        assertThat(gate.isOpen()).isFalse()

        clock.advance(ONE_MINUTE)
        assertThat(job.run()).isEqualTo(JobResult.Success)
        assertThat(sources.loads.map { it.second }).containsExactly(at("2026-12-08T02:30:00Z"), at("2026-12-10T00:00:00Z"))
        assertThat(backfilled()).hasSize(30 + 120)
        assertThat(gate.isOpen()).isTrue()
    }

    @Test
    fun `원천이 지원하지 않는 pair 면 아무것도 읽지 않고 게이트를 연다`() {
        sources.supported = false
        val clock = MutableClock(at("2026-12-10T00:00:10Z"))
        val gate = gate(clock)

        assertThat(job(clock, gate).run()).isEqualTo(JobResult.Skipped(PremiumBackfillJob.UNSUPPORTED_PAIR))
        assertThat(store.reads).isEmpty()
        assertThat(gate.isOpen()).isTrue()
    }


    companion object {
        private val ONE = BigDecimal("1.00")
        private val ONE_MINUTE: Duration = Duration.ofMinutes(1)
        private const val REALTIME_COUNT = 60
    }
}
