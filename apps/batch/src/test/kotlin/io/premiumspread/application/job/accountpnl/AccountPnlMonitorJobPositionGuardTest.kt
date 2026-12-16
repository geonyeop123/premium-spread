package io.premiumspread.application.job.accountpnl

import io.mockk.every
import io.mockk.mockk
import io.premiumspread.application.common.JobExecutor
import io.premiumspread.application.common.JobResult
import io.premiumspread.application.job.accountpnl.AccountPnlMonitorJobTest.FakeForeign
import io.premiumspread.application.job.accountpnl.AccountPnlMonitorJobTest.FakeFx
import io.premiumspread.application.job.accountpnl.AccountPnlMonitorJobTest.FakeKorea
import io.premiumspread.application.job.accountpnl.AccountPnlMonitorJobTest.FakeLastSuccess
import io.premiumspread.application.notification.owneralert.FakeDiscordSender
import io.premiumspread.application.notification.owneralert.FakeMailSender
import io.premiumspread.application.notification.owneralert.FakeOwnerAlertStore
import io.premiumspread.application.notification.owneralert.MutableClock
import io.premiumspread.domain.accountpnl.AccountAlertSettings
import io.premiumspread.domain.accountpnl.AccountOpenEpisodeReadPort
import io.premiumspread.domain.accountpnl.AccountReadException
import io.premiumspread.domain.accountpnl.AccountReadFailureCategory
import io.premiumspread.domain.accountpnl.OpenEpisodeRef
import io.premiumspread.domain.owneralert.OwnerAlertChannels
import io.premiumspread.domain.owneralert.OwnerAlertRouting
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/** 헤지 풀림·보유 기한 알림의 Job 조합 (#163 dod AC9). 한국 현물만 남기려고 바이낸스 수량을 0 으로 둔다(미헤지). */
class AccountPnlMonitorJobPositionGuardTest {
    private val zone = ZoneId.of("Asia/Seoul")
    private val clock = MutableClock(Instant.parse("2026-11-12T00:30:00Z"))
    private val executor = mockk<JobExecutor>()

    private lateinit var foreign: FakeForeign
    private lateinit var store: FakeOwnerAlertStore
    private lateinit var port: RecordingPort

    @BeforeEach
    fun setUp() {
        every { executor.execute(any(), any()) } answers { secondArg<() -> JobResult>().invoke() }
        foreign = FakeForeign(clock).apply { signedQuantity = BigDecimal.ZERO }
        store = FakeOwnerAlertStore()
        port = RecordingPort()
    }

    @AfterEach
    fun clearInterrupt() {
        Thread.interrupted()
    }

    private fun job(episodes: AccountOpenEpisodeReadPort? = port, korea: FakeKorea = FakeKorea(clock)) =
        AccountPnlMonitorJob(
            korea,
            foreign,
            FakeFx(clock),
            testBatchMarket(),
            FakeLastSuccess(clock),
            store,
            FakeMailSender(),
            executor,
            clock,
            zone,
            routing = BOTH,
            discordSender = FakeDiscordSender(),
            accountAlerts = AccountAlertSettings(),
            openEpisodes = episodes,
            hourlyReportEnabled = false,
        )

    private fun round(job: AccountPnlMonitorJob): JobResult {
        clock.advance(Duration.ofMinutes(1))
        return job.run()
    }

    private fun rows(prefix: String) = store.rows.filter { it.mail.eventKey.startsWith(prefix) }

    @Test
    fun `성공 회차에 열린 에피소드를 읽어 정책에 넘기고 기한이 지났으면 BOX_TIMEOUT 행이 생긴다`() {
        port.episode = OpenEpisodeRef(7, clock.instant().minus(Duration.ofDays(61)))
        val job = job()

        assertThat(round(job)).isEqualTo(JobResult.Success)

        assertThat(port.reads).isEqualTo(1)
        assertThat(rows("account-pnl-box-timeout-7-")).hasSize(1)
        assertThat(store.state.account.guard.boxTimeoutSent).isTrue()
        assertThat(store.state.account.guard.episodeId).isEqualTo(7)
    }

    @Test
    fun `미헤지 두 번째 회차에 HEDGE_BROKEN 행이 생긴다`() {
        val job = job()

        round(job)
        assertThat(rows("account-pnl-hedge-broken-")).isEmpty()
        round(job)

        assertThat(rows("account-pnl-hedge-broken-")).hasSize(1)
        assertThat(store.state.account.guard.hedgeBrokenSent).isTrue()
    }

    @Test
    fun `포트가 예외를 던져도 HEDGE_BROKEN 은 판정하고 BOX_TIMEOUT 행은 없으며 결과는 Success 다`() {
        port.failure = IllegalStateException("db down")
        val job = job()

        assertThat(round(job)).isEqualTo(JobResult.Success)
        assertThat(round(job)).isEqualTo(JobResult.Success)

        assertThat(rows("account-pnl-hedge-broken-")).hasSize(1)
        assertThat(rows("account-pnl-box-timeout-")).isEmpty()
        assertThat(store.state.account.guard.boxTimeoutSent).isFalse()
        assertThat(port.reads).isEqualTo(2)
    }

    @Test
    fun `포트 취소 예외는 interrupt 로 되돌리고 회차는 저장 없이 건너뛴다`() {
        port.failure = InterruptedException()
        val job = job()
        val version = store.state.version

        val result = round(job)

        assertThat(result).isInstanceOf(JobResult.Skipped::class.java)
        assertThat(store.state.version).isEqualTo(version)
        assertThat(Thread.currentThread().isInterrupted).isTrue()
    }

    @Test
    fun `관측이 실패한 회차는 포트를 읽지 않는다`() {
        val korea = FakeKorea(clock).apply {
            failure = AccountReadException(AccountReadFailureCategory.UNEXPECTED, "down")
        }
        val job = job(korea = korea)

        assertThat(round(job)).isEqualTo(JobResult.Success)

        assertThat(port.reads).isZero()
    }

    @Test
    fun `포트가 없으면 BOX_TIMEOUT 은 없고 HEDGE_BROKEN 은 그대로 판정한다`() {
        val job = job(episodes = null)

        round(job)
        round(job)

        assertThat(rows("account-pnl-box-timeout-")).isEmpty()
        assertThat(rows("account-pnl-hedge-broken-")).hasSize(1)
    }

    private class RecordingPort : AccountOpenEpisodeReadPort {
        var episode: OpenEpisodeRef? = null
        var failure: Exception? = null
        var reads = 0

        override fun findOpenEpisode(): OpenEpisodeRef? {
            reads++
            failure?.let { throw it }
            return episode
        }
    }

    private companion object {
        val BOTH = OwnerAlertRouting(OwnerAlertChannels(email = true, discord = true))
    }
}
