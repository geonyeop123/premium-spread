package io.premiumspread.domain.accountpnl

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class AccountPnlLedgerPolicyTest {
    private val pending = SettlementStatus.PENDING

    @Test
    fun `settledSeq 와 total 이 있으면 CONFIRMED`() {
        assertEquals(LedgerState.CONFIRMED, ledgerEpisode().ledgerState)
    }

    @Test
    fun `settledSeq 있고 total NULL 이면 MANUAL`() {
        assertEquals(LedgerState.MANUAL, ledgerEpisode(total = null).ledgerState)
    }

    @Test
    fun `settledSeq 없고 korea PENDING 이면 PENDING`() {
        val e = ledgerEpisode(status = LedgerEpisodeStatus.OPEN, koreaSettlement = pending, settledSeq = null, settledAt = null, total = null)
        assertEquals(LedgerState.PENDING, e.ledgerState)
        assertTrue(e.hasPendingEvent)
    }

    @Test
    fun `settledSeq 없고 foreign PENDING 이어도 PENDING`() {
        val e = ledgerEpisode(status = LedgerEpisodeStatus.OPEN, foreignSettlement = pending, settledSeq = null, settledAt = null, total = null)
        assertEquals(LedgerState.PENDING, e.ledgerState)
    }

    @Test
    fun `settledSeq 없고 CLOSED 면 쪽 상태가 null 이어도 PENDING`() {
        val e = ledgerEpisode(koreaSettlement = null, foreignSettlement = null, settledSeq = null, settledAt = null, total = null)
        assertEquals(LedgerState.PENDING, e.ledgerState)
        assertTrue(e.hasPendingEvent)
    }

    @Test
    fun `정리 사건 없이 보유 중이면 NONE`() {
        val e = ledgerEpisode(status = LedgerEpisodeStatus.OPEN, koreaSettlement = null, foreignSettlement = null, settledSeq = null, settledAt = null, total = null)
        assertEquals(LedgerState.NONE, e.ledgerState)
        assertFalse(e.hasPendingEvent)
    }

    @Test
    fun `확정 뒤 새 PENDING 건은 CONFIRMED 이면서 pending 으로도 센다`() {
        val e = ledgerEpisode(koreaSettlement = pending)
        assertEquals(LedgerState.CONFIRMED, e.ledgerState)
        assertTrue(e.hasPendingEvent)
        val s = AccountPnlLedgerPolicy.summarize(listOf(e), null)
        assertEquals(1, s.confirmedCount)
        assertEquals(1, s.pendingCount)
        assertEquals(0, BigDecimal("100").compareTo(s.confirmedTotalKrw))
    }

    @Test
    fun `혼합 픽스처 합계와 건수`() {
        val list = listOf(
            ledgerEpisode(id = 1, total = BigDecimal("100")),
            ledgerEpisode(id = 2, total = BigDecimal("-30.5")),
            ledgerEpisode(id = 3, total = null),
            ledgerEpisode(id = 4, koreaSettlement = pending, settledSeq = null, settledAt = null, total = null),
            ledgerEpisode(id = 5, status = LedgerEpisodeStatus.OPEN, koreaSettlement = null, foreignSettlement = null, settledSeq = null, settledAt = null, total = null),
        )
        val s = AccountPnlLedgerPolicy.summarize(list, null)
        assertEquals(0, BigDecimal("69.5").compareTo(s.confirmedTotalKrw))
        assertEquals(2, s.confirmedCount)
        assertEquals(1, s.manualCount)
        assertEquals(1, s.pendingCount)
        assertNull(s.seedKrw)
        assertNull(s.returnPercent)
    }

    @Test
    fun `MANUAL 건의 korea 값을 바꿔도 합계는 불변`() {
        val a = AccountPnlLedgerPolicy.summarize(
            listOf(ledgerEpisode(id = 1), ledgerEpisode(id = 2, total = null, koreaRealizedKrw = BigDecimal("5"))),
            null,
        )
        val b = AccountPnlLedgerPolicy.summarize(
            listOf(ledgerEpisode(id = 1), ledgerEpisode(id = 2, total = null, koreaRealizedKrw = BigDecimal("5000000"))),
            null,
        )
        assertEquals(a.confirmedTotalKrw, b.confirmedTotalKrw)
        assertEquals(a.curve, b.curve)
    }

    @Test
    fun `MANUAL total 을 0 으로 바꾸면 CONFIRMED 로 분류가 갈린다`() {
        val manual = AccountPnlLedgerPolicy.summarize(listOf(ledgerEpisode(total = null)), null)
        val zero = AccountPnlLedgerPolicy.summarize(listOf(ledgerEpisode(total = BigDecimal.ZERO)), null)
        assertEquals(1, manual.manualCount)
        assertEquals(0, zero.manualCount)
        assertEquals(1, zero.confirmedCount)
    }

    @Test
    fun `toString 은 금액을 담지 않는다`() {
        val text = ledgerEpisode(id = 7, total = BigDecimal("123456789")).toString()
        assertFalse(text.contains("123456789"))
        assertFalse(text.contains("999"))
        assertTrue(text.contains("7"))
    }

    @Test
    fun `owner 정책 - 빈 목록은 아무도 허가하지 않는다`() {
        assertFalse(AccountPnlOwnerPolicy(emptyList()).isAuthorized("a@b.com"))
        assertFalse(AccountPnlOwnerPolicy(listOf(" ", "")).isAuthorized(""))
    }

    @Test
    fun `owner 정책 - trim 과 정확 일치`() {
        val p = AccountPnlOwnerPolicy(listOf("  Owner@Example.com "))
        assertEquals(setOf("Owner@Example.com"), p.allowedEmails)
        assertTrue(p.isAuthorized("Owner@Example.com"))
        assertFalse(p.isAuthorized("owner@example.com"))
        assertFalse(p.isAuthorized(null))
    }
}
