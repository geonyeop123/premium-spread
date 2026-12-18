package io.premiumspread.config

import io.premiumspread.application.job.premium.PremiumBackfillSettings
import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * 인프라 정지 구간 김프 백필 설정 (`premium-backfill.*`, #195 design D4·D7). `enabled` 는 Job·Scheduler 조건만 읽고,
 * 꺼져 있으면 알림 게이트는 처음부터 열려 있다. 원천 연결 설정(`premium-backfill.source.*`)은 infrastructure 가 소유한다.
 */
@ConfigurationProperties(prefix = "premium-backfill")
data class PremiumBackfillProperties(
    val enabled: Boolean = true,
    val lookback: Duration = Duration.ofDays(7),
    val scanInterval: Duration = Duration.ofMinutes(10),
    val gateMaxWait: Duration = Duration.ofMinutes(30),
    val rollupSettle: Duration = Duration.ofMinutes(2),
    val flatFillMaxMinutes: Int = 5,
    val maxBatchesPerScan: Int = 3,
) {
    init {
        // 잘못된 값은 바인딩 시점에 PremiumBackfillSettings init 메시지로 기동 실패한다
        toSettings()
        require(!gateMaxWait.isNegative) { "premium-backfill.gate-max-wait must not be negative" }
    }

    fun toSettings(): PremiumBackfillSettings = PremiumBackfillSettings(
        lookback = lookback,
        scanInterval = scanInterval,
        rollupSettle = rollupSettle,
        flatFillMaxMinutes = flatFillMaxMinutes,
        maxBatchesPerScan = maxBatchesPerScan,
    )
}
