package io.premiumspread.domain.accountpnl

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.YearMonth
import java.util.TimeZone

class AccountPnlLedgerMonthTest {
    private fun at(s: String) = Instant.parse(s)

    private fun monthsOf(vararg settled: Pair<Long, String>) = AccountPnlLedgerPolicy.summarize(
        settled.map { (id, t) -> ledgerEpisode(id = id, settledAt = at(t), total = BigDecimal("10")) },
        null,
    ).months

    @Test
    fun `UTC 월말 15시00분은 KST 다음 달로 넘어간다`() {
        val months = monthsOf(1L to "2026-01-31T14:59:59.999999Z", 2L to "2026-01-31T15:00:00Z")
        assertEquals(listOf(YearMonth.of(2026, 1), YearMonth.of(2026, 2)), months.map { it.month })
        assertEquals(listOf(1, 1), months.map { it.count })
    }

    @Test
    fun `months 는 오름차순이고 월 합계를 낸다`() {
        val months = monthsOf(1L to "2026-03-10T00:00:00Z", 2L to "2026-01-10T00:00:00Z", 3L to "2026-03-11T00:00:00Z")
        assertEquals(listOf(YearMonth.of(2026, 1), YearMonth.of(2026, 3)), months.map { it.month })
        assertEquals(0, BigDecimal("20").compareTo(months[1].totalKrw))
        assertEquals(2, months[1].count)
    }

    @Test
    fun `JVM 기본 timezone 과 무관하다`() {
        val original = TimeZone.getDefault()
        try {
            val results = listOf("UTC", "America/New_York").map { tz ->
                TimeZone.setDefault(TimeZone.getTimeZone(tz))
                monthsOf(1L to "2026-01-31T14:59:59.999999Z", 2L to "2026-01-31T15:00:00Z").map { it.month }
            }
            assertEquals(results[0], results[1])
            assertEquals(listOf(YearMonth.of(2026, 1), YearMonth.of(2026, 2)), results[0])
        } finally {
            TimeZone.setDefault(original)
        }
    }

    @Test
    fun `곡선은 settledAt 과 id 순으로 누적한다`() {
        val s = AccountPnlLedgerPolicy.summarize(
            listOf(
                ledgerEpisode(id = 3, settledAt = at("2026-01-05T00:00:00Z"), total = BigDecimal("-5")),
                ledgerEpisode(id = 2, settledAt = at("2026-01-02T00:00:00Z"), total = BigDecimal("10")),
                ledgerEpisode(id = 1, settledAt = at("2026-01-02T00:00:00Z"), total = BigDecimal("20")),
            ),
            null,
        )
        assertEquals(listOf(1L, 2L, 3L), s.curve.map { it.episodeId })
        assertEquals(listOf(20, 30, 25), s.curve.map { it.cumulativeKrw.toInt() })
        assertEquals(listOf(20, 10, -5), s.curve.map { it.totalKrw.toInt() })
    }
}
