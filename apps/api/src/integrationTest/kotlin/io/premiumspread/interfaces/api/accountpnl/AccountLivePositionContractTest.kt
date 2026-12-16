package io.premiumspread.interfaces.api.accountpnl

import com.fasterxml.jackson.databind.JsonNode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.sql.Timestamp
import java.time.Instant

/**
 * #198 dod AC10 — `/live`·`/live/series` 응답 shape (design D1·D2·D7).
 *
 * 관측은 과거 시각(2026-01-01)이라 실 Clock 기준 항상 stale 이다. 값은 직접 넣은 행에서 계산한다:
 * koreaPnlKrw = round0(10425.6810) = 10426, foreignPnlKrw = round0(56.90664 × 1328.4 = 75594.78) = 75595, costKrw = 50000 − 10426 − 75595.
 */
class AccountLivePositionContractTest : AccountPnlLedgerContractTestBase() {

    @Test
    fun `보유 중이면 design D7 의 모든 필드 경로를 내고 세 막대 합이 netKrw 다`() {
        val episode = seedHolding(withBreakdown = true)

        val response = get(LIVE)

        assertThat(response.status).isEqualTo(200)
        val body = json(response)
        assertThat(body.get("state").asText()).isEqualTo("HOLDING")
        assertPaths(body, "asOf", "cash.bithumbKrwBalance", "cash.binanceAvailableUsdt", "cash.bithumbUsdtPriceKrw", "cash.observedAt")
        assertThat(body.get("flat").isNull).isTrue()
        val holding = body.get("holding")
        assertThat(holding.get("episodeId").asLong()).isEqualTo(episode)
        assertThat(holding.get("hedgeStatus").asText()).isEqualTo("HEDGED")
        assertPaths(holding, "openedAt")
        val observation = holding.get("observation")
        assertPaths(
            observation,
            "observedAt", "stale", "netKrw", "netPercent", "fxRate",
            "premium.entryPercent", "premium.currentPercent", "premium.gapPercentPoint",
            "breakdown.koreaPnlKrw", "breakdown.foreignPnlKrw", "breakdown.costKrw", "breakdown.grossKrw", "breakdown.koreaValueKrw",
            "breakdown.costs.koreaEntryFeeKrw", "breakdown.costs.foreignEntryFeeKrw", "breakdown.costs.koreaExitFeeKrw",
            "breakdown.costs.foreignExitFeeKrw", "breakdown.costs.fundingKrw", "breakdown.costs.koreaEntryFeeUnrecovered",
            "breakdown.costs.foreignEntryFeeUnrecovered", "breakdown.costs.fundingUnrecovered",
            "breakdown.korea.quantity", "breakdown.korea.averagePrice", "breakdown.korea.exitPrice", "breakdown.korea.pnlKrw",
            "breakdown.foreign.quantity", "breakdown.foreign.entryPrice", "breakdown.foreign.exitPrice", "breakdown.foreign.pnlUsdt",
            "breakdown.foreign.pnlKrw", "breakdown.foreign.entryFeeUsdt", "breakdown.foreign.exitFeeUsdt", "breakdown.foreign.fundingUsdt",
            "risk.leverage", "risk.marginType", "risk.markPrice", "risk.liquidationPrice", "risk.liquidationProgressPercent",
            "risk.nextAlertLevel", "risk.isolatedMargin", "risk.maintMargin",
        )
        assertThat(observation.get("stale").asBoolean()).isTrue()
        val breakdown = observation.get("breakdown")
        val net = observation.get("netKrw").decimalValue()
        val bars = breakdown.get("koreaPnlKrw").decimalValue() + breakdown.get("foreignPnlKrw").decimalValue() +
            breakdown.get("costKrw").decimalValue()
        assertThat(bars).isEqualByComparingTo(net)
        assertThat(breakdown.get("koreaPnlKrw").decimalValue()).isEqualByComparingTo("10426")
        assertThat(breakdown.get("foreignPnlKrw").decimalValue()).isEqualByComparingTo("75595")
        assertThat(breakdown.get("costKrw").decimalValue()).isEqualByComparingTo("-36021")
        assertThat(breakdown.get("costs").get("fundingKrw").isNull).isTrue()
        assertThat(breakdown.get("costs").get("fundingUnrecovered").asBoolean()).isTrue()
        val risk = observation.get("risk")
        assertThat(risk.get("marginType").asText()).isEqualTo("ISOLATED")
        assertThat(risk.get("nextAlertLevel").asInt()).isEqualTo(60)
        assertThat(risk.get("liquidationProgressPercent").isNumber).isTrue()
        val events = holding.get("events")
        assertThat(events).hasSize(1)
        assertPaths(
            events[0],
            "seq", "type", "occurredAt", "koreaQuantity", "koreaAveragePrice", "foreignSignedQuantity", "foreignEntryPrice", "hedged",
        )
        assertThat(events[0].get("type").asText()).isEqualTo("OPENED")
    }

