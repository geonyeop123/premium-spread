package io.premiumspread.domain.common.time

import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * zone 정시 버킷. 범위는 `[start, start + 1h)` 다.
 * 오프셋이 정수 시간인 zone(예: Asia/Seoul)을 전제한다 — 30분 오프셋 zone 의 정시는 UTC 정시와 어긋난다.
 */
object HourBucket {
    fun start(at: Instant, zone: ZoneId): Instant = at.atZone(zone).truncatedTo(ChronoUnit.HOURS).toInstant()
}
