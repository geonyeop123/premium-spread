package io.premiumspread.interfaces.scheduling

import io.mockk.every
import io.mockk.mockk
import io.premiumspread.application.common.JobResult
import io.premiumspread.application.job.fx.FxIngestionJob
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.env.MapPropertySource
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.Scheduled
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** 기동 시 환율 수집은 1회만 돌고 그 뒤로는 주기 실행만 한다 (#215). */
class ExchangeRateSchedulerTriggerTest {

    @Test
    fun `환율 트리거는 기동 직후 1회만 실행된다`() {
        val calls = AtomicInteger()
        val firstCall = CountDownLatch(1)
        val job = mockk<FxIngestionJob>()
        every { job.run() } answers {
            calls.incrementAndGet()
            firstCall.countDown()
            JobResult.Success
        }

        AnnotationConfigApplicationContext().use { context ->
            context.environment.propertySources.addFirst(
                MapPropertySource(
                    "exchange-rate-trigger",
                    mapOf(
                        "batch.scheduling.exchange-rate.fixed-rate" to "3600000",
                        "batch.scheduling.exchange-rate.startup-delay" to "50",
                    ),
                ),
            )
            context.beanFactory.registerSingleton("fxIngestionJob", job)
            context.register(TriggerConfig::class.java)
            context.refresh()

            assertThat(firstCall.await(5, TimeUnit.SECONDS)).isTrue()
            // 기동 직후 겹치는 두 번째 트리거가 있다면 이 사이에 돈다.
            TimeUnit.MILLISECONDS.sleep(SETTLE_MILLIS)
        }

        assertThat(calls.get()).isEqualTo(1)
    }

    @Test
    fun `환율 스케줄러의 트리거는 기동 지연을 쓰는 주기 트리거 하나뿐이다`() {
        val triggers = ExchangeRateScheduler::class.java.declaredMethods.mapNotNull { it.getAnnotation(Scheduled::class.java) }

        assertThat(triggers).hasSize(1)
        assertThat(triggers.single().fixedRateString).isEqualTo("\${batch.scheduling.exchange-rate.fixed-rate:300000}")
        assertThat(triggers.single().initialDelayString).isEqualTo("\${batch.scheduling.exchange-rate.startup-delay:5000}")
    }

    @Configuration
    @EnableScheduling
    class TriggerConfig {
        @Bean
        fun exchangeRateScheduler(job: FxIngestionJob) = ExchangeRateScheduler(job)
    }

    private companion object {
        const val SETTLE_MILLIS = 500L
    }
}
