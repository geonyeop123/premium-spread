package io.premiumspread.interfaces.api.accountpnl

import com.fasterxml.jackson.databind.JsonNode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.test.context.NestedTestConfiguration
import org.springframework.test.context.TestPropertySource
import java.sql.Timestamp
import java.time.Instant

/**
 * AC9 — 장부 API 응답 shape (#183 design D3·D5).
 *
 * 픽스처(opened_at 순): [confirmedJan](CONFIRMED, 1월 KST) · [manual](MANUAL) · [pending](PENDING, 금액 전부 NULL)
 * · [confirmedFeb](CONFIRMED, settled_at `2026-01-31T15:00:00Z` = KST 2/1) · [open](NONE).
 */
class AccountPnlLedgerContractTest : AccountPnlLedgerContractTestBase() {

    private var confirmedJan = 0L
    private var manual = 0L
    private var pending = 0L
    private var confirmedFeb = 0L
    private var open = 0L

    private fun seedLedger() {
        confirmedJan = insertEpisode("CLOSED", at("2026-01-10T00:00:00Z"), at("2026-01-12T00:00:00Z"))
        update(
            confirmedJan,
            "korea_settlement='CONFIRMED', foreign_settlement='CONFIRMED', settled_seq=1, settled_at=?, " +
                "korea_realized_krw=30000.5000, foreign_realized_pnl_usdt=-4.5, foreign_commission_usdt=0.12345678, " +
                "foreign_funding_usdt=0.5, fx_rate=1400.12345678, fx_observed_at=?, total_realized_krw=23456",
            ts("2026-01-15T00:00:00Z"),
            ts("2026-01-14T23:59:00Z"),
        )
        manual = insertEpisode("CLOSED", at("2026-01-20T00:00:00Z"), at("2026-01-21T00:00:00Z"))
        update(
            manual,
            "korea_settlement='CONFIRMED', foreign_settlement='MANUAL', settled_seq=1, settled_at=?, korea_realized_krw=5000",
            ts("2026-01-22T00:00:00Z"),
        )
        pending = insertEpisode("CLOSED", at("2026-01-25T00:00:00Z"), at("2026-01-26T00:00:00Z"))
        update(pending, "korea_settlement='PENDING', settlement_failure='FX'")
        confirmedFeb = insertEpisode("CLOSED", at("2026-01-28T00:00:00Z"), at("2026-01-30T00:00:00Z"))
        update(
            confirmedFeb,
            "korea_settlement='CONFIRMED', foreign_settlement='CONFIRMED', settled_seq=2, settled_at=?, total_realized_krw=100000",
            ts("2026-01-31T15:00:00Z"),
        )
        open = insertEpisode("OPEN", at("2026-02-05T00:00:00Z"))
    }

    // --- summary ---

    @Test
    fun `summary 는 계약 필드만 내고 시드 미설정이면 seedKrw·returnPercent 가 JSON null 이다`() {
        seedLedger()

        val response = get(SUMMARY)
        assertThat(response.status).isEqualTo(200)
        val body = json(response)

        assertThat(body.fieldNames().asSequence().toList()).containsExactlyInAnyOrder(
            "confirmedTotalKrw",
            "counts",
            "months",
            "curve",
            "seedKrw",
            "returnPercent",
        )
        assertThat(body.get("confirmedTotalKrw").decimalValue()).isEqualByComparingTo("123456")
        assertThat(body.get("counts").get("confirmed").asInt()).isEqualTo(2)
        assertThat(body.get("counts").get("manual").asInt()).isEqualTo(1)
        assertThat(body.get("counts").get("pending").asInt()).isEqualTo(1)
        assertJsonNull(body, "seedKrw")
        assertJsonNull(body, "returnPercent")

        val months = body.get("months")
        assertThat(months.map { it.get("month").asText() }).containsExactly("2026-01", "2026-02")
        assertThat(months[0].get("totalKrw").decimalValue()).isEqualByComparingTo("23456")
        assertThat(months[0].get("count").asInt()).isEqualTo(1)
        assertThat(months[1].get("totalKrw").decimalValue()).isEqualByComparingTo("100000")

        val curve = body.get("curve")
        assertThat(curve.map { it.get("episodeId").asLong() }).containsExactly(confirmedJan, confirmedFeb)
        assertThat(curve[0].get("at").asText()).isEqualTo("2026-01-15T00:00:00Z")
        assertThat(curve[0].fieldNames().asSequence().toList())
            .containsExactlyInAnyOrder("at", "episodeId", "totalKrw", "cumulativeKrw")
        assertThat(curve[1].get("cumulativeKrw").decimalValue()).isEqualByComparingTo("123456")
    }

