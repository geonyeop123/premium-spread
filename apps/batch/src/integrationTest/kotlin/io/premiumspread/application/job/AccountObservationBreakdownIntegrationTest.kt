package io.premiumspread.application.job

import io.premiumspread.application.common.JobExecutor
import io.premiumspread.application.common.JobResult
import io.premiumspread.application.job.accountpnl.AccountPnlMonitorJob
import io.premiumspread.domain.accountpnl.AccountAlertSettings
import io.premiumspread.domain.accountpnl.AccountOpenEpisodeReadPort
import io.premiumspread.domain.accountpnl.AccountPnlAlertStore
import io.premiumspread.domain.accountpnl.AccountPnlLatestStore
import io.premiumspread.domain.accountpnl.AccountPnlMailSender
import io.premiumspread.domain.accountpnl.AccountPositionHistoryStore
import io.premiumspread.domain.accountpnl.ForeignPerpAccountReadPort
import io.premiumspread.domain.accountpnl.ForeignPerpAccountSnapshot
import io.premiumspread.domain.accountpnl.ForeignPerpPositionSource
import io.premiumspread.domain.accountpnl.KoreaSpotAccountReadPort
import io.premiumspread.domain.accountpnl.KoreaSpotAccountSnapshot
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
 * #198 dod AC11 — 실 MySQL·실 store 로 돈 PnL 모니터 회차가 손익 분해 행(V34)을 관측과 함께 남기고,
 * 같은 회차의 알림 outbox·최신 순손익은 이력 기록이 꺼진 회차와 같다(관측 저장이 기존 동작을 바꾸지 않는다).
 * 계정·환율·lock 만 fake 다.
 */
class AccountObservationBreakdownIntegrationTest : BatchIntegrationTestBase() {

    @Autowired private lateinit var store: AccountPnlAlertStore

    @Autowired private lateinit var history: AccountPositionHistoryStore

    @Autowired private lateinit var latest: AccountPnlLatestStore

    @Autowired private lateinit var openEpisodes: AccountOpenEpisodeReadPort

    private val at = Instant.parse("2026-12-15T01:00:00Z")
    private val clock = Clock.fixed(at, ZoneOffset.UTC)
    private val executors = mutableListOf<JobExecutor>()

    @AfterEach
    fun closeExecutors() {
        executors.forEach { it.close() }
    }

    private fun job(historyStore: AccountPositionHistoryStore?): AccountPnlMonitorJob {
        val executor = JobExecutor(AlwaysLock, NoopRecorder, NoopAlert, clock).also { executors += it }
        return AccountPnlMonitorJob(
            FakeKorea(clock),
            FakeForeign(clock),
            FakeFx(clock),
            testBatchMarket(),
            JobLastSuccessReadPort { at.minus(Duration.ofMinutes(10)) },
            store,
            AccountPnlMailSender {},
            executor,
            clock,
            hourlyReportEnabled = false,
            routing = OwnerAlertRouting(OwnerAlertChannels(email = true, discord = true)),
            discordSender = OwnerAlertDiscordSender { _, _ -> },
            accountAlerts = AccountAlertSettings(),
            latestPnl = latest,
            positionHistory = historyStore,
            openEpisodes = openEpisodes,
            zone = ZoneId.of("Asia/Seoul"),
        )
    }

    @Test
    fun `보유 중 회차는 관측과 분해 행을 1행씩 남기고 최신 순손익은 관측 순손익과 같다`() {
        assertThat(job(history).run()).isEqualTo(JobResult.Success)

        assertThat(count("account_pnl_observation")).isEqualTo(1)
        assertThat(count("account_pnl_observation_breakdown")).isEqualTo(1)
        val observationNet = decimal("SELECT net_krw FROM account_pnl_observation")
        assertThat(decimal("SELECT net_krw FROM account_pnl_latest")).isEqualByComparingTo(observationNet)
        // (61,533,641 − 61,510,000) × 0.441
        assertThat(decimal("SELECT korea_pnl_krw FROM account_pnl_observation_breakdown")).isEqualByComparingTo("10425.6810")
        // (45,614.6 − 45,485.56) × 0.441
        assertThat(decimal("SELECT foreign_pnl_usdt FROM account_pnl_observation_breakdown"))
            .isEqualByComparingTo("56.90664")
    }

    @Test
    fun `이력 기록을 켠 회차의 알림 outbox 와 최신 순손익은 이력 기록이 꺼진 회차와 같다`() {
        assertThat(job(historyStore = null).run()).isEqualTo(JobResult.Success)
        val withoutHistory = snapshot()
        cleanUp() // 공용 상태 초기화(base) 후 같은 회차를 이력 기록과 함께 다시 돈다

        assertThat(job(history).run()).isEqualTo(JobResult.Success)

        assertThat(snapshot()).isEqualTo(withoutHistory)
        assertThat(count("account_pnl_observation_breakdown")).isEqualTo(1)
    }

    private fun snapshot(): List<String> =
        jdbcTemplate.queryForList("SELECT event_key FROM account_pnl_mail ORDER BY event_key", String::class.java) +
            jdbcTemplate.queryForList(
                "SELECT CONCAT_WS('|', has_position, net_percent, net_krw, calculated_at) FROM account_pnl_latest",
                String::class.java,
            )

    private fun count(table: String): Int = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM $table", Int::class.java)!!

    private fun decimal(sql: String): BigDecimal = jdbcTemplate.queryForObject(sql, BigDecimal::class.java)!!

    /** 빗썸 0.441 BTC · 평단 61,510,000 · 매수호가 61,533,641 · 진입 수수료 10,852원 · 매도 수수료율 0.04%. */
    private class FakeKorea(private val clock: Clock) : KoreaSpotAccountReadPort {
        override fun read() = KoreaSpotAccountSnapshot(
            quantity = BigDecimal("0.441"),
            averageBuyPrice = BigDecimal("61510000"),
            averageBuyPriceModified = false,
            entryFeeKrw = BigDecimal("10852"),
            sellFeeRate = BigDecimal("0.0004"),
            bidLevels = listOf(PriceLevel(BigDecimal("61533641"), BigDecimal.TEN)),
            lastPrice = BigDecimal("61533641"),
            bidObservedAt = clock.instant(),
        )
    }

    /** 바이낸스 −0.441 BTC · 진입가 45,614.6 · 매도호가 45,485.56 · 진입 수수료 10 USDT · 펀딩 0 · taker 0.05%. */
    private class FakeForeign(private val clock: Clock) : ForeignPerpAccountReadPort {
        override fun read() = ForeignPerpAccountSnapshot(
            signedQuantity = BigDecimal("-0.441"),
            entryPrice = BigDecimal("45614.6"),
            entryCommissionUsdt = BigDecimal("10"),
            fundingUsdt = BigDecimal.ZERO,
            takerFeeRate = BigDecimal("0.0005"),
            askLevels = listOf(PriceLevel(BigDecimal("45485.56"), BigDecimal.TEN)),
            lastPrice = BigDecimal("45485.56"),
            askObservedAt = clock.instant(),
            positionSource = ForeignPerpPositionSource.EXCHANGE_API,
        )
    }

    private class FakeFx(private val clock: Clock) : FxRateReadPort {
        override fun findLatest(base: Currency, quote: Currency) =
            ExchangeRateSnapshot("USD", "KRW", BigDecimal("1328.4"), clock.instant().minus(Duration.ofMinutes(1)))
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
