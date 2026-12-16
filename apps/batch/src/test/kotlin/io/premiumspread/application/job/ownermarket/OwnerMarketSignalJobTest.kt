package io.premiumspread.application.job.ownermarket

import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.premiumspread.application.common.JobConfig
import io.premiumspread.application.common.JobExecutor
import io.premiumspread.application.common.JobResult
import io.premiumspread.application.job.ownermarket.BoxSignalSource
import io.premiumspread.application.notification.owneralert.MutableClock
import io.premiumspread.domain.accountpnl.AccountOpenEpisodeReadPort
import io.premiumspread.domain.accountpnl.AccountPnlLatest
import io.premiumspread.domain.accountpnl.OpenEpisodeRef
import io.premiumspread.domain.aggregation.AggregationUnit
import io.premiumspread.domain.aggregation.AggregationWindow
import io.premiumspread.domain.batch.BatchMarket
import io.premiumspread.domain.exchangerate.ExchangeRateSnapshot
import io.premiumspread.domain.job.JobId
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.owneralert.DiscordPush
import io.premiumspread.domain.owneralert.DiscordRoute
import io.premiumspread.domain.owneralert.DiscordTarget
import io.premiumspread.domain.owneralert.OwnerAlertChannel
import io.premiumspread.domain.owneralert.OwnerAlertChannels
import io.premiumspread.domain.owneralert.OwnerAlertKind
import io.premiumspread.domain.owneralert.OwnerAlertRouteOverride
import io.premiumspread.domain.owneralert.OwnerAlertRouting
import io.premiumspread.domain.ownermarket.BoxLevel
import io.premiumspread.domain.ownermarket.BoxSignalSettings
import io.premiumspread.domain.ownermarket.MarketAlertSettings
import io.premiumspread.domain.ownermarket.PremiumBox
import io.premiumspread.domain.ownermarket.MarketAlertState
import io.premiumspread.domain.ownermarket.MarketDirection
import io.premiumspread.domain.ownermarket.MarketKeys
import io.premiumspread.domain.ownermarket.MarketWindows
import io.premiumspread.domain.ownermarket.PremiumZone
import io.premiumspread.domain.ownermarket.ThresholdBaseline
import io.premiumspread.domain.premium.PremiumAggregationSnapshot
import io.premiumspread.domain.premium.PremiumSnapshot
import io.premiumspread.domain.ticker.Currency
import io.premiumspread.domain.ticker.Exchange
import io.premiumspread.domain.ticker.Quote
import io.premiumspread.domain.ticker.Symbol
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.CancellationException

/** owner 시장 신호 Job (design §7.4, dod AC12). */
@ExtendWith(OutputCaptureExtension::class)
class OwnerMarketSignalJobTest {
    private val zone = ZoneId.of("Asia/Seoul")

    /** 2026-10-29 06:00 KST - 요약 시각(09시) 전이다. */
    private val start = Instant.parse("2026-10-28T21:00:00Z")
    private val clock = MutableClock(start)
    private val btc = Symbol("BTC")
    private val pair = MarketPair.default(btc)
    private val pairKey = "btc-bithumb-binance"
    private var batchMarket = market(Currency.USD, Currency.KRW)
    private var marketFailure: Exception? = null
    private var routing = OwnerAlertRouting(OwnerAlertChannels(email = true, discord = true))
    private var settings = MarketAlertSettings()

    /** 현재값·집계가 모두 이 값이다(평평한 시장). */
    private var rate = BigDecimal("1.00")
    private var fullMinutes = true
    private val store = FakeOwnerMarketAlertStore()
    private val premiums = FakePremiumRead { snapshot(rate, clock.instant().minusSeconds(1), pair) }
    private val aggregations = FakeAggregationRead(
        minutes = { buckets(MarketWindows.of(clock.instant(), zone).minutes, Duration.ofMinutes(1)) },
        hours = { buckets(MarketWindows.of(clock.instant(), zone).hours, Duration.ofHours(1)) },
        day = { listOf(bucket(MarketWindows.of(clock.instant(), zone).previousDay.from)) },
    )
    private val fx = FakeFxRead { ExchangeRateSnapshot("USD", "KRW", BigDecimal("1385.20"), clock.instant()) }
    private val pnl = FakeAccountPnlLatest { AccountPnlLatest(false, null, null, clock.instant()) }
    private val executor = mockk<JobExecutor>()
    private val configSlot = slot<JobConfig>()

    init {
        every { executor.execute(capture(configSlot), any()) } answers { secondArg<() -> JobResult>().invoke() }
    }

    private fun market(fxBase: Currency, fxQuote: Currency) = BatchMarket(
        MarketPair.default(btc),
        Quote.coin(btc, Currency.KRW),
        Quote.coin(btc, Currency.USD),
        fxBase,
        fxQuote,
    )

    private fun job() = OwnerMarketSignalJob(
        premiums,
        aggregations,
        fx,
        pnl,
        { marketFailure?.let { throw it } ?: batchMarket },
        store,
        routing,
        executor,
        clock,
        settings,
    )

    private fun snapshot(value: BigDecimal, observedAt: Instant, forPair: MarketPair) = PremiumSnapshot(
        pair = forPair,
        premiumRate = value,
        koreaPrice = BigDecimal("100"),
        foreignPrice = BigDecimal("1"),
        foreignPriceInKrw = BigDecimal("99"),
        fxRate = BigDecimal("1385.20"),
        observedAt = observedAt,
    )

    private fun bucket(at: Instant) = PremiumAggregationSnapshot(
        pair, rate, rate, rate, rate, rate, 1, at, BigDecimal("1385.20"),
    )

    private fun buckets(window: AggregationWindow, step: Duration): List<PremiumAggregationSnapshot> {
        val all = generateSequence(window.from) { it.plus(step) }.takeWhile { it < window.to }.toList()
        val used = if (fullMinutes || step != Duration.ofMinutes(1)) all else all.takeLast(PARTIAL_MINUTES)
        return used.map(::bucket)
    }

    private fun key(name: String) = "market.$pairKey.$name"

    /** 기본 경로가 꺼진 종류(PREMIUM_SWING/PREMIUM_NEW_EXTREME)를 override 로 MARKET Discord 에 켠다. */
    private fun routeOffByDefaultKindsToMarket(vararg kinds: OwnerAlertKind) {
        routing = OwnerAlertRouting(
            OwnerAlertChannels(email = true, discord = true),
            kinds.associateWith { OwnerAlertRouteOverride(discordTarget = DiscordTarget.MARKET) },
        )
    }

