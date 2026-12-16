package io.premiumspread.application.common

import io.premiumspread.domain.job.JobLock
import io.premiumspread.support.BatchIntegrationTestBase
import io.premiumspread.support.FixedClockTestConfig
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Import
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@Import(FixedClockTestConfig::class)
class DuplicateJobLockIntegrationTest : BatchIntegrationTestBase() {
    @Autowired
    lateinit var jobLock: JobLock

    @Test
    fun `two scheduler instances cannot hold the same distributed lock`() {
        val pool = Executors.newFixedThreadPool(2)
        val start = CountDownLatch(1)
        val attempted = CountDownLatch(2)
        val release = CountDownLatch(1)
        val attempts = (1..2).map { instance ->
            pool.submit<Boolean> {
                start.await()
                val owner = "instance-$instance"
                val acquired = jobLock.tryAcquire(
                    "lock:test:duplicate",
                    owner,
                    Duration.ofSeconds(5),
                    FixedClockTestConfig.FIXED_INSTANT,
                )
                attempted.countDown()
                if (acquired) {
                    release.await(2, TimeUnit.SECONDS)
                    jobLock.release("lock:test:duplicate", owner)
                }
                acquired
            }
        }

        start.countDown()
        // 두 스레드 모두 tryAcquire 를 끝낸 뒤에만 승자가 lock 을 놓는다.
        assertThat(attempted.await(3, TimeUnit.SECONDS)).isTrue()
        release.countDown()
        val results = attempts.map { it.get(3, TimeUnit.SECONDS) }
        pool.shutdownNow()

        assertThat(results.count { it }).isEqualTo(1)
    }

    @Test
    fun `owner token만 lease를 갱신하고 lock을 해제할 수 있다`() {
        val key = "lock:test:owner-token"
        val lease = Duration.ofSeconds(5)
        val now = FixedClockTestConfig.FIXED_INSTANT
        assertThat(jobLock.tryAcquire(key, "owner-a", lease, now)).isTrue()

        assertThat(jobLock.renew(key, "owner-b", lease)).isFalse()
        jobLock.release(key, "owner-b")
        assertThat(jobLock.tryAcquire(key, "owner-b", lease, now)).isFalse()

        val ttlBeforeRenew = redisTemplate.getExpire(key, TimeUnit.MILLISECONDS)
        // acquire lease 보다 긴 lease 로 갱신하므로 시간 경과 없이도 TTL 증가가 드러난다.
        assertThat(jobLock.renew(key, "owner-a", Duration.ofSeconds(30))).isTrue()
        val ttlAfterRenew = redisTemplate.getExpire(key, TimeUnit.MILLISECONDS)
        assertThat(ttlAfterRenew).isGreaterThan(ttlBeforeRenew)
        assertThat(jobLock.tryAcquire(key, "owner-b", lease, now)).isFalse()

        jobLock.release(key, "owner-a")
        assertThat(jobLock.tryAcquire(key, "owner-b", lease, now)).isTrue()
        jobLock.release(key, "owner-b")
    }
}
