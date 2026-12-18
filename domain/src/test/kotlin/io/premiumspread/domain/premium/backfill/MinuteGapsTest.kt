package io.premiumspread.domain.premium.backfill

import java.time.Instant
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class MinuteGapsTest {
    private val base = Instant.parse("2026-12-10T00:00:00Z")

    private fun m(minute: Long): Instant = base.plusSeconds(minute * 60)

    @Test
    fun `앞뒤가 막힌 결측은 첫 결측 분부터 뒤 첫 분봉 전까지다`() {
        val observed = listOf(m(0), m(1), m(5), m(6))

        assertThat(MinuteGaps.find(observed, m(0), m(10))).containsExactly(MinuteGap(m(2), m(5)))
    }

    @Test
    fun `결측이 여러 개면 시작 순으로 모두 낸다`() {
        val observed = listOf(m(9), m(0), m(4), m(2))

        assertThat(MinuteGaps.find(observed, m(0), m(10)))
            .containsExactly(MinuteGap(m(1), m(2)), MinuteGap(m(3), m(4)), MinuteGap(m(5), m(9)))
    }

    @Test
    fun `마지막 분봉 뒤와 첫 분봉 앞의 결측은 공백이 아니다`() {
        val observed = listOf(m(3), m(4))

        assertThat(MinuteGaps.find(observed, m(0), m(10))).isEmpty()
    }

    @Test
    fun `연속 분봉과 빈 입력에는 공백이 없다`() {
        assertThat(MinuteGaps.find(listOf(m(0), m(1), m(2)), m(0), m(10))).isEmpty()
        assertThat(MinuteGaps.find(emptyList(), m(0), m(10))).isEmpty()
    }

    @Test
    fun `스캔 구간 밖 분봉은 공백의 경계로 쓰지 않는다`() {
        val observed = listOf(m(-5), m(2), m(4), m(12))

        assertThat(MinuteGaps.find(observed, m(0), m(10))).containsExactly(MinuteGap(m(3), m(4)))
    }

    @Test
    fun `분 안의 초 단위 시각은 그 분으로 본다`() {
        val observed = listOf(m(0).plusSeconds(59), m(3).plusSeconds(1))

        assertThat(MinuteGaps.find(observed, m(0), m(10))).containsExactly(MinuteGap(m(1), m(3)))
    }
}