    private fun fail(message: String = "secret-detail") = IllegalStateException(message)

    @Test
    fun `(a) 변화 없으면 enqueue 0회이고 Success 다`() {
        assertThat(job().run()).isEqualTo(JobResult.Success)

        assertThat(configSlot.captured.jobId).isEqualTo(JobId.OWNER_MARKET_SIGNAL)
        assertThat(store.enqueueCalls).isZero()
        assertThat(store.states).isEmpty()
    }

    @Test
    fun `(b) 급등이어도 기본 경로가 꺼져 있으면 행 0개이고 swing-up 상태만 저장한다`() {
        fullMinutes = false
        rate = BigDecimal("1.00")
        premiums.next = { snapshot(BigDecimal("1.60"), clock.instant().minusSeconds(1), pair) }

        assertThat(job().run()).isEqualTo(JobResult.Success)

        assertThat(store.rows).isEmpty()
        val state = store.states.values.single()
        assertThat(state.signalKey).isEqualTo(key("swing-up"))
        assertThat(state.alertKind).isEqualTo(OwnerAlertKind.PREMIUM_SWING)
        assertThat(state.lastNotifiedAt).isEqualTo(start)
    }

    @Test
    fun `(b') PREMIUM_SWING override discordTarget MARKET 이면 Discord MARKET SOUND 1행, 메일 없음, swing-up 상태`() {
        routeOffByDefaultKindsToMarket(OwnerAlertKind.PREMIUM_SWING)
        fullMinutes = false
        rate = BigDecimal("1.00")
        premiums.next = { snapshot(BigDecimal("1.60"), clock.instant().minusSeconds(1), pair) }

        assertThat(job().run()).isEqualTo(JobResult.Success)

        val row = store.rows.single()
        assertThat(row.channel).isEqualTo(OwnerAlertChannel.DISCORD)
        assertThat(row.discordRoute).isEqualTo(DiscordRoute(DiscordTarget.MARKET, DiscordPush.SOUND))
        assertThat(row.eventKey).isEqualTo("owner-market.$pairKey.swing-up.${start.toEpochMilli()}")
        val state = store.states.values.single()
        assertThat(state.signalKey).isEqualTo(key("swing-up"))
        assertThat(state.alertKind).isEqualTo(OwnerAlertKind.PREMIUM_SWING)
        assertThat(state.lastNotifiedAt).isEqualTo(start)
    }

    @Test
    fun `(c) 쿨다운 안 재조건은 0회이고 30분 뒤는 새 eventKey 행이다`() {
        routeOffByDefaultKindsToMarket(OwnerAlertKind.PREMIUM_SWING)
        fullMinutes = false
        premiums.next = { snapshot(BigDecimal("1.60"), clock.instant().minusSeconds(1), pair) }
        val job = job()
        job.run()

        clock.advance(Duration.ofMinutes(30).minusSeconds(1))
        assertThat(job.run()).isEqualTo(JobResult.Success)
        assertThat(store.enqueueCalls).isEqualTo(1)

        clock.advance(Duration.ofSeconds(1))
        assertThat(job.run()).isEqualTo(JobResult.Success)
        assertThat(store.enqueueCalls).isEqualTo(2)
        assertThat(store.rows.map { it.eventKey }).containsExactly(
            "owner-market.$pairKey.swing-up.${start.toEpochMilli()}",
            "owner-market.$pairKey.swing-up.${clock.instant().toEpochMilli()}",
        )
    }

    @Test
    fun `(d) 24h 신고가여도 기본 경로가 꺼져 있으면 행 0개이고 상태 2개만 저장한다`() {
        premiums.next = { snapshot(BigDecimal("1.20"), clock.instant().minusSeconds(1), pair) }

        assertThat(job().run()).isEqualTo(JobResult.Success)

        assertThat(store.rows).isEmpty()
        assertThat(store.states.keys).containsExactlyInAnyOrder(key("extreme-24h-high"), key("extreme-1h-high"))
    }

    @Test
    fun `(d') PREMIUM_NEW_EXTREME override discordTarget MARKET 이면 Discord 1행과 상태 2개`() {
        routeOffByDefaultKindsToMarket(OwnerAlertKind.PREMIUM_NEW_EXTREME)
        premiums.next = { snapshot(BigDecimal("1.20"), clock.instant().minusSeconds(1), pair) }

        assertThat(job().run()).isEqualTo(JobResult.Success)

        val row = store.rows.single()
        assertThat(row.channel).isEqualTo(OwnerAlertChannel.DISCORD)
        assertThat(row.discordRoute).isEqualTo(DiscordRoute(DiscordTarget.MARKET, DiscordPush.SOUND))
        assertThat(row.eventKey).isEqualTo("owner-market.$pairKey.extreme-24h-high.${start.toEpochMilli()}")
        assertThat(store.states.keys).containsExactlyInAnyOrder(key("extreme-24h-high"), key("extreme-1h-high"))
    }

    @Test
    fun `(e) 기준선 env 가 없으면 threshold key 를 load 하지 않는다`() {
        job().run()

        val keys = store.loadedKeys.single()
        assertThat(keys).hasSize(7)
        assertThat(keys).noneMatch { it.endsWith(".threshold") }
        assertThat(keys).contains(key("swing-up"), key("swing-down"), key("daily-summary"))
    }

    @Test
    fun `(e) 기준선 U=3_0 이면 첫 회차 3_5 는 행 0 상태 1, 이후 2_8 2_95 3_0 에서 UPPER 행 1`() {
        settings = MarketAlertSettings(upperThreshold = BigDecimal("3.0"))
        val job = job()
        fun step(value: String) {
            rate = BigDecimal(value)
            premiums.next = { snapshot(rate, clock.instant().minusSeconds(1), pair) }
            clock.advance(Duration.ofSeconds(30))
            job.run()
        }

        step("3.5")
        assertThat(store.rows).isEmpty()
        assertThat(store.states.keys).containsExactly(key("threshold"))
        assertThat(store.loadedKeys.first()).contains(key("threshold"))

        step("2.8")
        step("2.95")
        assertThat(store.rows).isEmpty()

        step("3.0")
        val row = store.rows.single()
        assertThat(row.discordRoute).isEqualTo(DiscordRoute(DiscordTarget.MARKET, DiscordPush.SOUND))
        assertThat(row.eventKey).startsWith("owner-market.$pairKey.threshold-upper.")
    }

