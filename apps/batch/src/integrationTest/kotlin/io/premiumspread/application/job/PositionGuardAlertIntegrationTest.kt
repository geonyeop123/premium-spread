package io.premiumspread.application.job

import io.premiumspread.application.common.JobExecutor
import io.premiumspread.application.common.JobResult
import io.premiumspread.application.job.accountpnl.AccountPnlMonitorJob
import io.premiumspread.domain.accountpnl.AccountAlertSettings
import io.premiumspread.domain.accountpnl.AccountOpenEpisodeReadPort
import io.premiumspread.domain.accountpnl.AccountPnlAlertStore
import io.premiumspread.domain.accountpnl.AccountPnlMailSender
import io.premiumspread.domain.accountpnl.AccountPositionHistoryStore
import io.premiumspread.domain.accountpnl.ForeignPerpAccountReadPort
import io.premiumspread.domain.accountpnl.ForeignPerpAccountSnapshot
import io.premiumspread.domain.accountpnl.ForeignPerpPositionSource
import io.premiumspread.domain.accountpnl.KoreaSpotAccountReadPort
import io.premiumspread.domain.accountpnl.KoreaSpotAccountSnapshot
import io.premiumspread.domain.accountpnl.PositionHistoryRound
import io.premiumspread.domain.accountpnl.PriceLevel
import io.premiumspread.domain.exchangerate.ExchangeRateSnapshot
import io.premiumspread.domain.job.JobId
import io.premiumspread.domain.job.JobLastSuccessReadPort
import io.premiumspread.domain.job.JobLock
import io.premiumspread.domain.job.JobRunOutcome
import io.premiumspread.domain.job.JobRunRecorder
import io.premiumspread.domain.job.OperatorAlert
import io.premiumspread.domain.job.OperatorAlertMessage
import io.premiumspread.domain.market.FxRateReadPort
import io.premiumspread.domain.owneralert.OwnerAlertChannels
import io.premiumspread.domain.owneralert.OwnerAlertDiscordSender
import io.premiumspread.domain.owneralert.OwnerAlertRouting
import io.premiumspread.domain.ticker.Currency
import io.premiumspread.support.BatchIntegrationTestBase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * #163 AC3 — 헤지 풀림·보유 기한 알림이 재시작(같은 store 위 새 Job 인스턴스)을 넘어 한 번씩만 나가는지.
 * 실 MySQL·실 [AccountPnlAlertStore]·실 이력 store 를 쓰고 계정·환율·lock 만 fake 다.
 */
class PositionGuardAlertIntegrationTest : BatchIntegrationTestBase() {

    @Autowired private lateinit var store: AccountPnlAlertStore

    @Autowired private lateinit var history: AccountPositionHistoryStore

    @Autowired private lateinit var openEpisodes: AccountOpenEpisodeReadPort

    private val start = Instant.parse("2026-09-01T00:00:00Z")
    private val clock = MutableClock(start)
    private val korea = FakeKorea(clock)
    private val foreign = FakeForeign(clock)
    private val executors = mutableListOf<JobExecutor>()

    @AfterEach
    fun closeExecutors() {
        executors.forEach { it.close() }
    }

    private fun newJob(historyStore: AccountPositionHistoryStore = history): AccountPnlMonitorJob {
        val executor = JobExecutor(
            AlwaysLock,
            NoopRecorder,
            NoopAlert,
            clock,
        ).also { executors += it }
        return AccountPnlMonitorJob(
            korea,
            foreign,
            FakeFx(clock),
            testBatchMarket(),
            JobLastSuccessReadPort { clock.instant().minus(Duration.ofMinutes(10)) },
            store,
            AccountPnlMailSender {},
            executor,
            clock,
            hourlyReportEnabled = false,
            routing = OwnerAlertRouting(OwnerAlertChannels(email = true, discord = true)),
            discordSender = OwnerAlertDiscordSender { _, _ -> },
            accountAlerts = AccountAlertSettings(),
            positionHistory = historyStore,
            openEpisodes = openEpisodes,
            zone = ZoneId.of("Asia/Seoul"),
        )
    }