    @Test
    fun `분해 행이 없는 V34 이전 HOLDING 관측은 500 이 아니라 breakdown null 로 200 이다`() {
        seedHolding(withBreakdown = false)

        val response = get(LIVE)

        assertThat(response.status).isEqualTo(200)
        val observation = json(response).get("holding").get("observation")
        assertThat(observation.get("netKrw").decimalValue()).isEqualByComparingTo("50000")
        assertThat(observation.has("breakdown")).isTrue()
        assertThat(observation.get("breakdown").isNull).isTrue()
        assertThat(observation.get("risk").get("liquidationProgressPercent").isNull).isTrue()
    }

    @Test
    fun `보유 없음이면 flat lastClosed 장부 값 막대와 reentryPremium 을 낸다`() {
        val closed = insertEpisode("CLOSED", at("2026-01-01T00:00:00Z"), at("2026-01-02T00:00:00Z"))
        update(
            closed,
            "korea_settlement='CONFIRMED', foreign_settlement='CONFIRMED', settled_seq=1, settled_at=?, " +
                "korea_realized_krw=-512300.4000, foreign_realized_pnl_usdt=725.6, foreign_commission_usdt=40.1, " +
                "foreign_funding_usdt=-3.5, fx_rate=1328.3, fx_observed_at=?, total_realized_krw=393383",
            ts("2026-01-02T00:00:00Z"),
            ts("2026-01-02T00:00:00Z"),
        )
        insertObservation(closed, "FLAT", at("2026-01-03T00:00:00Z"), netKrw = null)

        val body = json(get(LIVE))

        assertThat(body.get("state").asText()).isEqualTo("FLAT")
        assertThat(body.get("holding").isNull).isTrue()
        val lastClosed = body.get("flat").get("lastClosed")
        assertThat(lastClosed.get("episodeId").asLong()).isEqualTo(closed)
        assertThat(lastClosed.get("ledgerState").asText()).isEqualTo("CONFIRMED")
        assertPaths(lastClosed, "openedAt", "closedAt")
        // korea round0(-512300.4) = -512300, foreign round0(725.6 × 1328.3) = 963814, cost = 393383 − (−512300) − 963814
        assertThat(lastClosed.get("koreaKrw").decimalValue()).isEqualByComparingTo("-512300")
        assertThat(lastClosed.get("foreignKrw").decimalValue()).isEqualByComparingTo("963814")
        assertThat(lastClosed.get("costKrw").decimalValue()).isEqualByComparingTo("-58131")
        assertThat(lastClosed.get("totalKrw").decimalValue()).isEqualByComparingTo("393383")
        val reentry = body.get("flat").get("reentryPremium")
        assertThat(reentry.get("observedAt").asText()).isEqualTo("2026-01-03T00:00:00Z")
        assertPaths(reentry, "entryPercent", "currentPercent", "gapPercentPoint")
    }

    @Test
    fun `series 는 열린 건의 HOLDING 관측을 버킷 점으로 내고 열린 건이 없으면 episodeId null 이다`() {
        assertThat(json(get(LIVE_SERIES)).get("episodeId").isNull).isTrue()
        assertThat(json(get(LIVE_SERIES)).get("points")).isEmpty()

        val episode = seedHolding(withBreakdown = true)
        insertObservation(episode, "HOLDING", at("2026-01-01T00:05:00Z"), netKrw = BigDecimal("51000"))

        val body = json(get("$LIVE_SERIES?from=2026-01-01T00:00:00Z&to=2026-01-01T00:10:00Z"))

        assertThat(body.get("episodeId").asLong()).isEqualTo(episode)
        assertThat(body.get("bucketSeconds").asLong()).isEqualTo(60)
        assertThat(body.get("from").asText()).isEqualTo("2026-01-01T00:00:00Z")
        assertThat(body.get("points").map { it.get("observedAt").asText() })
            .containsExactly("2026-01-01T00:01:00Z", "2026-01-01T00:05:00Z")
        assertPaths(body.get("points")[0], "netKrw", "netPercent", "premiumGapPercentPoint")
    }

    @Test
    fun `series 의 to 가 from 이하이면 owner 는 400 INVALID_ARGUMENT 이고 비 owner 는 404 다`() {
        val path = "$LIVE_SERIES?from=2026-01-01T00:10:00Z&to=2026-01-01T00:10:00Z"

        val owner = get(path)
        assertThat(owner.status).isEqualTo(400)
        assertThat(json(owner).get("code").asText()).isEqualTo("INVALID_ARGUMENT")

        newMember(OTHER_EMAIL)
        val other = get(path, tokenFor(OTHER_EMAIL))
        assertThat(other.status).isEqualTo(404)
        assertThat(json(other).get("code").asText()).isEqualTo("ACCOUNT_PNL_NOT_FOUND")
    }