    @Test
    fun `(f) 09시 회차는 요약 Discord 1행이고 메일은 없고, 같은 날 다음 회차는 0행`() {
        batchMarket = market(Currency.KRW, Currency.USD)
        clock.advance(Duration.ofHours(3))
        val job = job()

        assertThat(job.run()).isEqualTo(JobResult.Success)

        assertThat(store.rows.map { it.channel }).containsExactly(OwnerAlertChannel.DISCORD)
        assertThat(store.rows.single().discordRoute).isEqualTo(DiscordRoute(DiscordTarget.MARKET, DiscordPush.SILENT))
        assertThat(store.rows.map { it.eventKey }.toSet())
            .containsExactly("owner-market.$pairKey.daily-summary.2026-10-28")
        assertThat(store.states.keys).containsExactly(key("daily-summary"))

        clock.advance(Duration.ofSeconds(30))
        assertThat(job.run()).isEqualTo(JobResult.Success)
        assertThat(store.rows).hasSize(1)
        assertThat(store.enqueueCalls).isEqualTo(1)
    }

    @Test
    fun `(f') DAILY_SUMMARY email override 이면 EMAIL 행 본문이 BatchMarket 의 fxBase fxQuote 를 쓴다`() {
        routing = OwnerAlertRouting(
            OwnerAlertChannels(email = true, discord = true),
            mapOf(OwnerAlertKind.DAILY_SUMMARY to OwnerAlertRouteOverride(email = true)),
        )
        batchMarket = market(Currency.KRW, Currency.USD)
        clock.advance(Duration.ofHours(3))

        assertThat(job().run()).isEqualTo(JobResult.Success)

        assertThat(store.rows.map { it.channel }).containsExactly(OwnerAlertChannel.EMAIL, OwnerAlertChannel.DISCORD)
        assertThat(store.rows.first().body).contains("KRW/USD")
    }

    @Test
    fun `(f) 08시59분59초 회차는 요약 입력을 읽지 않는다`() {
        clock.advance(Duration.ofHours(3).minusSeconds(1))

        assertThat(job().run()).isEqualTo(JobResult.Success)

        assertThat(aggregations.calls).doesNotContain(AggregationUnit.DAY)
        assertThat(fx.calls).isZero()
        assertThat(pnl.finds).isZero()
        assertThat(store.rows).isEmpty()
    }

    private fun summaryRun(breakSource: () -> Unit, source: String, output: CapturedOutput) {
        routeOffByDefaultKindsToMarket(OwnerAlertKind.PREMIUM_SWING)
        clock.advance(Duration.ofHours(3))
        fullMinutes = false
        premiums.next = { snapshot(BigDecimal("1.60"), clock.instant().minusSeconds(1), pair) }
        breakSource()
        val job = job()

        assertThat(job.run()).isEqualTo(JobResult.Success)

        assertThat(store.rows.map { it.eventKey }).allMatch { it.contains("swing-up") }
        assertThat(store.states.keys).containsExactly(key("swing-up"))
        assertThat(output.all).contains("Owner market observation failed: source=$source, error=IllegalStateException")

        aggregations.day = { listOf(bucket(MarketWindows.of(clock.instant(), zone).previousDay.from)) }
        fx.next = { ExchangeRateSnapshot("USD", "KRW", BigDecimal("1385.20"), clock.instant()) }
        pnl.latest = { null }
        clock.advance(Duration.ofSeconds(30))
        assertThat(job.run()).isEqualTo(JobResult.Success)

        assertThat(store.rows.filter { it.eventKey.contains("daily-summary") }).hasSize(1)
        assertThat(store.states.keys).contains(key("daily-summary"))
    }

    @Test
    fun `(g) 전일 집계 읽기 예외면 요약만 보류되고 다음 회차에 1통`(output: CapturedOutput) =
        summaryRun({ aggregations.day = { throw fail() } }, "day", output)

    @Test
    fun `(g) 환율 읽기 예외면 요약만 보류되고 다음 회차에 1통`(output: CapturedOutput) =
        summaryRun({ fx.next = { throw fail() } }, "fx", output)

    @Test
    fun `(g) 실계정 읽기 예외면 요약만 보류되고 다음 회차에 1통`(output: CapturedOutput) =
        summaryRun({ pnl.latest = { throw fail() } }, "pnl", output)

    @Test
    fun `(h) 현재값 없음 11초 지남 다른 pair 는 현재값 의존 신호가 0행이고 상태 무변경`() {
        settings = MarketAlertSettings(upperThreshold = BigDecimal("3.0"))
        val other = MarketPair(btc, Exchange.UPBIT, Exchange.BINANCE)
        val cases = listOf<() -> PremiumSnapshot?>(
            { null },
            { snapshot(BigDecimal("9.00"), clock.instant().minusSeconds(11), pair) },
            { snapshot(BigDecimal("9.00"), clock.instant().minusSeconds(1), other) },
        )
        cases.forEach { case ->
            premiums.next = { case() }
            assertThat(job().run()).isEqualTo(JobResult.Success)
        }

        assertThat(store.rows).isEmpty()
        assertThat(store.states).isEmpty()
        assertThat(store.enqueueCalls).isZero()
    }

    @Test
    fun `(h) 분 읽기 예외면 급변 1h 24h 가 모두 빠진다`(output: CapturedOutput) {
        premiums.next = { snapshot(BigDecimal("1.60"), clock.instant().minusSeconds(1), pair) }
        aggregations.minutes = { throw fail() }

        assertThat(job().run()).isEqualTo(JobResult.Success)

        assertThat(store.rows).isEmpty()
        assertThat(store.enqueueCalls).isZero()
        assertThat(output.all).contains("Owner market observation failed: source=minutes, error=IllegalStateException")
    }

    @Test
    fun `(h) 시 읽기 예외면 24h 만 빠지고 1h 는 판정한다`(output: CapturedOutput) {
        routeOffByDefaultKindsToMarket(OwnerAlertKind.PREMIUM_NEW_EXTREME)
        premiums.next = { snapshot(BigDecimal("1.20"), clock.instant().minusSeconds(1), pair) }
        aggregations.hours = { throw fail() }

        assertThat(job().run()).isEqualTo(JobResult.Success)

        assertThat(store.rows.single().eventKey).isEqualTo("owner-market.$pairKey.extreme-1h-high.${start.toEpochMilli()}")
        assertThat(store.states.keys).containsExactly(key("extreme-1h-high"))
        assertThat(output.all).contains("Owner market observation failed: source=hours, error=IllegalStateException")
    }

