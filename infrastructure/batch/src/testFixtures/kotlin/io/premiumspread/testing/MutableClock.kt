package io.premiumspread.testing

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * 테스트가 시각을 직접 옮기는 [Clock]. Job executor 스레드와 테스트 스레드가 함께 읽어도 되게 동기화한다.
 * [withZone] 은 같은 시계를 돌려준다 - 시각을 옮기면 파생 시계도 따라간다.
 */
class MutableClock(private var now: Instant, private val clockZone: ZoneId = ZoneOffset.UTC) : Clock() {
    @Synchronized
    fun set(instant: Instant) {
        now = instant
    }

    @Synchronized
    fun advance(duration: Duration) {
        now = now.plus(duration)
    }

    @Synchronized
    override fun instant(): Instant = now

    override fun getZone(): ZoneId = clockZone

    override fun withZone(zone: ZoneId?): Clock = this
}
