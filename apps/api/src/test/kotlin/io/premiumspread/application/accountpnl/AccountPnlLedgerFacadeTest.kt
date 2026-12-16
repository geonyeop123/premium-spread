package io.premiumspread.application.accountpnl

import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import io.premiumspread.MemberFixtures
import io.premiumspread.application.common.ApplicationError
import io.premiumspread.application.common.ApplicationException
import io.premiumspread.domain.accountpnl.AccountPnlLedgerReadPort
import io.premiumspread.domain.accountpnl.AccountPnlOwnerPolicy
import io.premiumspread.domain.accountpnl.LedgerCursor
import io.premiumspread.domain.accountpnl.LedgerEpisode
import io.premiumspread.domain.accountpnl.LedgerEpisodeStatus
import io.premiumspread.domain.accountpnl.LedgerPage
import io.premiumspread.domain.accountpnl.LedgerState
import io.premiumspread.domain.accountpnl.SeedKrw
import io.premiumspread.domain.member.MemberService
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.math.BigDecimal
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.Base64

class AccountPnlLedgerFacadeTest {

    private lateinit var memberService: MemberService
    private lateinit var readPort: AccountPnlLedgerReadPort

    private val ownerId = 1L
    private val otherId = 2L
    private val missingId = 3L
    private val ownerEmail = "pnl-owner@example.com"

    @BeforeEach
    fun setUp() {
        memberService = mockk()
        readPort = mockk()
        every { memberService.findById(ownerId) } returns MemberFixtures.activeMember(email = ownerEmail, id = ownerId)
        every { memberService.findById(otherId) } returns
            MemberFixtures.activeMember(email = "someone@example.com", id = otherId)
        every { memberService.findById(missingId) } returns null
        every { readPort.page(any(), any(), any(), any()) } returns LedgerPage(emptyList(), null)
        every { readPort.summaryInputs() } returns emptyList()
    }

    private fun facade(allowed: Set<String> = setOf(ownerEmail), seed: SeedKrw? = null) = AccountPnlLedgerFacade(
        memberService,
        AccountPnlOwnerPolicy(allowed),
        readPort,
        AccountPnlLedgerSettings(seed),
    )

    private fun episodes(
        memberId: Long = ownerId,
        from: Instant? = null,
        to: Instant? = null,
        cursor: String? = null,
        size: Int = 100,
    ) = AccountPnlLedgerCriteria.Episodes(memberId, from, to, cursor, size)

    // --- owner 판정 (D1·D2) ---

    @Test
    fun `허가 목록 밖 회원은 두 조회 모두 ACCOUNT_PNL_NOT_FOUND 이고 port 를 읽지 않는다`() {
        assertNotFound { facade().episodes(episodes(memberId = otherId)) }
        assertNotFound { facade().summary(AccountPnlLedgerCriteria.Summary(otherId)) }

        verify(exactly = 0) { readPort.page(any(), any(), any(), any()) }
        verify(exactly = 0) { readPort.summaryInputs() }
    }

    @Test
    fun `회원 행이 없으면 ACCOUNT_PNL_NOT_FOUND 다`() {
        assertNotFound { facade().episodes(episodes(memberId = missingId)) }
        assertNotFound { facade().summary(AccountPnlLedgerCriteria.Summary(missingId)) }
        verify(exactly = 0) { readPort.summaryInputs() }
    }

    @Test
    fun `허가 목록이 비면 owner 이메일 회원도 ACCOUNT_PNL_NOT_FOUND 다`() {
        assertNotFound { facade(allowed = emptySet()).episodes(episodes()) }
        assertNotFound { facade(allowed = emptySet()).summary(AccountPnlLedgerCriteria.Summary(ownerId)) }
        verify(exactly = 0) { readPort.page(any(), any(), any(), any()) }
        verify(exactly = 0) { readPort.summaryInputs() }
    }

    @Test
    fun `owner 판정이 입력 검증보다 먼저다 — 비owner 의 잘못된 요청도 404 다`() {
        val t = Instant.parse("2026-11-10T00:00:00Z")
        assertNotFound { facade().episodes(episodes(memberId = otherId, from = t, to = t)) }
        assertNotFound { facade().episodes(episodes(memberId = otherId, size = 0)) }
        assertNotFound { facade().episodes(episodes(memberId = otherId, cursor = "!!")) }
    }

    // --- 입력 검증 (D3, 400) ---

    @Test
    fun `to 가 from 이하면 INVALID_ARGUMENT 이고 port 를 읽지 않는다`() {
        val t = Instant.parse("2026-11-10T00:00:00Z")
        assertInvalid { facade().episodes(episodes(from = t, to = t)) }
        assertInvalid { facade().episodes(episodes(from = t, to = t.minusNanos(1000))) }
        verify(exactly = 0) { readPort.page(any(), any(), any(), any()) }
    }

    @ParameterizedTest
    @ValueSource(ints = [0, -1, 501])
    fun `size 가 1~500 밖이면 INVALID_ARGUMENT 다`(size: Int) {
        assertInvalid { facade().episodes(episodes(size = size)) }
        verify(exactly = 0) { readPort.page(any(), any(), any(), any()) }
    }