    @Test
    fun `(i) 새 Job 인스턴스도 저장된 쿨다운을 유지한다`() {
        routeOffByDefaultKindsToMarket(OwnerAlertKind.PREMIUM_SWING)
        fullMinutes = false
        premiums.next = { snapshot(BigDecimal("1.60"), clock.instant().minusSeconds(1), pair) }
        job().run()

        clock.advance(Duration.ofMinutes(5))
        assertThat(job().run()).isEqualTo(JobResult.Success)

        assertThat(store.enqueueCalls).isEqualTo(1)
        assertThat(store.rows).hasSize(1)
    }

    @Test
    fun `(j) load 예외와 defaultMarket 예외는 Failure 다`(output: CapturedOutput) {
        val loadFailure = fail("db down")
        store.loadFailure = loadFailure
        assertThat(job().run()).isEqualTo(JobResult.Failure(loadFailure))
        assertThat(output.all).contains("Owner market signal store failed during load")

        store.loadFailure = null
        val marketError = fail("no market")
        marketFailure = marketError
        assertThat(job().run()).isEqualTo(JobResult.Failure(marketError))
        assertThat(output.all).contains("Owner market signal store failed during defaultMarket")
    }

    private fun swingScenario() {
        fullMinutes = false
        premiums.next = { snapshot(BigDecimal("1.60"), clock.instant().minusSeconds(1), pair) }
    }

    @Test
    fun `(j) enqueue 예외면 Failure 다`(output: CapturedOutput) {
        swingScenario()
        val failure = fail("db down")
        store.nextEnqueueFailure = failure

        assertThat(job().run()).isEqualTo(JobResult.Failure(failure))
        assertThat(output.all).contains("Owner market signal store failed during enqueue")
    }

    @Test
    fun `(j) enqueue false 면 Skipped state-version-conflict 다`(output: CapturedOutput) {
        swingScenario()
        store.nextEnqueueConflict = true

        assertThat(job().run()).isEqualTo(JobResult.Skipped("state-version-conflict"))
        assertThat(store.enqueueCalls).isEqualTo(1)
        assertThat(output.all).contains("Skipped owner market signal: signal state version changed by another run")
    }

    @Test
    fun `(j) 저장 전 interrupt 면 Skipped cancelled 이고 쓰지 않는다`(output: CapturedOutput) {
        swingScenario()
        premiums.next = {
            Thread.currentThread().interrupt()
            snapshot(BigDecimal("1.60"), clock.instant().minusSeconds(1), pair)
        }

        try {
            assertThat(job().run()).isEqualTo(JobResult.Skipped("cancelled"))
            assertThat(store.enqueueCalls).isZero()
            assertThat(output.all).contains("Owner market signal was cancelled before saving state")
        } finally {
            Thread.interrupted()
        }
    }

    @Test
    fun `(k) 원천이 InterruptedException 을 감싸 던지면 다시 던지고 interrupt 를 세우며 쓰지 않는다`() {
        swingScenario()
        val failure = RuntimeException(InterruptedException())
        aggregations.hours = { throw failure }

        try {
            val thrown = assertThrows<RuntimeException> { job().run() }

            assertThat(thrown).isSameAs(failure)
            assertThat(Thread.currentThread().isInterrupted).isTrue()
            assertThat(store.enqueueCalls).isZero()
        } finally {
            Thread.interrupted()
        }
    }

    @Test
    fun `(k) 요약 입력의 CancellationException 도 다시 던진다`() {
        clock.advance(Duration.ofHours(3))
        val failure = CancellationException("cancelled")
        fx.next = { throw failure }

        try {
            val thrown = assertThrows<CancellationException> { job().run() }

            assertThat(thrown).isSameAs(failure)
            assertThat(Thread.currentThread().isInterrupted).isTrue()
            assertThat(store.enqueueCalls).isZero()
        } finally {
            Thread.interrupted()
        }
    }

    @Test
    fun `(l) EMAIL_ONLY 면 4종 모두 EMAIL 1행이다`() {
        routing = OwnerAlertRouting.EMAIL_ONLY
        settings = MarketAlertSettings(upperThreshold = BigDecimal("3.0"))
        clock.advance(Duration.ofHours(3))
        store.states[key("threshold")] = MarketAlertState(
            key("threshold"),
            OwnerAlertKind.PREMIUM_THRESHOLD_CROSSED,
            null,
            PremiumZone.BETWEEN,
            ThresholdBaseline(BigDecimal("3.0"), null, BigDecimal("0.1")),
            null,
            1,
        )
        premiums.next = { snapshot(BigDecimal("3.20"), clock.instant().minusSeconds(1), pair) }

        assertThat(job().run()).isEqualTo(JobResult.Success)

        assertThat(store.rows.map { it.channel }.toSet()).containsExactly(OwnerAlertChannel.EMAIL)
        assertThat(store.rows.map { it.eventKey.substringAfter("$pairKey.").substringBeforeLast('.') }.toSet())
            .contains("swing-up", "threshold-upper", "extreme-24h-high")
        assertThat(store.rows.map { it.eventKey }).anyMatch { it.contains("daily-summary") }
        assertThat(store.rows).hasSize(4)
    }

    @Test
    fun `(m) 로그에 주소 예외 메시지 수치 금액이 없다`(output: CapturedOutput) {
        clock.advance(Duration.ofHours(3))
        fullMinutes = false
        rate = BigDecimal("1.00")
        premiums.next = { snapshot(BigDecimal("2.50"), clock.instant().minusSeconds(1), pair) }
        val secret = "secret-detail owner@example.test https://discord.example.test/api/webhooks/1/x"
        pnl.latest = { throw fail(secret) }
        aggregations.hours = { throw fail(secret) }

        assertThat(job().run()).isEqualTo(JobResult.Success)

        assertThat(output.all).contains("Owner market alert decided: kind=PREMIUM_SWING, eventKey=owner-market.")
        assertThat(output.all).contains("source=pnl, error=IllegalStateException")
        assertThat(output.all).doesNotContain("example.test", "@", "secret-detail", "2.50", "원")
    }

    @Test
    fun `상태 key 는 MarketKeys 와 같다`() {
        job().run()

        assertThat(store.loadedKeys.single()).contains(
            MarketKeys.swing(pairKey, MarketDirection.UP),
            MarketKeys.dailySummary(pairKey),
        )
    }

