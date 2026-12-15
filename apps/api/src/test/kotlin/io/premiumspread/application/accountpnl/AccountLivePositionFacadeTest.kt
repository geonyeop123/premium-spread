package io.premiumspread.application.accountpnl

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.premiumspread.MemberFixtures
import io.premiumspread.application.common.ApplicationError
import io.premiumspread.application.common.ApplicationException
import io.premiumspread.domain.accountpnl.AccountLivePoint
import io.premiumspread.domain.accountpnl.AccountLivePositionReadPort
import io.premiumspread.domain.accountpnl.AccountLiveSnapshot
import io.premiumspread.domain.accountpnl.AccountOpenEpisodeReadPort
import io.premiumspread.domain.accountpnl.AccountPnlOwnerPolicy
import io.premiumspread.domain.accountpnl.OpenEpisodeRef
import io.premiumspread.domain.member.MemberService
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class AccountLivePositionFacadeTest {

    private lateinit var memberService: MemberService
    private lateinit var readPort: AccountLivePositionReadPort
    private lateinit var openEpisodePort: AccountOpenEpisodeReadPort

    private val ownerId = 1L
    private val otherId = 2L
    private val missingId = 3L
    private val ownerEmail = "pnl-owner@example.com"
    private val now = Instant.parse("2026-11-10T03:00:00Z")
    private val openedAt = Instant.parse("2026-11-10T01:00:00Z")

    @BeforeEach
    fun setUp() {
        memberService = mockk()
        readPort = mockk()
        openEpisodePort = mockk()
        every { memberService.findById(ownerId) } returns MemberFixtures.activeMember(email = ownerEmail, id = ownerId)
        every { memberService.findById(otherId) } returns MemberFixtures.activeMember(email = "x@example.com", id = otherId)
        every { memberService.findById(missingId) } returns null
        every { readPort.live() } returns FLAT_SNAPSHOT
        every { readPort.series(any(), any(), any(), any()) } returns emptyList()
        every { openEpisodePort.findOpenEpisode() } returns OpenEpisodeRef(7L, openedAt)
    }

    private fun facade(allowed: Set<String> = setOf(ownerEmail)) = AccountLivePositionFacade(
        memberService,
        AccountPnlOwnerPolicy(allowed),
        readPort,
        openEpisodePort,
        Clock.fixed(now, ZoneOffset.UTC),
    )

    @Test
    fun `비 owner 회원 없음 허가 목록 빔은 두 조회 모두 ACCOUNT_PNL_NOT_FOUND 이고 port 를 읽지 않는다`() {
        assertNotFound { facade().live(AccountLivePositionCriteria.Live(otherId)) }
        assertNotFound { facade().live(AccountLivePositionCriteria.Live(missingId)) }
        assertNotFound { facade(allowed = emptySet()).live(AccountLivePositionCriteria.Live(ownerId)) }
        assertNotFound { facade().series(AccountLivePositionCriteria.Series(otherId, null, null)) }

        verify(exactly = 0) { readPort.live() }
        verify(exactly = 0) { openEpisodePort.findOpenEpisode() }
    }

    @Test
    fun `비 owner 의 잘못된 범위는 400 이 아니라 404 다 (판정 먼저)`() {
        assertNotFound { facade().series(AccountLivePositionCriteria.Series(otherId, now, now)) }
    }

    @Test
    fun `owner 의 to 가 from 이하이면 INVALID_ARGUMENT 이고 port 를 읽지 않는다`() {
        assertThatThrownBy { facade().series(AccountLivePositionCriteria.Series(ownerId, now, now)) }
            .isInstanceOf(ApplicationException::class.java)
            .extracting { (it as ApplicationException).error }
            .isEqualTo(ApplicationError.INVALID_ARGUMENT)
        verify(exactly = 0) { openEpisodePort.findOpenEpisode() }
    }

    @Test
    fun `owner 의 live 는 고정 Clock 시각으로 계산한 상태를 준다`() {
        val result = facade().live(AccountLivePositionCriteria.Live(ownerId))

        assertThat(result.state).isEqualTo("FLAT")
        assertThat(result.asOf).isEqualTo(now)
        assertThat(result.holding).isNull()
    }

    @Test
    fun `series 기본 범위는 열린 시각부터 지금까지이고 버킷은 최소 60초다`() {
        every { readPort.series(7L, openedAt, now, 60) } returns
            listOf(AccountLivePoint(openedAt.plusSeconds(60), BigDecimal("1000"), BigDecimal("0.10"), BigDecimal("0.02")))

        val result = facade().series(AccountLivePositionCriteria.Series(ownerId, null, null))

        assertThat(result.episodeId).isEqualTo(7L)
        assertThat(result.from).isEqualTo(openedAt)
        assertThat(result.to).isEqualTo(now)
        assertThat(result.bucketSeconds).isEqualTo(60)
        assertThat(result.points.single().netKrw).isEqualByComparingTo("1000")
    }

    @Test
    fun `series 의 from 이 열린 시각보다 이르면 열린 시각으로 자르고 열린 시각 이전 to 는 port 를 읽지 않고 빈 점이다`() {
        facade().series(AccountLivePositionCriteria.Series(ownerId, openedAt.minusSeconds(3600), now))
        verify { readPort.series(7L, openedAt, now, 60) }

        val before = facade().series(AccountLivePositionCriteria.Series(ownerId, openedAt.minusSeconds(7200), openedAt))
        assertThat(before.points).isEmpty()
        verify(exactly = 1) { readPort.series(any(), any(), any(), any()) }
    }

    @Test
    fun `열린 건이 없으면 series 는 episodeId null 과 빈 점이다`() {
        every { openEpisodePort.findOpenEpisode() } returns null

        val result = facade().series(AccountLivePositionCriteria.Series(ownerId, null, null))

        assertThat(result.episodeId).isNull()
        assertThat(result.points).isEmpty()
        verify(exactly = 0) { readPort.series(any(), any(), any(), any()) }
    }

    private fun assertNotFound(block: () -> Unit) {
        assertThatThrownBy(block)
            .isInstanceOf(ApplicationException::class.java)
            .extracting { (it as ApplicationException).error }
            .isEqualTo(ApplicationError.ACCOUNT_PNL_NOT_FOUND)
    }

    private companion object {
        val FLAT_SNAPSHOT = AccountLiveSnapshot(null, null, null, null, emptyList(), null, null, null, null, null)
    }
}