    /** 열린 건 + 1분 HOLDING 관측(+선택 분해) + 바이낸스 레그 + OPENED 사건 + monitor state(guard·level 50) + latest. */
    private fun seedHolding(withBreakdown: Boolean): Long {
        val opened = at("2026-01-01T00:00:00Z")
        val observed = at("2026-01-01T00:01:00Z")
        val episode = insertEpisode("OPEN", opened)
        jdbcTemplate.update(
            """
            INSERT INTO account_position_event (episode_id, seq, event_type, occurred_at, korea_quantity, korea_average_price,
                foreign_signed_quantity, foreign_entry_price, hedged, position_source, created_at)
            VALUES (?, 1, 'OPENED', ?, '0.441', '61510000', '-0.441', '45614.6', TRUE, 'EXCHANGE_API', ?)
            """.trimIndent(),
            episode,
            Timestamp.from(opened),
            Timestamp.from(opened),
        )
        insertObservation(episode, "HOLDING", observed, netKrw = BigDecimal("50000"))
        if (withBreakdown) {
            jdbcTemplate.update(
                """
                INSERT INTO account_pnl_observation_breakdown (episode_id, observed_at, korea_quantity, korea_average_price,
                    foreign_quantity, foreign_entry_price, korea_pnl_krw, foreign_pnl_usdt, korea_entry_fee_krw,
                    foreign_entry_fee_usdt, korea_exit_fee_krw, foreign_exit_fee_usdt, funding_usdt, created_at)
                VALUES (?, ?, 0.441, 61510000, 0.441, 45614.6, 10425.6810, 56.90664, 10852, 10.07, 10855.0000, 10.03, NULL, ?)
                """.trimIndent(),
                episode,
                Timestamp.from(observed),
                Timestamp.from(observed),
            )
        }
        jdbcTemplate.update(
            """
            INSERT INTO account_foreign_leg_observation (episode_id, observed_at, leverage, margin_type, liquidation_price,
                mark_price, isolated_margin, maint_margin, entry_commission_usdt, funding_usdt, position_source, created_at)
            VALUES (?, ?, 3, 'ISOLATED', 60000, 45485.56, 6700.5, 80.4, 10.07, NULL, 'EXCHANGE_API', ?)
            """.trimIndent(),
            episode,
            Timestamp.from(observed),
            Timestamp.from(observed),
        )
        jdbcTemplate.update(
            """
            INSERT INTO account_pnl_monitor_state (id, in_episode, outage_notified, version, updated_at,
                liquidation_side, liquidation_entry_price, liquidation_level, guard_episode_id, unhedged_rounds, hedge_broken_sent)
            VALUES (1, TRUE, FALSE, 1, ?, 'SHORT', '45614.6', 50, ?, 0, FALSE)
            """.trimIndent(),
            Timestamp.from(observed),
            episode,
        )
        jdbcTemplate.update(
            "INSERT INTO account_pnl_latest (id, has_position, net_percent, net_krw, bithumb_krw_balance, " +
                "binance_available_usdt, bithumb_usdt_price_krw, calculated_at, updated_at) VALUES (1, TRUE, 0.18, 50000, 122986, 15.5, 1330, ?, ?)",
            Timestamp.from(observed),
            Timestamp.from(observed),
        )
        return episode
    }

    private fun insertObservation(episode: Long, kind: String, observedAt: Instant, netKrw: BigDecimal?) {
        jdbcTemplate.update(
            """
            INSERT INTO account_pnl_observation (episode_id, kind, observed_at, net_percent, net_krw, current_premium_percent,
                entry_premium_percent, premium_gap_percent_point, fx_rate, korea_exit_price, foreign_exit_price, created_at)
            VALUES (?, ?, ?, ?, ?, 1.95, 1.62, 0.33, 1328.4, 61533641, 45485.56, ?)
            """.trimIndent(),
            episode,
            kind,
            Timestamp.from(observedAt),
            netKrw?.let { BigDecimal("0.18") },
            netKrw,
            Timestamp.from(observedAt),
        )
    }

    /** 점 경로(`a.b.c`)마다 키가 있는지 본다 — 값이 JSON null 이어도 필드가 있으면 통과. */
    private fun assertPaths(node: JsonNode, vararg paths: String) {
        paths.forEach { path ->
            val parts = path.split(".")
            var current = node
            parts.forEachIndexed { index, key ->
                assertThat(current.has(key)).describedAs("missing $path").isTrue()
                if (index < parts.lastIndex) current = current.get(key)
            }
        }
    }

    private fun at(text: String): Instant = Instant.parse(text)

    private fun ts(text: String): Timestamp = Timestamp.from(Instant.parse(text))
}