    // ---- 박스 신호 (#161 AC3·AC4 의 단위 수준) ----

    private val boxDate = java.time.LocalDate.of(2026, 10, 29)
    private var box: PremiumBox? = box(boxDate)
    private val boxes = FakePremiumBoxStore { _, date -> box?.takeIf { it.boxDate == date } }

    private fun box(date: java.time.LocalDate) = PremiumBox(
        pair, date, Instant.parse("2026-09-28T15:00:00Z"), Instant.parse("2026-10-28T15:00:00Z"),
        BoxLevel(BigDecimal("0.30"), BigDecimal("2.0")), BoxLevel(BigDecimal("0.50"), BigDecimal("2.5")),
        BoxLevel(BigDecimal("0.80"), BigDecimal("3.0")), BigDecimal("4"), BigDecimal("1"), 100, 100, start,
    )

    private fun boxJob() = OwnerMarketSignalJob(
        premiums, aggregations, fx, pnl, { batchMarket }, store, routing, executor, clock, settings,
        boxSignal = BoxSignalSource(boxes, BoxSignalSettings()),
    )

    private fun boxStates() = store.states.keys.filter { ".box-" in it && "box-hourly" !in it }

    private fun boxRows() = store.rows.filter { it.eventKey.contains(".box-") && !it.eventKey.contains(".box-hourly.") }

    @Test
    fun `박스 정상 - 직전 분봉 close 가 P30 미만이고 포지션 없음이면 진입 행과 상태가 생긴다`() {
        pnl.latest = { AccountPnlLatest(false, null, null, clock.instant().minusSeconds(10)) }

        assertThat(boxJob().run()).isEqualTo(JobResult.Success)

        assertThat(boxStates()).containsExactly(key("box-entry"), key("box-approach"))
        val rows = boxRows()
        assertThat(rows).isNotEmpty()
        assertThat(rows).allMatch { ".box-entry." in it.eventKey }
        assertThat(rows.single { it.channel == OwnerAlertChannel.DISCORD }.eventKey)
            .endsWith(".box-entry.${MarketWindows.of(clock.instant(), zone).minutes.to.minusSeconds(60).epochSecond}")
    }

    @Test
    fun `박스 - 포지션 모름(없음 또는 읽기 실패 또는 오래됨)이면 박스 상태와 행이 0이다`() {
        listOf<() -> AccountPnlLatest?>(
            { null },
            { throw fail() },
            { AccountPnlLatest(false, null, null, clock.instant().minusSeconds(301)) },
        ).forEach { latest ->
            pnl.latest = latest
            assertThat(boxJob().run()).isEqualTo(JobResult.Success)
            assertThat(boxStates()).isEmpty()
            assertThat(boxRows()).isEmpty()
        }
    }

    @Test
    fun `박스 - 포지션 나이 5분 0초는 알려짐이다`() {
        pnl.latest = { AccountPnlLatest(false, null, null, clock.instant().minusSeconds(300)) }

        boxJob().run()

        assertThat(boxStates()).isNotEmpty()
    }

    @Test
    fun `박스 - 그날 박스가 없으면 전날 박스가 있어도 0이다`() {
        pnl.latest = { AccountPnlLatest(false, null, null, clock.instant()) }
        box = box(boxDate.minusDays(1))

        boxJob().run()

        assertThat(boxes.finds).containsOnly(boxDate)
        assertThat(boxStates()).isEmpty()
        assertThat(boxRows()).isEmpty()
    }

    @Test
    fun `박스 - 읽기 실패면 보류하고 다른 시장 신호는 그대로다`() {
        pnl.latest = { AccountPnlLatest(false, null, null, clock.instant()) }
        val failing = FakePremiumBoxStore { _, _ -> throw fail() }
        // 같은 회차에 스윙(기본 경로 off 라 override 로 켠다)이 발사되도록 만든다.
        routeOffByDefaultKindsToMarket(OwnerAlertKind.PREMIUM_SWING)
        fullMinutes = false
        rate = BigDecimal("1.00")
        premiums.next = { snapshot(BigDecimal("1.60"), clock.instant().minusSeconds(1), pair) }

        val result = OwnerMarketSignalJob(
            premiums, aggregations, fx, pnl, { batchMarket }, store, routing, executor, clock, settings,
            boxSignal = BoxSignalSource(failing, BoxSignalSettings()),
        ).run()

        assertThat(result).isEqualTo(JobResult.Success)
        assertThat(boxStates()).isEmpty()
        assertThat(boxRows()).isEmpty()
        assertThat(store.states.keys).containsExactly(key("swing-up"))
        assertThat(store.rows.single().eventKey).isEqualTo("owner-market.$pairKey.swing-up.${start.toEpochMilli()}")
    }

    @Test
    fun `박스 - 현재 김프가 10초보다 오래되면 진입 알림은 생기고 이동 계획은 Unavailable 이다`() {
        pnl.latest = { AccountPnlLatest(false, null, null, clock.instant().minusSeconds(10)) }
        premiums.next = { snapshot(BigDecimal("1.00"), clock.instant().minusSeconds(11), pair) }

        assertThat(boxJob().run()).isEqualTo(JobResult.Success)

        assertThat(boxStates()).contains(key("box-entry"))
        val rows = boxRows()
        assertThat(rows).isNotEmpty()
        assertThat(rows).allMatch { ".box-entry." in it.eventKey }
        // 현재 값이 없어 K·F 를 모르므로 BoxTransferPlan.Unavailable → 본문이 잔고 확인 불가를 알린다.
        val discord = rows.single { it.channel == OwnerAlertChannel.DISCORD }
        assertThat(discord.discordLayout!!.fields.map { it.value } + discord.body).anyMatch { it.contains("잔고 확인 불가") }
    }

    @Test
    fun `박스 - 직전 분봉이 없고 그 전 분봉만 있으면 0이다`() {
        pnl.latest = { AccountPnlLatest(false, null, null, clock.instant()) }
        aggregations.minutes = {
            val to = MarketWindows.of(clock.instant(), zone).minutes.to
            listOf(bucket(to.minusSeconds(120)))
        }

        boxJob().run()

        assertThat(boxStates()).isEmpty()
        assertThat(boxRows()).isEmpty()
    }

    @Test
    fun `박스 - boxSignal 이 null 이면 박스 key 를 읽지 않는다`() {
        job().run()

        assertThat(store.loadedKeys.single().filter { ".box-" in it && "box-hourly" !in it }).isEmpty()
        assertThat(boxes.finds).isEmpty()
    }

