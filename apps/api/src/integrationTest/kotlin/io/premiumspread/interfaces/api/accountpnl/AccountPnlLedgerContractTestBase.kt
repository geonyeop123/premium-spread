package io.premiumspread.interfaces.api.accountpnl

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import io.premiumspread.config.TestConfig
import io.premiumspread.domain.member.Member
import io.premiumspread.domain.member.MemberRepository
import io.premiumspread.testcontainers.MySqlTestContainersConfig
import io.premiumspread.testcontainers.RedisTestContainersConfig
import io.premiumspread.utils.DatabaseCleanUp
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import java.sql.Timestamp
import java.time.Instant

/** `@TestPropertySource` 인자는 컴파일 상수여야 해서 최상위 `const` 로 둔다. fixture 회원과 한 글자도 갈리지 않게 한다. */
internal const val ACCOUNT_PNL_OWNER_EMAIL = "pnl-owner@example.com"

/**
 * 확정 손익 장부 계약 테스트 공통 설치 (#183 dod AC1·AC9).
 *
 * 허가 목록에는 [OWNER_EMAIL] 만 넣고 시드는 비운다(시드 미설정이 기본 계약). 거래 준비 허가 목록 env 가
 * 개발자 환경에 있어도 새지 않도록 `account-pnl.owner.allowed-emails` 를 직접 고정한다.
 *
 * `account_position_episode` 와 관측·분해·레그·monitor state·latest 는 JPA entity 가 아니라 `DatabaseCleanUp` 이 비우지 않는다
 * — 매 테스트 전에 FK 자식부터 직접 지운다. 열린 포지션 계약 테스트(#198)도 이 base 를 쓴다.
 */
@Tag("integration")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(
    properties = [
        "account-pnl.owner.allowed-emails=$ACCOUNT_PNL_OWNER_EMAIL",
        "account-pnl.seed-krw=",
    ],
)
@Import(MySqlTestContainersConfig::class, RedisTestContainersConfig::class, TestConfig::class)
abstract class AccountPnlLedgerContractTestBase {

    @Autowired
    protected lateinit var mockMvc: MockMvc

    @Autowired
    protected lateinit var objectMapper: ObjectMapper

    @Autowired
    protected lateinit var databaseCleanUp: DatabaseCleanUp

    @Autowired
    protected lateinit var redisTemplate: StringRedisTemplate

    @Autowired
    protected lateinit var memberRepository: MemberRepository

    @Autowired
    protected lateinit var passwordEncoder: PasswordEncoder

    @Autowired
    protected lateinit var jdbcTemplate: JdbcTemplate

    protected lateinit var ownerToken: String

    @BeforeEach
    fun installBase() {
        databaseCleanUp.truncateAllTables()
        redisTemplate.execute { it.serverCommands().flushAll() }
        jdbcTemplate.update("DELETE FROM account_pnl_observation_breakdown")
        jdbcTemplate.update("DELETE FROM account_foreign_leg_observation")
        jdbcTemplate.update("DELETE FROM account_korea_leg_observation")
        jdbcTemplate.update("DELETE FROM account_pnl_observation")
        jdbcTemplate.update("DELETE FROM account_pnl_monitor_state")
        jdbcTemplate.update("DELETE FROM account_pnl_latest")
        jdbcTemplate.update("DELETE FROM account_position_event")
        jdbcTemplate.update("DELETE FROM account_position_episode")
        newMember(OWNER_EMAIL)
        ownerToken = login(OWNER_EMAIL)
    }

    protected fun newMember(email: String): Long =
        memberRepository.save(Member.create(email = email, encodedPassword = passwordEncoder.encode(PASSWORD))).id

    protected fun login(email: String): String {
        val body = mockMvc.post("/api/v1/members/login") {
            contentType = MediaType.APPLICATION_JSON
            content = objectMapper.writeValueAsString(mapOf("email" to email, "password" to PASSWORD))
        }.andReturn().response.contentAsString
        return objectMapper.readTree(body).get("accessToken").asText()
    }

    protected fun get(path: String, token: String? = ownerToken): MockHttpServletResponse =
        mockMvc.get(path) {
            if (token != null) header("Authorization", "Bearer $token")
        }.andReturn().response

    protected fun json(response: MockHttpServletResponse): JsonNode = objectMapper.readTree(response.contentAsString)

    /** 정리 사건 없이 보유 중인 건(NONE). 정산 열은 [settle] 로 채운다. */
    protected fun insertEpisode(status: String, openedAt: Instant, closedAt: Instant? = null): Long {
        jdbcTemplate.update(
            """
            INSERT INTO account_position_episode (status, opened_at, closed_at, korea_quantity, korea_average_price,
                foreign_signed_quantity, foreign_entry_price, position_source, event_count, created_at, updated_at)
            VALUES (?, ?, ?, '0', '0', '0', '0', 'EXCHANGE_API', 1, ?, ?)
            """.trimIndent(),
            status,
            Timestamp.from(openedAt),
            closedAt?.let(Timestamp::from),
            Timestamp.from(openedAt),
            Timestamp.from(openedAt),
        )
        return jdbcTemplate.queryForObject("SELECT MAX(id) FROM account_position_episode", Long::class.java)!!
    }

    protected fun update(id: Long, assignments: String, vararg args: Any?) {
        jdbcTemplate.update("UPDATE account_position_episode SET $assignments WHERE id = ?", *args, id)
    }

    /** 확정(CONFIRMED) 건 하나. 합계 [totalKrw]. */
    protected fun seedConfirmedEpisode(totalKrw: String = "123456"): Long {
        val opened = Instant.parse("2026-11-01T00:00:00Z")
        val id = insertEpisode("CLOSED", opened, opened.plusSeconds(3600))
        update(
            id,
            "korea_settlement='CONFIRMED', foreign_settlement='CONFIRMED', settled_seq=1, settled_at=?, total_realized_krw=?",
            Timestamp.from(opened.plusSeconds(7200)),
            java.math.BigDecimal(totalKrw),
        )
        return id
    }

    companion object {
        const val OWNER_EMAIL = ACCOUNT_PNL_OWNER_EMAIL
        const val OTHER_EMAIL = "pnl-other@example.com"
        const val PASSWORD = "password123"
        const val EPISODES = "/api/v1/account-pnl/episodes"
        const val SUMMARY = "/api/v1/account-pnl/summary"
        const val LIVE = "/api/v1/account-pnl/live"
        const val LIVE_SERIES = "/api/v1/account-pnl/live/series"
    }
}
