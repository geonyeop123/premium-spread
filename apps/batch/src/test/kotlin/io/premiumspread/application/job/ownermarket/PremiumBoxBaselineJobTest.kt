package io.premiumspread.application.job.ownermarket

import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.premiumspread.application.common.JobConfig
import io.premiumspread.application.common.JobExecutor
import io.premiumspread.application.common.JobResult
import io.premiumspread.application.notification.owneralert.MutableClock
import io.premiumspread.domain.accountpnl.AccountPnlMail
import io.premiumspread.domain.accountpnl.OwnerAlertOutbox
import io.premiumspread.domain.accountpnl.OwnerAlertSignalState
import io.premiumspread.domain.aggregation.AggregationUnit
import io.premiumspread.domain.aggregation.AggregationWindow
import io.premiumspread.domain.aggregation.PremiumAggregationReadPort
import io.premiumspread.domain.batch.BatchMarket
import io.premiumspread.domain.job.JobId
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.owneralert.DiscordPush
import io.premiumspread.domain.owneralert.DiscordRoute
import io.premiumspread.domain.owneralert.DiscordTarget
import io.premiumspread.domain.owneralert.OwnerAlertChannel
import io.premiumspread.domain.owneralert.OwnerAlertChannels
import io.premiumspread.domain.owneralert.OwnerAlertRouting
import io.premiumspread.domain.ownermarket.BoxLevel
import io.premiumspread.domain.ownermarket.PremiumBox
import io.premiumspread.domain.ownermarket.PremiumBoxStore
import io.premiumspread.domain.premium.PremiumAggregationSnapshot
import io.premiumspread.domain.ticker.Currency
import io.premiumspread.domain.ticker.Quote
import io.premiumspread.domain.ticker.Symbol
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.CancellationException

/** 박스 기준선 Job 한 회차 (#159 design B7·B9·B13·B14, Q1). */
class PremiumBoxBaselineJobTest {
    private val zone = ZoneId.of("Asia/Seoul")
    private val day = LocalDate.of(2026, 12, 1)

    /** D 00:00 KST = 2026-11-30T15:00Z — 입력 구간의 끝. */
    private val windowTo = Instant.parse("2026-11-30T15:00:00Z")
    private val windowFrom = Instant.parse("2026-10-31T15:00:00Z")
    private val lastMinute = windowTo.minus(Duration.ofMinutes(1))

    private val clock = MutableClock(kst("00:05:30"))
    private val btc = Symbol("BTC")
    private val pair = MarketPair.default(btc)
    private val market = BatchMarket(pair, Quote.coin(btc, Currency.KRW), Quote.coin(btc, Currency.USD), Currency.USD, Currency.KRW)
    private val aggregations = RecordingAggregations()
    private val boxes = FakeBoxStore()
    private val outbox = RecordingOutbox()
    private val routing = OwnerAlertRouting(OwnerAlertChannels(email = true, discord = true))
    private val executor = mockk<JobExecutor>()
    private val configSlot = slot<JobConfig>()

    init {
        every { executor.execute(capture(configSlot), any()) } answers { secondArg<() -> JobResult>().invoke() }
    }

    @AfterEach
    fun clearInterrupt() {
        Thread.interrupted()
    }

    private fun job() = PremiumBoxBaselineJob(aggregations, { market }, boxes, outbox, routing, executor, clock, zone = zone)

    private fun kst(time: String): Instant = day.atTime(LocalTime.parse(time)).atZone(zone).toInstant()

    private fun minute(at: Instant, close: String = "1.0000"): PremiumAggregationSnapshot {
        val value = BigDecimal(close)
        return PremiumAggregationSnapshot(pair, value, value, value, value, value, 60, at)
    }

    /** 입력 구간 끝에서 거꾸로 [count] 분 — 첫 행이 마지막 분(23:59)이다. */
    private fun lastMinutes(count: Int): List<PremiumAggregationSnapshot> =
        (1..count).map { minute(windowTo.minus(Duration.ofMinutes(it.toLong())), close = (it % 100).toString()) }

    @Test
    fun `runs through executor with premium box baseline job config`() {
        job().run()

        assertThat(configSlot.captured.jobId).isEqualTo(JobId.PREMIUM_BOX_BASELINE)
        assertThat(configSlot.captured.lockKey).isEqualTo("lock:owner-market:box-baseline")
    }