    @ParameterizedTest
    @ValueSource(ints = [1, 500])
    fun `size 경계 1 과 500 은 받는다`(size: Int) {
        facade().episodes(episodes(size = size))
        verify { readPort.page(null, null, null, size) }
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "not base64 !!",
            "MTIz", // "123" — 구분자 없음
            "YWJjOjE", // "abc:1"
            "MTIzOmFiYw", // "123:abc"
            "MTIzOjA", // "123:0" — id 는 양수
            "MTIzOjE6Mg", // "123:1:2"
            "",
        ],
    )
    fun `디코딩할 수 없는 cursor 는 INVALID_ARGUMENT 다`(cursor: String) {
        assertInvalid { facade().episodes(episodes(cursor = cursor)) }
        verify(exactly = 0) { readPort.page(any(), any(), any(), any()) }
    }

    // --- 커서 ---

    @Test
    fun `nextCursor 는 base64url 의 epochMicros 콜론 id 이고 다시 넘기면 같은 커서로 읽는다`() {
        val openedAt = Instant.parse("2026-11-10T03:04:05.123456Z")
        every { readPort.page(null, null, null, 2) } returns LedgerPage(listOf(episode(7, openedAt)), LedgerCursor(openedAt, 7))

        val page = facade().episodes(episodes(size = 2))

        val raw = String(Base64.getUrlDecoder().decode(page.nextCursor), StandardCharsets.UTF_8)
        assertThat(raw).isEqualTo("1794279845123456:7")
        assertThat(page.nextCursor).doesNotContain("=", "+", "/")

        val captured = slot<LedgerCursor>()
        every { readPort.page(any(), any(), capture(captured), any()) } returns LedgerPage(emptyList(), null)
        val next = facade().episodes(episodes(cursor = page.nextCursor, size = 2))

        assertThat(captured.captured).isEqualTo(LedgerCursor(openedAt, 7))
        assertThat(next.nextCursor).isNull()
    }

    @Test
    fun `from to 를 그대로 port 에 넘기고 건을 Result 로 옮긴다`() {
        val from = Instant.parse("2026-11-01T00:00:00Z")
        val to = Instant.parse("2026-12-01T00:00:00Z")
        val e = episode(3, Instant.parse("2026-11-05T00:00:00Z"))
        every { readPort.page(from, to, null, 100) } returns LedgerPage(listOf(e), null)

        val page = facade().episodes(episodes(from = from, to = to))

        assertThat(page.episodes.map { it.id }).containsExactly(3L)
        assertThat(page.episodes.single().ledgerState).isEqualTo(LedgerState.NONE.name)
        assertThat(page.nextCursor).isNull()
    }

    // --- 요약 ---

    @Test
    fun `요약은 설정 시드로 수익률을 내고 시드가 없으면 null 이다`() {
        val settled = episode(1, Instant.parse("2026-11-01T00:00:00Z")).copy(
            status = LedgerEpisodeStatus.CLOSED,
            closedAt = Instant.parse("2026-11-02T00:00:00Z"),
            settledSeq = 1,
            settledAt = Instant.parse("2026-11-02T00:00:00Z"),
            totalRealizedKrw = BigDecimal("123456"),
        )
        every { readPort.summaryInputs() } returns listOf(settled)

        val withSeed = facade(seed = SeedKrw(BigDecimal("10000000"))).summary(AccountPnlLedgerCriteria.Summary(ownerId))
        assertThat(withSeed.confirmedTotalKrw).isEqualByComparingTo("123456")
        assertThat(withSeed.counts).isEqualTo(AccountPnlLedgerResult.Counts(confirmed = 1, manual = 0, pending = 0))
        assertThat(withSeed.seedKrw).isEqualByComparingTo("10000000")
        assertThat(withSeed.returnPercent).isEqualByComparingTo("1.23")

        val withoutSeed = facade().summary(AccountPnlLedgerCriteria.Summary(ownerId))
        assertThat(withoutSeed.seedKrw).isNull()
        assertThat(withoutSeed.returnPercent).isNull()
    }

    private fun episode(id: Long, openedAt: Instant) = LedgerEpisode(
        id = id,
        status = LedgerEpisodeStatus.OPEN,
        openedAt = openedAt,
        closedAt = null,
        koreaSettlement = null,
        foreignSettlement = null,
        settlementFailure = null,
        settledSeq = null,
        settledAt = null,
        koreaRealizedKrw = null,
        foreignRealizedPnlUsdt = null,
        foreignCommissionUsdt = null,
        foreignFundingUsdt = null,
        fxRate = null,
        fxObservedAt = null,
        totalRealizedKrw = null,
    )

    private fun assertNotFound(call: () -> Unit) {
        assertThatThrownBy(call)
            .isInstanceOfSatisfying(ApplicationException::class.java) {
                assertThat(it.error).isEqualTo(ApplicationError.ACCOUNT_PNL_NOT_FOUND)
            }
    }

    private fun assertInvalid(call: () -> Unit) {
        assertThatThrownBy(call)
            .isInstanceOfSatisfying(ApplicationException::class.java) {
                assertThat(it.error).isEqualTo(ApplicationError.INVALID_ARGUMENT)
            }
    }
}