    @Test
    fun `건이 없으면 합계 0 과 빈 배열이다`() {
        val body = json(get(SUMMARY))

        assertThat(body.get("confirmedTotalKrw").decimalValue()).isEqualByComparingTo("0")
        assertThat(body.get("months").isArray).isTrue()
        assertThat(body.get("months")).isEmpty()
        assertThat(body.get("curve")).isEmpty()
    }

    /**
     * 시드를 설정한 별도 컨텍스트. 바깥 클래스의 주입 필드를 쓰면 바깥 컨텍스트로 요청이 가서 속성 override 가 효과가 없다 —
     * 그래서 base 를 직접 상속해 이 클래스 인스턴스가 자기 컨텍스트의 MockMvc 를 주입받게 하고,
     * `OVERRIDE` 로 바깥 클래스 설정과 섞이지 않게 한다. `@Nested` 여야 dod 의 `--tests <바깥 FQN>` 필터에 포함된다.
     */
    @Nested
    @NestedTestConfiguration(NestedTestConfiguration.EnclosingConfiguration.OVERRIDE)
    @TestPropertySource(properties = ["account-pnl.seed-krw=10000000"])
    inner class SeedConfigured : AccountPnlLedgerContractTestBase() {

        @Test
        fun `시드가 있으면 seedKrw 와 returnPercent 를 낸다`() {
            seedConfirmedEpisode(totalKrw = "123456")

            val body = json(get(SUMMARY))

            assertThat(body.get("seedKrw").decimalValue()).isEqualByComparingTo("10000000")
            assertThat(body.get("returnPercent").decimalValue()).isEqualByComparingTo("1.23")
        }
    }

    // --- episodes ---

    @Test
    fun `episodes 는 계약 필드와 ledgerState 를 내고 NULL 금액을 JSON null 로 낸다`() {
        seedLedger()

        val response = get(EPISODES)
        assertThat(response.status).isEqualTo(200)
        val body = json(response)

        assertThat(body.fieldNames().asSequence().toList()).containsExactlyInAnyOrder("episodes", "nextCursor")
        assertJsonNull(body, "nextCursor")
        val episodes = body.get("episodes")
        assertThat(episodes.map { it.get("id").asLong() })
            .containsExactly(open, confirmedFeb, pending, manual, confirmedJan)
        assertThat(episodes.map { it.get("ledgerState").asText() })
            .containsExactly("NONE", "CONFIRMED", "PENDING", "MANUAL", "CONFIRMED")

        val pendingRow = episodes.single { it.get("id").asLong() == pending }
        assertThat(pendingRow.fieldNames().asSequence().toList()).containsExactlyInAnyOrder(*EPISODE_FIELDS)
        assertThat(pendingRow.get("status").asText()).isEqualTo("CLOSED")
        assertThat(pendingRow.get("koreaSettlement").asText()).isEqualTo("PENDING")
        assertThat(pendingRow.get("settlementFailure").asText()).isEqualTo("FX")
        listOf(
            "foreignSettlement", "settledSeq", "settledAt", "koreaRealizedKrw", "foreignRealizedPnlUsdt",
            "foreignCommissionUsdt", "foreignFundingUsdt", "fxRate", "fxObservedAt", "totalRealizedKrw",
        ).forEach { assertJsonNull(pendingRow, it) }

        val openRow = episodes.single { it.get("id").asLong() == open }
        assertJsonNull(openRow, "closedAt")
        assertThat(openRow.get("openedAt").asText()).isEqualTo("2026-02-05T00:00:00Z")

        val janRow = episodes.single { it.get("id").asLong() == confirmedJan }
        assertThat(janRow.get("settledSeq").asInt()).isEqualTo(1)
        assertThat(janRow.get("settledAt").asText()).isEqualTo("2026-01-15T00:00:00Z")
        assertThat(janRow.get("koreaRealizedKrw").decimalValue()).isEqualByComparingTo("30000.5")
        assertThat(janRow.get("foreignRealizedPnlUsdt").decimalValue()).isEqualByComparingTo("-4.5")
        assertThat(janRow.get("foreignCommissionUsdt").decimalValue()).isEqualByComparingTo("0.12345678")
        assertThat(janRow.get("fxRate").decimalValue()).isEqualByComparingTo("1400.12345678")
        assertThat(janRow.get("fxObservedAt").asText()).isEqualTo("2026-01-14T23:59:00Z")
        assertThat(janRow.get("totalRealizedKrw").decimalValue()).isEqualByComparingTo("23456")

        val manualRow = episodes.single { it.get("id").asLong() == manual }
        assertJsonNull(manualRow, "totalRealizedKrw")
        assertThat(manualRow.get("foreignSettlement").asText()).isEqualTo("MANUAL")
    }