    @Test
    fun `skips before compute at`() {
        clock.set(kst("00:04:30"))
        aggregations.rows = lastMinutes(43_200)

        assertThat(job().run()).isEqualTo(JobResult.Skipped("before-compute-at"))
        assertThat(aggregations.windows).isEmpty()
        assertThat(boxes.finds).isZero()
        assertThat(boxes.saved).isEmpty()
    }

    @Test
    fun `succeeds without reading or saving when today's box exists`() {
        boxes.existing = box(computedAt = kst("00:05:00"))
        aggregations.rows = lastMinutes(43_200)

        // Skipped 는 연속 실패 기록을 지우지 않으므로 이미 저장된 날의 회차는 Success 다
        assertThat(job().run()).isEqualTo(JobResult.Success)
        assertThat(boxes.saveCalls).isZero()
        assertThat(aggregations.windows).isEmpty()
    }

    @Test
    fun `does not read full window when last minute missing`() {
        aggregations.rows = lastMinutes(43_200).drop(1)

        assertThat(job().run()).isEqualTo(JobResult.Skipped("box-not-ready"))
        assertThat(aggregations.windows).containsExactly(lastMinute to windowTo)
        assertThat(aggregations.units).containsOnly(AggregationUnit.MINUTE)
        assertThat(boxes.saveCalls).isZero()
    }

    @Test
    fun `saves computed box with window of previous 30 days`() {
        aggregations.rows = lastMinutes(34_560)

        assertThat(job().run()).isEqualTo(JobResult.Success)

        assertThat(aggregations.windows).containsExactly(lastMinute to windowTo, windowFrom to windowTo)
        val saved = boxes.saved.single()
        assertThat(saved.pair).isEqualTo(pair)
        assertThat(saved.boxDate).isEqualTo(day)
        assertThat(saved.windowFrom).isEqualTo(windowFrom)
        assertThat(saved.windowTo).isEqualTo(windowTo)
        assertThat(saved.sampleCount).isEqualTo(34_560)
        assertThat(saved.expectedCount).isEqualTo(43_200)
        assertThat(saved.computedAt).isEqualTo(kst("00:05:30"))
        assertThat(outbox.calls).isEmpty()
    }

    @Test
    fun `no alert before deadline`() {
        clock.set(kst("00:59:30"))
        aggregations.rows = lastMinutes(43_200).drop(1)
        assertThat(job().run()).isEqualTo(JobResult.Skipped("box-not-ready"))

        aggregations.rows = lastMinutes(34_559)
        assertThat(job().run()).isEqualTo(JobResult.Skipped("box-not-ready"))

        assertThat(outbox.calls).isEmpty()
    }

    @Test
    fun `alert after deadline for missing minute and for insufficient evidence`() {
        clock.set(kst("01:00:00"))
        aggregations.rows = lastMinutes(43_200).drop(1)
        assertThat(job().run()).isEqualTo(JobResult.Skipped("box-not-ready"))

        aggregations.rows = lastMinutes(34_559)
        assertThat(job().run()).isEqualTo(JobResult.Skipped("box-not-ready"))

        assertThat(outbox.calls).hasSize(2)
        outbox.calls.forEach { (signals, rows) ->
            assertThat(signals).isEmpty()
            assertThat(rows.map { it.eventKey }).containsOnly("box-unavailable.btc-bithumb-binance.2026-12-01")
            assertThat(rows.map { it.channel }).containsExactly(OwnerAlertChannel.DISCORD)
            assertThat(rows.single().discordRoute).isEqualTo(DiscordRoute(DiscordTarget.OPS, DiscordPush.SOUND))
        }
        assertThat(outbox.calls[0].second.single().body).contains("23:59 분봉 없음")
        assertThat(outbox.calls[1].second.single().body).contains("34559").contains("43200")
        assertThat(boxes.saveCalls).isZero()
    }

    @Test
    fun `late last minute after deadline still saves`() {
        clock.set(kst("01:10:30"))
        aggregations.rows = lastMinutes(43_200)

        assertThat(job().run()).isEqualTo(JobResult.Success)
        assertThat(boxes.saved).hasSize(1)
        assertThat(outbox.calls).isEmpty()
    }

    @Test
    fun `save conflict is success`() {
        boxes.saveResult = false
        aggregations.rows = lastMinutes(43_200)

        assertThat(job().run()).isEqualTo(JobResult.Success)
        assertThat(boxes.saveCalls).isEqualTo(1)
    }

