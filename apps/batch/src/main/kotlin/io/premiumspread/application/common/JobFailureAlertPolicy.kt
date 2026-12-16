package io.premiumspread.application.common

import io.premiumspread.domain.job.JobId
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * Job 실패 알림을 JobId·원인 유형 기준으로 묶는다.
 *
 * - 연속 실패가 시작될 때와 그 streak 에서 처음 보는 원인 유형은 알린다.
 * - 같은 원인은 그 원인으로 마지막 알린 뒤 [cooldown] 이 지나야 다시 알린다.
 * - 실패 streak 뒤 첫 성공은 복구로 한 번 알린다.
 *
 * 상태는 프로세스 메모리다. 재기동하면 진행 중 장애의 첫 실패를 다시 알린다.
 * Skipped 결과는 호출하지 않는다(lock 미획득·종료는 건강 신호도 장애도 아니다).
 */
class JobFailureAlertPolicy(
    private val cooldown: Duration = DEFAULT_COOLDOWN,
) {
    data class FailureAlert(val consecutiveFailures: Int, val suppressed: Int)

    data class Recovery(val consecutiveFailures: Int, val suppressed: Int, val failingSince: Instant)

    private data class Streak(
        val failingSince: Instant,
        val consecutiveFailures: Int,
        val suppressedSinceAlert: Int,
        val suppressedTotal: Int,
        val lastAlertByCause: Map<String, Instant>,
    )

    private val streaks = ConcurrentHashMap<JobId, Streak>()

    /** 알려야 하면 알림 내용을, 억제하면 null 을 돌려준다. */
    fun onFailure(jobId: JobId, causeType: String, now: Instant): FailureAlert? {
        var decision: FailureAlert? = null
        streaks.compute(jobId) { _, current ->
            val failures = (current?.consecutiveFailures ?: 0) + 1
            val lastAlert = current?.lastAlertByCause?.get(causeType)
            val alert = lastAlert == null || Duration.between(lastAlert, now) >= cooldown
            if (alert) {
                decision = FailureAlert(failures, current?.suppressedSinceAlert ?: 0)
                Streak(
                    failingSince = current?.failingSince ?: now,
                    consecutiveFailures = failures,
                    suppressedSinceAlert = 0,
                    suppressedTotal = current?.suppressedTotal ?: 0,
                    lastAlertByCause = (current?.lastAlertByCause ?: emptyMap()) + (causeType to now),
                )
            } else {
                checkNotNull(current)
                current.copy(
                    consecutiveFailures = failures,
                    suppressedSinceAlert = current.suppressedSinceAlert + 1,
                    suppressedTotal = current.suppressedTotal + 1,
                )
            }
        }
        return decision
    }

    /** 실패 streak 이 있었으면 끝내고 복구 내용을, 없었으면 null 을 돌려준다. */
    fun onSuccess(jobId: JobId): Recovery? =
        streaks.remove(jobId)?.let { Recovery(it.consecutiveFailures, it.suppressedTotal, it.failingSince) }

    companion object {
        val DEFAULT_COOLDOWN: Duration = Duration.ofMinutes(10)
    }
}
