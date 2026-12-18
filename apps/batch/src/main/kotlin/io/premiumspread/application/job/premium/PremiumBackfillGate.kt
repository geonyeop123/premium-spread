package io.premiumspread.application.job.premium

import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 기동 뒤 첫 백필 정리가 끝나기 전에 30분 김프 관측에 기대는 알림(일일 요약·박스 정시 보고·박스 미계산)을 묶어 둔다
 * (#195 design D3-A). [PremiumBackfillJob] 이 대기도 실패도 없는 정리를 마쳤을 때만 [open] 한다. 실패만 이어지면
 * 기동 후 [maxWait] 이 지난 뒤 degraded 모드로 열어 알림이 무기한 막히지 않게 한다.
 */
class PremiumBackfillGate(
    private val clock: Clock,
    private val maxWait: Duration,
    initiallyOpen: Boolean,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val startedAt: Instant = clock.instant()
    private val opened = AtomicBoolean(initiallyOpen)
    private val degradedWarned = AtomicBoolean(false)

    fun isOpen(): Boolean {
        if (opened.get()) return true
        if (Duration.between(startedAt, clock.instant()) < maxWait) return false
        if (degradedWarned.compareAndSet(false, true)) {
            log.warn("Premium backfill gate opened in degraded mode: backfill did not settle within {}", maxWait)
        }
        return true
    }

    fun open() {
        if (opened.compareAndSet(false, true)) log.info("Premium backfill gate opened")
    }

    companion object {
        /** 백필 Job 이 없는 환경과 기존 테스트용. 처음부터 열려 있다. */
        val OPEN = PremiumBackfillGate(Clock.systemUTC(), Duration.ZERO, initiallyOpen = true)
    }
}