    // ---- 박스 밖 극단·요약 박스 정보 (#162 AC5, AC2 의 단위 수준) ----

    private var episode: () -> OpenEpisodeRef? = { OpenEpisodeRef(1, Instant.parse("2026-10-28T00:00:00Z")) }

    private fun summaryBoxJob(episodes: AccountOpenEpisodeReadPort? = AccountOpenEpisodeReadPort { episode() }) =
        OwnerMarketSignalJob(
            premiums, aggregations, fx, pnl, { batchMarket }, store, routing, executor, clock, settings,
            boxSignal = BoxSignalSource(boxes, BoxSignalSettings()),
            openEpisodes = episodes,
        )

    private fun summaryRows() = store.rows.filter { it.eventKey.contains("daily-summary") }

    private fun summaryFields(): Map<String, String> =
        summaryRows().single { it.channel == OwnerAlertChannel.DISCORD }.discordLayout!!.fields.associate { it.name to it.value }

    /** 09:00 KST, 보유 중 최신 관측. */
    private fun atSummaryHolding() {
        clock.advance(Duration.ofHours(3))
        pnl.latest = { AccountPnlLatest(true, BigDecimal("1.5"), BigDecimal("150000"), clock.instant()) }
    }

    @Test
    fun `요약 - 오늘 박스 현재 김프 opened_at 을 본문에 담는다`() {
        atSummaryHolding()

        assertThat(summaryBoxJob().run()).isEqualTo(JobResult.Success)

        val fields = summaryFields()
        assertThat(fields["박스 P30"]).isEqualTo("+2.00%")
        assertThat(fields["박스 P80"]).isEqualTo("+3.00%")
        assertThat(fields["박스 폭"]).isEqualTo("1.00%p")
        assertThat(fields["박스 내 위치"]).isEqualTo("약 P0 (+1.00%)")
        assertThat(fields["보유 기간"]).isEqualTo("1일 (10/28 진입)")
        // 박스는 회차당 한 번만 읽는다(박스 신호·극단·요약 공유, design C10)
        assertThat(boxes.finds).containsExactly(boxDate)
    }

    @Test
    fun `요약 - 그날 박스가 없거나 박스 기능이 꺼져 있으면 박스 없음이다`() {
        atSummaryHolding()
        box = null
        summaryBoxJob().run()
        assertThat(summaryFields()["박스"]).isEqualTo("박스 없음")

        store.rows.clear()
        store.states.clear()
        job().run()
        assertThat(summaryFields()["박스"]).isEqualTo("박스 없음")
    }

    @Test
    fun `요약 - 박스 읽기 예외면 그 회차 요약을 보류하고 다음 회차에 1건`(output: CapturedOutput) {
        atSummaryHolding()
        boxes.next = { _, _ -> throw fail() }
        val job = summaryBoxJob()

        assertThat(job.run()).isEqualTo(JobResult.Success)
        assertThat(summaryRows()).isEmpty()
        assertThat(store.states.keys).doesNotContain(key("daily-summary"))
        assertThat(output.all).contains("Owner market observation failed: source=box, error=IllegalStateException")

        boxes.next = { _, date -> box?.takeIf { it.boxDate == date } }
        clock.advance(Duration.ofSeconds(30))
        assertThat(job.run()).isEqualTo(JobResult.Success)
        assertThat(summaryRows().filter { it.channel == OwnerAlertChannel.DISCORD }).hasSize(1)
        assertThat(store.states.keys).contains(key("daily-summary"))
    }

    @Test
    fun `요약 - 에피소드 읽기 예외면 그 회차 요약을 보류하고 다음 회차에 1건`(output: CapturedOutput) {
        atSummaryHolding()
        episode = { throw fail() }
        val job = summaryBoxJob()

        assertThat(job.run()).isEqualTo(JobResult.Success)
        assertThat(summaryRows()).isEmpty()
        assertThat(store.states.keys).doesNotContain(key("daily-summary"))
        assertThat(output.all).contains("Owner market observation failed: source=episode, error=IllegalStateException")

        episode = { OpenEpisodeRef(1, Instant.parse("2026-10-28T00:00:00Z")) }
        clock.advance(Duration.ofSeconds(30))
        assertThat(job.run()).isEqualTo(JobResult.Success)
        assertThat(summaryFields()["보유 기간"]).isEqualTo("1일 (10/28 진입)")
    }

    @Test
    fun `요약 - 에피소드 포트가 없거나 열린 에피소드가 없으면 보유 기간은 확인 불가다`() {
        atSummaryHolding()
        summaryBoxJob(episodes = null).run()
        assertThat(summaryFields()["보유 기간"]).isEqualTo("확인 불가")

        store.rows.clear()
        store.states.clear()
        episode = { null }
        summaryBoxJob().run()
        assertThat(summaryFields()["보유 기간"]).isEqualTo("확인 불가")
    }

    @Test
    fun `극단 - 포지션을 몰라도 직전 분봉 close 가 30일 최고를 넘으면 MARKET SILENT 행과 상태가 생긴다`() {
        pnl.latest = { null }
        rate = BigDecimal("4.10")
        premiums.next = { snapshot(BigDecimal("4.10"), clock.instant().minusSeconds(1), pair) }

        assertThat(summaryBoxJob().run()).isEqualTo(JobResult.Success)

        assertThat(store.states.keys.filter { "box-extreme" in it }).containsExactly(key("box-extreme-high"))
        val rows = store.rows.filter { ".box-extreme-high." in it.eventKey }
        assertThat(rows.map { it.channel }).containsExactly(OwnerAlertChannel.DISCORD)
        assertThat(rows.single().discordRoute).isEqualTo(DiscordRoute(DiscordTarget.MARKET, DiscordPush.SILENT))
        assertThat(rows.single().eventKey)
            .endsWith(".box-extreme-high.${MarketWindows.of(clock.instant(), zone).minutes.to.minusSeconds(60).epochSecond}")

        // 같은 분봉의 다음 회차는 늘지 않고 저장도 충돌하지 않는다(새 key 가 load 목록에 있어야 한다)
        clock.advance(Duration.ofSeconds(20))
        assertThat(summaryBoxJob().run()).isEqualTo(JobResult.Success)
        assertThat(store.rows.filter { ".box-extreme-" in it.eventKey }).hasSize(1)

        // 다음 분봉(새 eventKey)도 쿨다운 1일 안이라 행이 늘지 않는다 - 설정 쿨다운이 Job 까지 전달되는지 판별
        clock.advance(Duration.ofMinutes(1))
        assertThat(summaryBoxJob().run()).isEqualTo(JobResult.Success)
        assertThat(store.rows.filter { ".box-extreme-" in it.eventKey }).hasSize(1)
    }