    /** 새 Job 인스턴스(재기동)로 한 회차를 돌린다. */
    private fun runAt(at: Instant, historyStore: AccountPositionHistoryStore = history) {
        clock.set(at)
        assertThat(newJob(historyStore).run()).isEqualTo(JobResult.Success)
    }

    @Test
    fun `미헤지 한 회차 뒤 새 Job 의 다음 회차에 HEDGE_BROKEN 이 한 건 나가고 이후 재시작에도 늘지 않는다`() {
        runAt(start) // 헤지 상태로 에피소드가 열린다
        foreign.signedQuantity = BigDecimal.ZERO

        runAt(start.plusSeconds(60)) // 미헤지 1회차
        assertThat(count("account-pnl-hedge-broken-%")).isZero()

        runAt(start.plusSeconds(120)) // 새 Job — 2회차
        assertThat(count("account-pnl-hedge-broken-%")).isEqualTo(1)

        runAt(start.plusSeconds(180))
        runAt(start.plusSeconds(240))
        assertThat(count("account-pnl-hedge-broken-%")).isEqualTo(1)
        assertThat(stateText("hedge_broken_sent")).isEqualTo("1")
    }

    @Test
    fun `기한이 지난 회차에 BOX_TIMEOUT 한 건이 나가고 새 Job 의 다음 회차에도 늘지 않는다`() {
        runAt(start)
        assertThat(count("account-pnl-box-timeout-%")).isZero()

        runAt(start.plus(Duration.ofDays(60)).minusMillis(1000))
        assertThat(count("account-pnl-box-timeout-%")).isZero()

        runAt(start.plus(Duration.ofDays(60)))
        assertThat(count("account-pnl-box-timeout-%")).isEqualTo(1)

        runAt(start.plus(Duration.ofDays(60)).plusSeconds(60))
        runAt(start.plus(Duration.ofDays(61)))
        assertThat(count("account-pnl-box-timeout-%")).isEqualTo(1)
    }

    @Test
    fun `BOX_TIMEOUT 을 보낸 에피소드의 닫힘 회차 이력 기록이 실패해도 재진입 회차에 BOX_TIMEOUT 이 늘지 않는다`() {
        val deadline = start.plus(Duration.ofDays(60))
        runAt(start)
        runAt(deadline)
        assertThat(count("account-pnl-box-timeout-%")).isEqualTo(1)

        // 닫힘 회차 — guard 상태는 커밋되고 이력 기록만 한 번 실패한다. 에피소드는 OPEN 으로 남는다
        korea.quantity = BigDecimal.ZERO
        foreign.signedQuantity = BigDecimal.ZERO
        val failing = FailOnceHistoryStore(history)
        runAt(deadline.plusSeconds(60), failing)
        assertThat(failing.failures).isEqualTo(1)
        assertThat(openEpisodeCount()).isEqualTo(1)
        assertThat(stateText("guard_closed_observed_at")).isNotNull()

        // 재진입 — 이력 store 는 새 포지션을 기존 OPEN 건의 연속으로 본다. 기한은 닫힘 관측 시각부터 다시 센다
        korea.quantity = BigDecimal("0.50000000")
        foreign.signedQuantity = BigDecimal("-0.50000000")
        runAt(deadline.plusSeconds(120))
        runAt(deadline.plusSeconds(180))

        // 오래된 OPEN 건의 opened_at 이 아니라 닫힘 관측 시각부터 센다 — 즉시 재판정·발송 표시가 없다
        assertThat(count("account-pnl-box-timeout-%")).isEqualTo(1)
        assertThat(stateText("box_timeout_sent")).isEqualTo("0")

        // 닫힘 관측 시각 + 60일에 같은 에피소드 id 지만 다른 eventKey 로 1건이 더 나간다(이전 발송 행에 막히지 않는다)
        runAt(deadline.plusSeconds(60).plus(Duration.ofDays(60)))
        assertThat(count("account-pnl-box-timeout-%")).isEqualTo(2)
        assertThat(stateText("box_timeout_sent")).isEqualTo("1")
    }

