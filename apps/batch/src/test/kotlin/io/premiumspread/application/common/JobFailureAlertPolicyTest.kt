package io.premiumspread.application.common

import io.premiumspread.domain.job.JobId
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

class JobFailureAlertPolicyTest {
    private val policy = JobFailureAlertPolicy(cooldown = Duration.ofMinutes(10))
    private val t0 = Instant.parse("2026-07-14T00:00:00Z")
    private val redisDown = IllegalStateException::class.java.name
    private val timeout = JobExecutionTimeoutException::class.java.name

    @Test
    fun `같은 원인으로 cooldown 안에 5회 연속 실패하면 첫 실패만 알린다`() {
        val decisions = (0 until 5).map { policy.onFailure(JobId.FX_INGESTION, redisDown, t0.plusSeconds(it.toLong())) }

        assertThat(decisions.filterNotNull()).containsExactly(JobFailureAlertPolicy.FailureAlert(1, 0))
        assertThat(decisions.drop(1)).containsOnlyNulls()
    }

    @Test
    fun `실패 뒤 성공은 복구를 한 번 내고 이어진 성공은 내지 않는다`() {
        repeat(5) { policy.onFailure(JobId.FX_INGESTION, redisDown, t0.plusSeconds(it.toLong())) }

        val recovery = policy.onSuccess(JobId.FX_INGESTION)
        val next = policy.onSuccess(JobId.FX_INGESTION)

        assertThat(recovery).isEqualTo(JobFailureAlertPolicy.Recovery(consecutiveFailures = 5, suppressed = 4, failingSince = t0))
        assertThat(next).isNull()
    }

    @Test
    fun `실패가 없던 Job 의 성공은 복구를 내지 않는다`() {
        assertThat(policy.onSuccess(JobId.FX_INGESTION)).isNull()
    }

    @Test
    fun `같은 streak 안에서 처음 보는 원인은 한 번 더 알린다`() {
        policy.onFailure(JobId.FX_INGESTION, redisDown, t0)
        policy.onFailure(JobId.FX_INGESTION, redisDown, t0.plusSeconds(1))

        val newCause = policy.onFailure(JobId.FX_INGESTION, timeout, t0.plusSeconds(2))
        val repeated = policy.onFailure(JobId.FX_INGESTION, timeout, t0.plusSeconds(3))

        assertThat(newCause).isEqualTo(JobFailureAlertPolicy.FailureAlert(consecutiveFailures = 3, suppressed = 1))
        assertThat(repeated).isNull()
    }

    @Test
    fun `cooldown 이 지난 같은 원인은 다시 알리고 그동안 억제한 건수를 싣는다`() {
        policy.onFailure(JobId.FX_INGESTION, redisDown, t0)
        policy.onFailure(JobId.FX_INGESTION, redisDown, t0.plusSeconds(60))
        policy.onFailure(JobId.FX_INGESTION, redisDown, t0.plusSeconds(120))
        val beforeCooldown = policy.onFailure(JobId.FX_INGESTION, redisDown, t0.plus(Duration.ofMinutes(10)).minusMillis(1))

        val afterCooldown = policy.onFailure(JobId.FX_INGESTION, redisDown, t0.plus(Duration.ofMinutes(10)))
        val afterRealert = policy.onFailure(JobId.FX_INGESTION, redisDown, t0.plus(Duration.ofMinutes(11)))

        assertThat(beforeCooldown).isNull()
        assertThat(afterCooldown).isEqualTo(JobFailureAlertPolicy.FailureAlert(consecutiveFailures = 5, suppressed = 3))
        assertThat(afterRealert).isNull()
    }

    @Test
    fun `복구 뒤 같은 원인 실패는 새 streak 의 시작으로 다시 알린다`() {
        policy.onFailure(JobId.FX_INGESTION, redisDown, t0)
        policy.onSuccess(JobId.FX_INGESTION)

        assertThat(policy.onFailure(JobId.FX_INGESTION, redisDown, t0.plusSeconds(1)))
            .isEqualTo(JobFailureAlertPolicy.FailureAlert(1, 0))
    }

    @Test
    fun `JobId 가 다르면 streak 은 독립이다`() {
        policy.onFailure(JobId.FX_INGESTION, redisDown, t0)

        val other = policy.onFailure(JobId.PREMIUM_REALTIME, redisDown, t0.plusSeconds(1))
        val recoveredOther = policy.onSuccess(JobId.PREMIUM_REALTIME)

        assertThat(other).isEqualTo(JobFailureAlertPolicy.FailureAlert(1, 0))
        assertThat(recoveredOther?.consecutiveFailures).isEqualTo(1)
        assertThat(policy.onFailure(JobId.FX_INGESTION, redisDown, t0.plusSeconds(2))).isNull()
    }

    @Test
    fun `보내지 못한 실패 알림은 되돌려 다음 같은 원인 실패가 다시 알리고 못 보낸 회차를 억제 건수에 싣는다`() {
        policy.onFailure(JobId.FX_INGESTION, redisDown, t0)
        policy.onAlertNotSent(JobId.FX_INGESTION, redisDown, t0, JobFailureAlertPolicy.FailureAlert(1, 0))

        val retried = policy.onFailure(JobId.FX_INGESTION, redisDown, t0.plusSeconds(1))
        val afterRetry = policy.onFailure(JobId.FX_INGESTION, redisDown, t0.plusSeconds(2))

        assertThat(retried).isEqualTo(JobFailureAlertPolicy.FailureAlert(consecutiveFailures = 2, suppressed = 1))
        assertThat(afterRetry).isNull()
        assertThat(policy.onSuccess(JobId.FX_INGESTION))
            .isEqualTo(JobFailureAlertPolicy.Recovery(consecutiveFailures = 3, suppressed = 2, failingSince = t0))
    }
}