    @Test
    fun `극단 - 설정 쿨다운이 지나면 다음 분봉에 다시 1행이다`() {
        rate = BigDecimal("4.10")
        val job = OwnerMarketSignalJob(
            premiums, aggregations, fx, pnl, { batchMarket }, store, routing, executor, clock, settings,
            boxSignal = BoxSignalSource(boxes, BoxSignalSettings(extremeCooldown = Duration.ofMinutes(2))),
        )
        job.run()
        clock.advance(Duration.ofMinutes(1))
        job.run()
        assertThat(store.rows.filter { ".box-extreme-high." in it.eventKey }).hasSize(1)

        clock.advance(Duration.ofMinutes(1))
        assertThat(job.run()).isEqualTo(JobResult.Success)
        assertThat(store.rows.filter { ".box-extreme-high." in it.eventKey }).hasSize(2)
    }

    @Test
    fun `극단 - 박스 읽기의 CancellationException 은 다시 던지고 쓰지 않는다`() {
        rate = BigDecimal("4.10")
        boxes.next = { _, _ -> throw CancellationException("stop") }

        assertThrows<CancellationException> { summaryBoxJob().run() }

        assertThat(Thread.interrupted()).isTrue()
        assertThat(store.enqueueCalls).isZero()
    }

    @Test
    fun `극단 - 그날 박스가 없거나 직전 분봉이 없으면 극단 상태와 행이 0이다`() {
        rate = BigDecimal("4.10")
        box = box(boxDate.minusDays(1))
        summaryBoxJob().run()
        assertThat(store.states.keys.filter { "box-extreme" in it }).isEmpty()

        box = box(boxDate)
        aggregations.minutes = { listOf(bucket(MarketWindows.of(clock.instant(), zone).minutes.to.minusSeconds(120))) }
        summaryBoxJob().run()
        assertThat(store.states.keys.filter { "box-extreme" in it }).isEmpty()
        assertThat(store.rows.filter { ".box-extreme-" in it.eventKey }).isEmpty()
    }

    // ---- 박스 시간당 보고 (#185 AC3 의 단위 수준) ----

    private fun hourlyRows() = store.rows.filter { it.eventKey.contains(".box-hourly.") }

    private fun hourlyFields(): Map<String, String> =
        hourlyRows().single { it.channel == OwnerAlertChannel.DISCORD }.discordLayout!!.fields.associate { it.name to it.value }

    /** 14:00:30 KST, 보유 중 최신 관측. 13:59 분봉까지 있다. */
    private fun atHourly() {
        clock.advance(Duration.ofHours(8).plusSeconds(30))
        pnl.latest = { AccountPnlLatest(true, BigDecimal("1.5"), BigDecimal("150000"), clock.instant()) }
    }

    @Test
    fun `시간당 - 14시 0분 30초 회차는 박스 현재 김프 직전 1시간 손익 opened_at 을 담은 1건과 상태를 남기고 14시 1분 재실행은 0건`() {
        atHourly()
        val job = summaryBoxJob()

        assertThat(job.run()).isEqualTo(JobResult.Success)

        assertThat(hourlyRows().map { it.channel }).containsExactly(OwnerAlertChannel.DISCORD)
        val fields = hourlyFields()
        assertThat(fields["현재 김프"]).isEqualTo("+1.00%")
        assertThat(fields["박스 내 위치"]).isEqualTo("약 P0 (+1.00%)")
        assertThat(fields["P30 +2.00%"]).isNotNull()
        assertThat(fields["종가"]).isEqualTo("+1.00%")
        assertThat(fields["실계정 순수익률"]).isEqualTo("+1.50% (+150,000원)")
        assertThat(fields["보유 기간"]).isEqualTo("1일 (10/28 진입)")
        assertThat(store.states[key("box-hourly")]!!.lastNotifiedAt).isEqualTo(clock.instant())

        clock.advance(Duration.ofSeconds(30))
        assertThat(job.run()).isEqualTo(JobResult.Success)
        assertThat(hourlyRows().filter { it.channel == OwnerAlertChannel.DISCORD }).hasSize(1)
    }

    @Test
    fun `시간당 - 13시 59분 분봉이 없으면 14시 0분 10초는 보류하고 유예 5분 뒤 1건이다`() {
        atHourly()
        clock.advance(Duration.ofSeconds(-20))
        val lastBarAt = Instant.parse("2026-10-29T04:59:00Z")
        val full = aggregations.minutes
        aggregations.minutes = { full().filter { it.observedAt != lastBarAt } }
        val job = summaryBoxJob()

        assertThat(job.run()).isEqualTo(JobResult.Success)
        assertThat(hourlyRows()).isEmpty()
        assertThat(store.states.keys).doesNotContain(key("box-hourly"))

        clock.advance(Duration.ofSeconds(290))
        assertThat(job.run()).isEqualTo(JobResult.Success)
        assertThat(hourlyRows().filter { it.channel == OwnerAlertChannel.DISCORD }).hasSize(1)
        assertThat(store.states.keys).contains(key("box-hourly"))
    }

    @Test
    fun `시간당 - current 가 없으면 14시 0분 30초는 보류하고 14시 1분에 값이 채워진 1건이며 14시 1분 30초 재실행은 0건`() {
        atHourly()
        premiums.next = { null }
        val job = summaryBoxJob()

        assertThat(job.run()).isEqualTo(JobResult.Success)
        assertThat(hourlyRows()).isEmpty()
        assertThat(store.states.keys).doesNotContain(key("box-hourly"))

        premiums.next = { snapshot(rate, clock.instant().minusSeconds(1), pair) }
        clock.advance(Duration.ofSeconds(30))
        assertThat(job.run()).isEqualTo(JobResult.Success)
        assertThat(hourlyRows().filter { it.channel == OwnerAlertChannel.DISCORD }).hasSize(1)
        assertThat(hourlyFields()["현재 김프"]).isNotEqualTo("확인 불가")
        assertThat(store.states[key("box-hourly")]!!.lastNotifiedAt).isEqualTo(clock.instant())

        clock.advance(Duration.ofSeconds(30))
        assertThat(job.run()).isEqualTo(JobResult.Success)
        assertThat(hourlyRows().filter { it.channel == OwnerAlertChannel.DISCORD }).hasSize(1)
    }