    @Test
    fun `read and store exceptions are failures`() {
        aggregations.rows = lastMinutes(43_200)
        aggregations.failure = IllegalStateException("db down")
        assertThat(job().run()).isInstanceOf(JobResult.Failure::class.java)

        aggregations.failure = null
        boxes.findFailure = IllegalStateException("db down")
        assertThat(job().run()).isInstanceOf(JobResult.Failure::class.java)

        boxes.findFailure = null
        boxes.saveFailure = IllegalStateException("check violated")
        assertThat(job().run()).isInstanceOf(JobResult.Failure::class.java)

        boxes.saveFailure = null
        clock.set(kst("01:00:00"))
        aggregations.rows = lastMinutes(10)
        outbox.failure = IllegalStateException("db down")
        assertThat(job().run()).isInstanceOf(JobResult.Failure::class.java)
    }

    @Test
    fun `cancellation restores interrupt and is rethrown`() {
        aggregations.rows = lastMinutes(43_200)
        aggregations.failure = RuntimeException("wrapped", CancellationException("cancelled"))

        assertThrows<RuntimeException> { job().run() }
        assertThat(Thread.currentThread().isInterrupted).isTrue()
        assertThat(boxes.saveCalls).isZero()
    }

    private fun box(computedAt: Instant) = PremiumBox(
        pair = pair,
        boxDate = day,
        windowFrom = windowFrom,
        windowTo = windowTo,
        entry = BoxLevel(BigDecimal("0.30"), BigDecimal("1.000000")),
        mid = BoxLevel(BigDecimal("0.50"), BigDecimal("1.000000")),
        exit = BoxLevel(BigDecimal("0.80"), BigDecimal("1.000000")),
        high = BigDecimal("1.0000"),
        low = BigDecimal("1.0000"),
        sampleCount = 43_200,
        expectedCount = 43_200,
        computedAt = computedAt,
    )

    private fun MutableClock.set(at: Instant) = advance(Duration.between(instant(), at))

    /** `[from, to)` 안의 행만 돌려준다 — 포트 계약과 같다. 호출한 구간을 기록한다. */
    private class RecordingAggregations : PremiumAggregationReadPort {
        var rows: List<PremiumAggregationSnapshot> = emptyList()
        var failure: Exception? = null
        val windows = mutableListOf<Pair<Instant, Instant>>()
        val units = mutableListOf<AggregationUnit>()

        override fun read(pair: MarketPair, window: AggregationWindow, unit: AggregationUnit): List<PremiumAggregationSnapshot> {
            failure?.let { throw it }
            windows += window.from to window.to
            units += unit
            return rows.filter { it.pair == pair && it.observedAt >= window.from && it.observedAt < window.to }
                .sortedBy { it.observedAt }
        }
    }

    private class FakeBoxStore : PremiumBoxStore {
        var existing: PremiumBox? = null
        var saveResult = true
        var findFailure: Exception? = null
        var saveFailure: Exception? = null
        var finds = 0
        var saveCalls = 0
        val saved = mutableListOf<PremiumBox>()

        override fun find(pair: MarketPair, boxDate: LocalDate): PremiumBox? {
            findFailure?.let { throw it }
            finds++
            return existing?.takeIf { it.pair == pair && it.boxDate == boxDate }
        }

        override fun saveIfAbsent(box: PremiumBox): Boolean {
            saveCalls++
            saveFailure?.let { throw it }
            if (saveResult) saved += box
            return saveResult
        }

        override fun findRange(pair: MarketPair, from: LocalDate, to: LocalDate): List<PremiumBox> =
            (saved + listOfNotNull(existing))
                .filter { it.pair == pair && it.boxDate >= from && it.boxDate < to }
                .sortedBy { it.boxDate }
    }

    private class RecordingOutbox : OwnerAlertOutbox {
        var failure: Exception? = null
        val calls = mutableListOf<Pair<List<OwnerAlertSignalState>, List<AccountPnlMail>>>()

        override fun loadSignals(signalKeys: Collection<String>): Map<String, OwnerAlertSignalState> = emptyMap()

        override fun enqueue(signals: List<OwnerAlertSignalState>, rows: List<AccountPnlMail>): Boolean {
            failure?.let { throw it }
            calls += signals to rows
            return true
        }
    }
}