    // ---- 도우미 ----

    private fun count(eventKeyLike: String) = jdbcTemplate.queryForObject(
        "SELECT COUNT(*) FROM account_pnl_mail WHERE event_key LIKE ?",
        Int::class.java,
        eventKeyLike,
    )!!

    private fun openEpisodeCount() = jdbcTemplate.queryForObject(
        "SELECT COUNT(*) FROM account_position_episode WHERE status = 'OPEN'",
        Int::class.java,
    )!!

    private fun stateText(column: String): String? =
        jdbcTemplate.queryForList("SELECT CAST($column AS CHAR) FROM account_pnl_monitor_state", String::class.java)
            .singleOrNull()

    /** 첫 호출만 예외를 던지고 나머지는 실 store 에 위임한다. */
    private class FailOnceHistoryStore(private val delegate: AccountPositionHistoryStore) : AccountPositionHistoryStore {
        var failures = 0

        override fun record(round: PositionHistoryRound) {
            if (failures == 0) {
                failures++
                throw IllegalStateException("history down")
            }
            delegate.record(round)
        }
    }

    private class MutableClock(private var now: Instant) : Clock() {
        @Synchronized fun set(instant: Instant) {
            now = instant
        }

        @Synchronized override fun instant(): Instant = now
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId?): Clock = this
    }

    /** 빗썸 0.5 BTC · 평단 1억. 한국 수량 0 이면 닫힘이다. */
    private class FakeKorea(private val clock: Clock) : KoreaSpotAccountReadPort {
        @Volatile var quantity: BigDecimal = BigDecimal("0.50000000")

        override fun read() = KoreaSpotAccountSnapshot(
            quantity = quantity,
            averageBuyPrice = BigDecimal("100000000.00"),
            averageBuyPriceModified = false,
            entryFeeKrw = null,
            sellFeeRate = BigDecimal.ZERO,
            bidLevels = listOf(PriceLevel(BigDecimal("100000000"), BigDecimal.TEN)),
            lastPrice = BigDecimal("100000000"),
            bidObservedAt = clock.instant(),
        )
    }

    /** 바이낸스는 거래소 API 출처(수동 모드는 판정하지 않는다): -0.5 BTC · 진입가 70000. */
    private class FakeForeign(private val clock: Clock) : ForeignPerpAccountReadPort {
        @Volatile var signedQuantity: BigDecimal = BigDecimal("-0.50000000")

        override fun read() = ForeignPerpAccountSnapshot(
            signedQuantity = signedQuantity,
            entryPrice = BigDecimal("70000.00"),
            entryCommissionUsdt = BigDecimal.ZERO,
            fundingUsdt = BigDecimal("3.20"),
            takerFeeRate = BigDecimal.ZERO,
            askLevels = listOf(PriceLevel(BigDecimal("70000"), BigDecimal.TEN)),
            lastPrice = BigDecimal("70000"),
            askObservedAt = clock.instant(),
            positionSource = ForeignPerpPositionSource.EXCHANGE_API,
        )
    }

    private class FakeFx(private val clock: Clock) : FxRateReadPort {
        override fun findLatest(base: Currency, quote: Currency) =
            ExchangeRateSnapshot("USD", "KRW", BigDecimal("1400"), clock.instant().minus(Duration.ofMinutes(1)))
    }

    private object AlwaysLock : JobLock {
        override fun tryAcquire(key: String, owner: String, lease: Duration, acquiredAt: Instant) = true
        override fun renew(key: String, owner: String, lease: Duration) = true
        override fun release(key: String, owner: String) = Unit
    }

    private object NoopRecorder : JobRunRecorder {
        override fun started(jobId: JobId, runId: String, at: Instant) = Unit
        override fun completed(jobId: JobId, runId: String, outcome: JobRunOutcome, at: Instant, detail: String?) = Unit
    }

    private object NoopAlert : OperatorAlert {
        override fun send(alert: OperatorAlertMessage) = Unit
    }
}