    @Test
    fun `시간당 - 15초 지난 current 는 없는 것과 같아 보류한다`() {
        atHourly()
        premiums.next = { snapshot(rate, clock.instant().minusSeconds(15), pair) }

        assertThat(summaryBoxJob().run()).isEqualTo(JobResult.Success)

        assertThat(hourlyRows()).isEmpty()
        assertThat(store.states.keys).doesNotContain(key("box-hourly"))
    }

    @Test
    fun `시간당 - 유예 5분이 지나도 current 가 없으면 확인 불가로 1건`() {
        atHourly()
        clock.advance(Duration.ofSeconds(270))
        premiums.next = { null }

        assertThat(summaryBoxJob().run()).isEqualTo(JobResult.Success)

        assertThat(hourlyRows().filter { it.channel == OwnerAlertChannel.DISCORD }).hasSize(1)
        assertThat(hourlyFields()["현재 김프"]).isEqualTo("확인 불가")
    }

    @Test
    fun `시간당 - 보류와 결측 발송은 reason 로그를 남긴다`(output: CapturedOutput) {
        atHourly()
        premiums.next = { null }
        val job = summaryBoxJob()
        job.run()
        assertThat(output.all).contains("Box hourly deferred: current premium unavailable, reason=unavailable")

        premiums.next = { snapshot(rate, clock.instant().minusSeconds(15), pair) }
        job.run()
        assertThat(output.all).contains("Box hourly deferred: current premium unavailable, reason=stale(ageMs=15000)")

        clock.advance(Duration.ofSeconds(270))
        premiums.next = { null }
        job.run()
        assertThat(output.all).contains("Box hourly sent without current premium, reason=unavailable")
    }

    private fun hourlyHeldRun(breakSource: () -> Unit, source: String, output: CapturedOutput, restore: () -> Unit) {
        atHourly()
        breakSource()
        val job = summaryBoxJob()

        assertThat(job.run()).isEqualTo(JobResult.Success)
        assertThat(hourlyRows()).isEmpty()
        assertThat(store.states.keys).doesNotContain(key("box-hourly"))
        assertThat(output.all).contains("Owner market observation failed: source=$source, error=IllegalStateException")

        restore()
        clock.advance(Duration.ofSeconds(30))
        assertThat(job.run()).isEqualTo(JobResult.Success)
        assertThat(hourlyRows().filter { it.channel == OwnerAlertChannel.DISCORD }).hasSize(1)
        assertThat(store.states.keys).contains(key("box-hourly"))
    }

    @Test
    fun `시간당 - 박스 읽기 예외면 그 회차를 보류하고 다음 회차에 1건`(output: CapturedOutput) =
        hourlyHeldRun(
            { boxes.next = { _, _ -> throw fail() } },
            "box",
            output,
        ) { boxes.next = { _, date -> box?.takeIf { it.boxDate == date } } }

    @Test
    fun `시간당 - 손익 읽기 예외면 그 회차를 보류하고 다음 회차에 1건`(output: CapturedOutput) {
        val ok = { AccountPnlLatest(true, BigDecimal("1.5"), BigDecimal("150000"), clock.instant()) }
        hourlyHeldRun({ pnl.latest = { throw fail() } }, "pnl", output) { pnl.latest = ok }
    }

    @Test
    fun `시간당 - 열린 에피소드 읽기 예외면 그 회차를 보류하고 다음 회차에 1건`(output: CapturedOutput) =
        hourlyHeldRun({ episode = { throw fail() } }, "episode", output) {
            episode = { OpenEpisodeRef(1, Instant.parse("2026-10-28T00:00:00Z")) }
        }

    @Test
    fun `시간당 - boxSignal 이 null 이면 0건이고 box-hourly key 를 읽지 않는다`() {
        atHourly()

        assertThat(job().run()).isEqualTo(JobResult.Success)

        assertThat(hourlyRows()).isEmpty()
        assertThat(store.loadedKeys.single()).doesNotContain(key("box-hourly"))
        assertThat(store.states.keys).doesNotContain(key("box-hourly"))
    }

    // ---- 회차 입력 1회 읽기 (#220 AC7) ----

    /** 09:00:30 KST - 박스 신호·정시 보고·일일 요약이 한 회차에 모두 평가된다. */
    private fun atSummaryAndHourly(): AccountOpenEpisodeReadPort {
        atSummaryHolding()
        clock.advance(Duration.ofSeconds(30))
        return object : AccountOpenEpisodeReadPort {
            override fun findOpenEpisode(): OpenEpisodeRef? {
                episodeReads++
                return episode()
            }
        }
    }

    private var episodeReads = 0

    @Test
    fun `회차 입력 - 박스 신호 정시 보고 요약이 모두 평가되는 회차에 손익과 열린 에피소드를 한 번씩만 읽는다`() {
        val episodes = atSummaryAndHourly()

        assertThat(summaryBoxJob(episodes).run()).isEqualTo(JobResult.Success)

        assertThat(summaryRows().filter { it.channel == OwnerAlertChannel.DISCORD }).hasSize(1)
        assertThat(hourlyRows().filter { it.channel == OwnerAlertChannel.DISCORD }).hasSize(1)
        assertThat(boxes.finds).containsExactly(boxDate)
        assertThat(pnl.finds).isEqualTo(1)
        assertThat(episodeReads).isEqualTo(1)
    }

    @Test
    fun `회차 입력 - 손익 읽기 예외면 박스는 포지션 모름으로 진행하고 정시 보고와 요약은 보류한다`(output: CapturedOutput) {
        val episodes = atSummaryAndHourly()
        pnl.latest = { throw fail() }

        assertThat(summaryBoxJob(episodes).run()).isEqualTo(JobResult.Success)

        assertThat(pnl.finds).isEqualTo(1)
        assertThat(boxes.finds).containsExactly(boxDate)
        assertThat(boxStates()).isEmpty()
        assertThat(summaryRows()).isEmpty()
        assertThat(hourlyRows()).isEmpty()
        assertThat(store.states.keys).doesNotContain(key("daily-summary"), key("box-hourly"))
        assertThat(Regex("Owner market observation failed: source=pnl").findAll(output.all).count()).isEqualTo(1)
    }

    private companion object {
        const val PARTIAL_MINUTES = 10
    }
}