    @Test
    fun `size 만큼 읽고 nextCursor 를 따라가면 빠짐·겹침 없이 끝에서 null 이다`() {
        seedLedger()

        val collected = mutableListOf<Long>()
        var cursor: String? = null
        var pages = 0
        do {
            val path = "$EPISODES?size=2" + (cursor?.let { "&cursor=$it" } ?: "")
            val body = json(get(path))
            val ids = body.get("episodes").map { it.get("id").asLong() }
            assertThat(ids.size).isLessThanOrEqualTo(2)
            collected += ids
            cursor = body.get("nextCursor").takeUnless { it.isNull }?.asText()
            pages++
        } while (cursor != null && pages < 10)

        assertThat(pages).isEqualTo(3)
        assertThat(collected).containsExactly(open, confirmedFeb, pending, manual, confirmedJan)
    }

    @Test
    fun `from to 는 opened_at 의 from 포함 to 제외 범위다`() {
        seedLedger()

        val body = json(get("$EPISODES?from=2026-01-20T00:00:00Z&to=2026-01-28T00:00:00Z"))

        assertThat(body.get("episodes").map { it.get("id").asLong() }).containsExactly(pending, manual)
    }

    // --- 400 ---

    @ParameterizedTest
    @ValueSource(
        strings = [
            "from=2026-01-20T00:00:00Z&to=2026-01-20T00:00:00Z",
            "from=2026-01-20T00:00:00Z&to=2026-01-19T00:00:00Z",
            "size=0",
            "size=501",
            "cursor=not-a-cursor",
            "cursor=MTIzOmFiYw",
        ],
    )
    fun `to 가 from 이하·size 범위 밖·잘못된 cursor 면 400 INVALID_ARGUMENT 다`(query: String) {
        val response = get("$EPISODES?$query")

        assertThat(response.status).isEqualTo(400)
        assertThat(json(response).get("code").asText()).isEqualTo("INVALID_ARGUMENT")
    }

    @Test
    fun `size 경계 500 은 받는다`() {
        assertThat(get("$EPISODES?size=500").status).isEqualTo(200)
    }

    private fun assertJsonNull(node: JsonNode, field: String) {
        assertThat(node.has(field)).describedAs("$field 필드가 있어야 한다").isTrue()
        assertThat(node.get(field).isNull).describedAs("$field 는 JSON null").isTrue()
    }

    private fun at(text: String): Instant = Instant.parse(text)

    private fun ts(text: String): Timestamp = Timestamp.from(Instant.parse(text))

    private companion object {
        val EPISODE_FIELDS = arrayOf(
            "id", "status", "openedAt", "closedAt", "koreaSettlement", "foreignSettlement", "settlementFailure",
            "settledSeq", "settledAt", "koreaRealizedKrw", "foreignRealizedPnlUsdt", "foreignCommissionUsdt",
            "foreignFundingUsdt", "fxRate", "fxObservedAt", "totalRealizedKrw", "ledgerState",
        )
    }
}
