package io.premiumspread.domain.accountpnl

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal

class AccountPnlLedgerReturnTest {
    private fun ret(total: String?, seed: String?): BigDecimal? = AccountPnlLedgerPolicy.summarize(
        if (total == null) emptyList() else listOf(ledgerEpisode(total = BigDecimal(total))),
        seed?.let { SeedKrw(BigDecimal(it)) },
    ).returnPercent

    @Test
    fun `수익률은 scale 2 HALF_UP`() {
        assertEquals(BigDecimal("1.23"), ret("12345", "1000000"))
        assertEquals(BigDecimal("0.01"), ret("5", "100000"))
        assertEquals(BigDecimal("0.00"), ret("4", "100000"))
        assertEquals(BigDecimal("-1.00"), ret("-10", "1000"))
        assertEquals(BigDecimal("33.33"), ret("1", "3"))
    }

    @Test
    fun `seed 가 없으면 null`() {
        assertNull(ret("100", null))
    }

    @Test
    fun `확정 건이 없으면 0_00`() {
        assertEquals(BigDecimal("0.00"), ret(null, "1000"))
    }

    @Test
    fun `seed 는 양수여야 한다`() {
        assertThrows<IllegalArgumentException> { SeedKrw(BigDecimal.ZERO) }
        assertThrows<IllegalArgumentException> { SeedKrw(BigDecimal("-1")) }
    }
}
