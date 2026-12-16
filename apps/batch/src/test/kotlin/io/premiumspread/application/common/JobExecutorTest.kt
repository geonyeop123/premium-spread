package io.premiumspread.application.common

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifyOrder
import io.premiumspread.domain.job.JobId
import io.premiumspread.domain.job.JobLock
import io.premiumspread.domain.job.JobRunOutcome
import io.premiumspread.domain.job.JobRunRecorder
import io.premiumspread.domain.job.AlertSeverity
import io.premiumspread.domain.job.OperatorAlert
import io.premiumspread.domain.job.OperatorAlertMessage
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.context.event.ContextClosedEvent
import org.springframework.context.support.GenericApplicationContext
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class JobExecutorTest {
    private val lock = mockk<JobLock>()
    private val recorder = mockk<JobRunRecorder>(relaxed = true)
    private val alert = mockk<OperatorAlert>(relaxed = true)
    private val clock = Clock.fixed(Instant.parse("2026-07-14T00:00:00Z"), ZoneOffset.UTC)
    private lateinit var executor: JobExecutor
    private val config = JobConfig(
        JobId.FX_INGESTION,
        "lock:fx",
        Duration.ofSeconds(30),
        Duration.ofSeconds(20),
    )

    @BeforeEach
    fun setUp() {
        every { lock.renew(any(), any(), any()) } returns true
        executor = JobExecutor(lock, recorder, alert, clock)
    }

    @Test
    fun `성공 작업은 bounded id로 기록하고 lock을 해제한다`() {
        every { lock.tryAcquire(any(), any(), any(), any()) } returns true
        every { lock.release(any(), any()) } returns Unit

        val result = executor.execute(config) { JobResult.Success }

        assertThat(result).isEqualTo(JobResult.Success)
        verify { recorder.started(JobId.FX_INGESTION, any(), clock.instant()) }
        verify { recorder.completed(JobId.FX_INGESTION, any(), JobRunOutcome.SUCCEEDED, clock.instant(), null) }
        verify { lock.release("lock:fx", any()) }
        verify(exactly = 0) { alert.send(any()) }
    }

    @Test
    fun `실패 알림은 lock release 이후에 전달한다`() {
        every { lock.tryAcquire(any(), any(), any(), any()) } returns true
        every { lock.release(any(), any()) } returns Unit

        val result = executor.execute(config) { JobResult.Failure(IllegalStateException("boom")) }

        assertThat(result).isInstanceOf(JobResult.Failure::class.java)
        verifyOrder {
            lock.release("lock:fx", any())
            alert.send(match { it.attributes["job"] == JobId.FX_INGESTION.tag })
        }
    }

    @Test
    fun `action Error도 failure로 변환하고 completion 이후 lock을 해제한다`() {
        every { lock.tryAcquire(any(), any(), any(), any()) } returns true
        every { lock.release(any(), any()) } returns Unit
        val error = AssertionError("fatal")

        val result = executor.execute(config) { throw error }

        val failure = result as JobResult.Failure
        assertThat(failure.exception).isInstanceOf(RuntimeException::class.java)
        assertThat(failure.exception.cause).isSameAs(error)
        verify { lock.release("lock:fx", any()) }
        verify {
            recorder.completed(JobId.FX_INGESTION, any(), JobRunOutcome.FAILED, clock.instant(), "RuntimeException")
        }
        verify { alert.send(any()) }
    }

    @Test
    fun `lock 미획득은 action을 실행하지 않고 skipped로 기록한다`() {
        every { lock.tryAcquire(any(), any(), any(), any()) } returns false
        var invoked = false

        val result = executor.execute(config) {
            invoked = true
            JobResult.Success
        }

        assertThat(invoked).isFalse()
        assertThat((result as JobResult.Skipped).reason).isEqualTo("lock")
        verify { recorder.completed(JobId.FX_INGESTION, any(), JobRunOutcome.SKIPPED, clock.instant(), "lock") }
        verify(exactly = 0) { lock.release(any(), any()) }
    }

    @Test
    fun `lock 획득 예외는 failure로 기록하고 알림을 전달한다`() {
        every { lock.tryAcquire(any(), any(), any(), any()) } throws IllegalStateException("redis down")

        val result = executor.execute(config) { JobResult.Success }

        assertThat(result).isInstanceOf(JobResult.Failure::class.java)
        verify { recorder.completed(JobId.FX_INGESTION, any(), JobRunOutcome.FAILED, clock.instant(), "IllegalStateException") }
        verify { alert.send(any()) }
    }

    @Test
    fun `execution timeout을 넘긴 interruptible 작업은 중단하고 실패로 기록한다`() {
        every { lock.tryAcquire(any(), any(), any(), any()) } returns true
        every { lock.release(any(), any()) } returns Unit
        val shortConfig = config.copy(
            lease = Duration.ofMillis(200),
            executionTimeout = Duration.ofMillis(50),
        )

        val result = executor.execute(shortConfig) {
            Thread.sleep(5_000)
            JobResult.Success
        }

        assertThat((result as JobResult.Failure).exception).isInstanceOf(JobExecutionTimeoutException::class.java)
        verify(timeout = 1_000) { lock.release("lock:fx", any()) }
        verify(timeout = 1_000) {
            recorder.completed(JobId.FX_INGESTION, any(), JobRunOutcome.FAILED, clock.instant(), "JobExecutionTimeoutException")
        }
        verify(timeout = 1_000) { alert.send(any()) }
    }

    @Test
    fun `timeout interrupt를 무시하는 작업은 실제 종료까지 lease를 갱신하고 lock을 유지한다`() {
        every { lock.tryAcquire(any(), any(), any(), any()) } returns true
        every { lock.release(any(), any()) } returns Unit
        val shortConfig = config.copy(
            lease = Duration.ofMillis(90),
            executionTimeout = Duration.ofMillis(20),
        )
        val mayFinish = CountDownLatch(1)
        val started = CountDownLatch(1)
        val running = AtomicBoolean(true)

        val result = executor.execute(shortConfig) {
            started.countDown()
            while (running.get()) {
                try {
                    mayFinish.await(10, TimeUnit.MILLISECONDS)
                    if (mayFinish.count == 0L) running.set(false)
                } catch (_: InterruptedException) {
                    // 취소를 무시하는 외부 I/O를 재현한다.
                }
            }
            JobResult.Success
        }

        assertThat(started.count).isZero()
        assertThat((result as JobResult.Failure).exception).isInstanceOf(JobExecutionTimeoutException::class.java)
        verify(exactly = 0) { lock.release("lock:fx", any()) }
        verify {
            recorder.completed(JobId.FX_INGESTION, any(), JobRunOutcome.FAILED, clock.instant(), "JobExecutionTimeoutException")
        }
        verify { alert.send(match { it.attributes["lock_retained"] == "true" }) }
        verify(timeout = 500, atLeast = 1) { lock.renew("lock:fx", any(), Duration.ofMillis(90)) }

        mayFinish.countDown()

        verify(timeout = 1_000) { lock.release("lock:fx", any()) }
        verify(exactly = 1) {
            recorder.completed(JobId.FX_INGESTION, any(), JobRunOutcome.FAILED, clock.instant(), "JobExecutionTimeoutException")
        }
    }

    @Test
    fun `같은 원인 연속 실패 5회는 BATCH_JOB_FAILED 를 1회 보내고 복구 성공은 BATCH_JOB_RECOVERED 를 1회 보낸다`() {
        every { lock.tryAcquire(any(), any(), any(), any()) } returns true
        every { lock.release(any(), any()) } returns Unit
        val sent = captureAlerts()

        repeat(5) { executor.execute(config) { JobResult.Failure(IllegalStateException("redis down $it")) } }
        executor.execute(config) { JobResult.Success }
        executor.execute(config) { JobResult.Success }

        assertThat(sent.map { it.code }).containsExactly("BATCH_JOB_FAILED", "BATCH_JOB_RECOVERED")
        val recovered = sent.last()
        assertThat(recovered.severity).isEqualTo(AlertSeverity.INFO)
        assertThat(recovered.attributes)
            .containsEntry("job", JobId.FX_INGESTION.tag)
            .containsEntry("consecutive_failures", "5")
            .containsEntry("suppressed", "4")
            .containsEntry("failing_since", clock.instant().toString())
    }

    @Test
    fun `lock 미획득 skipped 는 실패 streak 을 끊지도 시작하지도 않는다`() {
        every { lock.release(any(), any()) } returns Unit
        val sent = captureAlerts()
        every { lock.tryAcquire(any(), any(), any(), any()) } returns true
        executor.execute(config) { JobResult.Failure(IllegalStateException("boom")) }

        every { lock.tryAcquire(any(), any(), any(), any()) } returns false
        executor.execute(config) { JobResult.Success }
        every { lock.tryAcquire(any(), any(), any(), any()) } returns true
        executor.execute(config) { JobResult.Failure(IllegalStateException("boom again")) }

        assertThat(sent.map { it.code }).containsExactly("BATCH_JOB_FAILED")
    }

    @Test
    fun `timeout 회차는 실패 알림을 1회 내고 다음 회차 성공이 복구 알림을 낸다`() {
        every { lock.tryAcquire(any(), any(), any(), any()) } returns true
        every { lock.release(any(), any()) } returns Unit
        val sent = captureAlerts()
        val shortConfig = config.copy(lease = Duration.ofMillis(200), executionTimeout = Duration.ofMillis(20))
        val never = CountDownLatch(1)

        val timedOut = executor.execute(shortConfig) {
            never.await()
            JobResult.Success
        }
        executor.execute(shortConfig) { JobResult.Success }

        assertThat((timedOut as JobResult.Failure).exception).isInstanceOf(JobExecutionTimeoutException::class.java)
        assertThat(sent.map { it.code }).containsExactly("BATCH_JOB_FAILED", "BATCH_JOB_RECOVERED")
    }

    @Test
    fun `종료 신호 뒤 끝난 성공은 복구 알림을 내지 않는다`() {
        every { lock.tryAcquire(any(), any(), any(), any()) } returns true
        every { lock.release(any(), any()) } returns Unit
        val sent = captureAlerts()
        executor.execute(config) { JobResult.Failure(IllegalStateException("boom")) }

        executor.execute(config) {
            executor.onApplicationEvent(ContextClosedEvent(GenericApplicationContext()))
            JobResult.Success
        }

        assertThat(sent.map { it.code }).containsExactly("BATCH_JOB_FAILED")
    }

    @Test
    fun `첫 실패 알림 enqueue 가 거절되면 다음 실패 회차가 BATCH_JOB_FAILED 를 다시 보내고 결과는 바뀌지 않는다`() {
        every { lock.tryAcquire(any(), any(), any(), any()) } returns true
        every { lock.release(any(), any()) } returns Unit
        val sent = java.util.concurrent.CopyOnWriteArrayList<OperatorAlertMessage>()
        every { alert.send(any()) } throws IllegalStateException("alert queue down") andThenAnswer {
            sent += firstArg<OperatorAlertMessage>()
        }
        val first = IllegalStateException("redis down 1")
        val second = IllegalStateException("redis down 2")

        val firstResult = executor.execute(config) { JobResult.Failure(first) }
        val secondResult = executor.execute(config) { JobResult.Failure(second) }

        assertThat(firstResult).isEqualTo(JobResult.Failure(first))
        assertThat(secondResult).isEqualTo(JobResult.Failure(second))
        assertThat(sent.map { it.code }).containsExactly("BATCH_JOB_FAILED")
        assertThat(sent.single().severity).isEqualTo(AlertSeverity.CRITICAL)
        assertThat(sent.single().attributes)
            .containsEntry("consecutive_failures", "2")
            .containsEntry("suppressed", "1")
    }

    private fun captureAlerts(): MutableList<OperatorAlertMessage> {
        val sent = java.util.concurrent.CopyOnWriteArrayList<OperatorAlertMessage>()
        every { alert.send(capture(sent)) } returns Unit
        return sent
    }
}
