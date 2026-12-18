package io.premiumspread.application.job.ownermarket

import io.mockk.every
import io.mockk.mockk
import io.premiumspread.application.common.JobExecutor
import io.premiumspread.application.common.JobResult
import io.premiumspread.application.job.premium.PremiumBackfillGate
import io.premiumspread.domain.accountpnl.AccountOpenEpisodeReadPort
import io.premiumspread.domain.accountpnl.AccountPnlLatest
import io.premiumspread.domain.accountpnl.AccountPnlMail
import io.premiumspread.domain.accountpnl.OpenEpisodeRef
import io.premiumspread.domain.accountpnl.OwnerAlertOutbox
import io.premiumspread.domain.accountpnl.OwnerAlertSignalState
import io.premiumspread.domain.aggregation.AggregationWindow
import io.premiumspread.domain.batch.BatchMarket
import io.premiumspread.domain.exchangerate.ExchangeRateSnapshot
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.owneralert.OwnerAlertChannels
import io.premiumspread.domain.owneralert.OwnerAlertRouting
import io.premiumspread.domain.ownermarket.BoxLevel
import io.premiumspread.domain.ownermarket.BoxSignalSettings
import io.premiumspread.domain.ownermarket.MarketAlertSettings
import io.premiumspread.domain.ownermarket.MarketWindows
import io.premiumspread.domain.ownermarket.PremiumBox
import io.premiumspread.domain.premium.PremiumAggregationSnapshot
import io.premiumspread.domain.premium.PremiumSnapshot
import io.premiumspread.domain.ticker.Currency
import io.premiumspread.domain.ticker.Quote
import io.premiumspread.domain.ticker.Symbol
import io.premiumspread.testing.MutableClock
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * 백필 게이트가 30분 관측에 기대는 알림을 묶는지 본다 (#195 AC7, design D3-A).
 * 게이트 자체의 열림 규칙(성공 정리에서만 open, 30분 degraded)도 여기서 본다.
 */
class BackfillGateAlertTest {
    private val zone = ZoneId.of("Asia/Seoul")
    private val btc = Symbol("BTC")
    private val pair = MarketPair.default(btc)
    private val market = BatchMarket(pair, Quote.coin(btc, Currency.KRW), Quote.coin(btc, Currency.USD), Currency.USD, Currency.KRW)
    private val routing = OwnerAlertRouting(OwnerAlertChannels(email = true, discord = true))
    private val executor = mockk<JobExecutor>()

    init {
        every { executor.execute(any(), any()) } answers { secondArg<() -> JobResult>().invoke() }
    }

    @AfterEach
    fun clearInterrupt() {
        Thread.interrupted()
    }


    // ---- 게이트 열림 규칙 ----

    @Test
    fun `게이트는 open 전에는 닫혀 있고 기동 후 30분이 지나야 degraded 로 열린다`() {
        val clock = MutableClock(Instant.parse("2026-12-01T00:00:00Z"))
        val gate = PremiumBackfillGate(clock, Duration.ofMinutes(30), initiallyOpen = false)

        assertThat(gate.isOpen()).isFalse()
        clock.advance(Duration.ofMinutes(29).plusSeconds(59))
        assertThat(gate.isOpen()).isFalse()
        clock.advance(Duration.ofSeconds(1))
        assertThat(gate.isOpen()).isTrue()
    }

    @Test
    fun `게이트는 open 하면 바로 열리고 initiallyOpen 이면 처음부터 열려 있다`() {
        val clock = MutableClock(Instant.parse("2026-12-01T00:00:00Z"))
        val gate = PremiumBackfillGate(clock, Duration.ofMinutes(30), initiallyOpen = false)

        gate.open()

        assertThat(gate.isOpen()).isTrue()
        assertThat(PremiumBackfillGate(clock, Duration.ofMinutes(30), initiallyOpen = true).isOpen()).isTrue()
        assertThat(PremiumBackfillGate.OPEN.isOpen()).isTrue()
    }

    // ---- OwnerMarketSignalJob: 일일 요약·박스 정시 보고 ----

    /** 2026-10-29 09:00:30 KST — 일일 요약과 9시 정시 보고가 모두 나가는 회차. */
    private val signalClock = MutableClock(Instant.parse("2026-10-29T00:00:30Z"))
    private val rate = BigDecimal("1.00")
    private val store = FakeOwnerMarketAlertStore()
    private val boxDate = LocalDate.of(2026, 10, 29)
    private val boxes = FakePremiumBoxStore { _, date -> box(boxDate).takeIf { it.boxDate == date } }

    private fun bucket(at: Instant) = PremiumAggregationSnapshot(pair, rate, rate, rate, rate, rate, 1, at, BigDecimal("1385.20"))

    private fun buckets(window: AggregationWindow, step: Duration): List<PremiumAggregationSnapshot> =
        generateSequence(window.from) { it.plus(step) }.takeWhile { it < window.to }.map(::bucket).toList()

    private fun box(date: LocalDate) = PremiumBox(
        pair, date, Instant.parse("2026-09-28T15:00:00Z"), Instant.parse("2026-10-28T15:00:00Z"),
        BoxLevel(BigDecimal("0.30"), BigDecimal("2.0")), BoxLevel(BigDecimal("0.50"), BigDecimal("2.5")),
        BoxLevel(BigDecimal("0.80"), BigDecimal("3.0")), BigDecimal("4"), BigDecimal("1"), 100, 100,
        Instant.parse("2026-10-28T21:00:00Z"),
    )

    private fun signalJob(gate: PremiumBackfillGate) = OwnerMarketSignalJob(
        premiums = FakePremiumRead {
            PremiumSnapshot(
                pair = pair,
                premiumRate = rate,
                koreaPrice = BigDecimal("100"),
                foreignPrice = BigDecimal("1"),
                foreignPriceInKrw = BigDecimal("99"),
                fxRate = BigDecimal("1385.20"),
                observedAt = signalClock.instant().minusSeconds(1),
            )
        },
        aggregations = FakeAggregationRead(
            minutes = { buckets(MarketWindows.of(signalClock.instant(), zone).minutes, Duration.ofMinutes(1)) },
            hours = { buckets(MarketWindows.of(signalClock.instant(), zone).hours, Duration.ofHours(1)) },
            day = { listOf(bucket(MarketWindows.of(signalClock.instant(), zone).previousDay.from)) },
        ),
        fx = FakeFxRead { ExchangeRateSnapshot("USD", "KRW", BigDecimal("1385.20"), signalClock.instant()) },
        pnlLatest = FakeAccountPnlLatest {
            AccountPnlLatest(true, BigDecimal("1.5"), BigDecimal("150000"), signalClock.instant())
        },
        market = { market },
        store = store,
        routing = routing,
        executor = executor,
        clock = signalClock,
        settings = MarketAlertSettings(),
        zone = zone,
        boxSignal = BoxSignalSource(boxes, BoxSignalSettings()),
        openEpisodes = AccountOpenEpisodeReadPort { OpenEpisodeRef(1, Instant.parse("2026-10-28T00:00:00Z")) },
        backfillGate = gate,
    )

    private fun summaryRows() = store.rows.filter { it.eventKey.contains("daily-summary") }

    private fun hourlyRows() = store.rows.filter { it.eventKey.contains(".box-hourly.") }

    private fun gatedStates() = store.states.keys.filter { it.endsWith(".daily-summary") || it.endsWith(".box-hourly") }

    @Test
    fun `게이트가 닫혀 있으면 일일 요약과 박스 정시 보고 행과 상태를 만들지 않고 열린 다음 회차에 둘 다 나간다`() {
        val gate = PremiumBackfillGate(signalClock, Duration.ofMinutes(30), initiallyOpen = false)
        val job = signalJob(gate)

        assertThat(job.run()).isEqualTo(JobResult.Success)
        assertThat(summaryRows()).isEmpty()
        assertThat(hourlyRows()).isEmpty()
        assertThat(gatedStates()).isEmpty()

        gate.open()
        signalClock.advance(Duration.ofSeconds(30))
        assertThat(job.run()).isEqualTo(JobResult.Success)

        assertThat(summaryRows()).isNotEmpty()
        assertThat(hourlyRows()).isNotEmpty()
        assertThat(gatedStates()).hasSize(2)
    }

    @Test
    fun `게이트가 열려 있으면 같은 회차에 일일 요약과 박스 정시 보고가 나간다`() {
        assertThat(signalJob(PremiumBackfillGate.OPEN).run()).isEqualTo(JobResult.Success)

        assertThat(summaryRows()).isNotEmpty()
        assertThat(hourlyRows()).isNotEmpty()
    }

    // ---- PremiumBoxBaselineJob: 마감 뒤 BOX_UNAVAILABLE ----

    private val boxDay = LocalDate.of(2026, 12, 1)
    private fun kst(time: String): Instant = boxDay.atTime(LocalTime.parse(time)).atZone(zone).toInstant()

    private val outbox = object : OwnerAlertOutbox {
        val calls = mutableListOf<List<AccountPnlMail>>()

        override fun loadSignals(signalKeys: Collection<String>): Map<String, OwnerAlertSignalState> = emptyMap()

        override fun enqueue(signals: List<OwnerAlertSignalState>, rows: List<AccountPnlMail>): Boolean {
            calls += rows
            return true
        }
    }

    private fun baselineJob(clock: MutableClock, gate: PremiumBackfillGate) = PremiumBoxBaselineJob(
        // 분봉이 하나도 없다 — 23:59 분봉 없음으로 계산할 수 없다
        aggregations = FakeAggregationRead(minutes = { emptyList() }, hours = { emptyList() }, day = { emptyList() }),
        market = { market },
        boxes = FakePremiumBoxStore { _, _ -> null },
        outbox = outbox,
        routing = routing,
        executor = executor,
        clock = clock,
        zone = zone,
        backfillGate = gate,
    )

    @Test
    fun `게이트가 닫혀 있으면 마감 뒤에도 BOX_UNAVAILABLE 을 넣지 않고 열린 다음 회차에 넣는다`() {
        val clock = MutableClock(kst("00:40:00"))
        val gate = PremiumBackfillGate(clock, Duration.ofMinutes(30), initiallyOpen = false)
        val job = baselineJob(clock, gate)
        clock.set(kst("01:00:00"))
        // 기동 후 20분 — degraded 로도 열리지 않았다
        assertThat(gate.isOpen()).isFalse()

        assertThat(job.run()).isEqualTo(JobResult.Skipped(PremiumBoxBaselineJob.NOT_READY))
        assertThat(outbox.calls).isEmpty()

        gate.open()
        clock.advance(Duration.ofMinutes(1))
        assertThat(job.run()).isEqualTo(JobResult.Skipped(PremiumBoxBaselineJob.NOT_READY))
        assertThat(outbox.calls).hasSize(1)
        assertThat(outbox.calls.single().map { it.eventKey }).allMatch { it.startsWith("box-unavailable.") }
    }

    @Test
    fun `게이트가 degraded 로 열리면 마감 뒤 BOX_UNAVAILABLE 을 넣는다`() {
        val clock = MutableClock(kst("00:20:00"))
        val gate = PremiumBackfillGate(clock, Duration.ofMinutes(30), initiallyOpen = false)
        val job = baselineJob(clock, gate)
        clock.set(kst("01:00:00"))

        assertThat(job.run()).isEqualTo(JobResult.Skipped(PremiumBoxBaselineJob.NOT_READY))
        assertThat(outbox.calls).hasSize(1)
    }
}
