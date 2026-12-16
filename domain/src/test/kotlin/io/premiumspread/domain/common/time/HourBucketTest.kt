package io.premiumspread.domain.common.time

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.ZoneId

class HourBucketTest {
    private val zone = ZoneId.of("Asia/Seoul")

    @Test
    fun `정시 버킷 경계는 zone 정시로 내림한다`() {
        assertThat(HourBucket.start(Instant.parse("2026-10-20T01:59:59.999Z"), zone))
            .isEqualTo(Instant.parse("2026-10-20T01:00:00Z"))
        assertThat(HourBucket.start(Instant.parse("2026-10-20T02:00:00Z"), zone))
            .isEqualTo(Instant.parse("2026-10-20T02:00:00Z"))
        assertThat(HourBucket.start(Instant.parse("2026-10-20T00:00:05Z"), zone))
            .isEqualTo(Instant.parse("2026-10-20T00:00:00Z"))
    }
}
