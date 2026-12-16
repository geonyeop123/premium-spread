package io.premiumspread.interfaces.scheduling

import io.premiumspread.application.job.fx.FxIngestionJob
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 기동 후 `startup-delay` 뒤 1회, 그 뒤로 `fixed-rate` 주기로 환율을 수집한다. 트리거는 하나다(#215). */
@Component
@ConditionalOnBatchScheduling
class ExchangeRateScheduler(
    private val job: FxIngestionJob,
) {
    @Scheduled(
        fixedRateString = "\${batch.scheduling.exchange-rate.fixed-rate:300000}",
        initialDelayString = "\${batch.scheduling.exchange-rate.startup-delay:5000}",
    )
    fun fetchExchangeRate() {
        job.run()
    }
}
