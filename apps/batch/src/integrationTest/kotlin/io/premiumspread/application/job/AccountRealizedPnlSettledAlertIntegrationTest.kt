package io.premiumspread.application.job

import io.premiumspread.application.common.JobExecutor
import io.premiumspread.application.common.JobResult
import io.premiumspread.application.job.accountpnl.AccountRealizedPnlJob
import io.premiumspread.domain.accountpnl.AccountRealizedPnlStore
import io.premiumspread.domain.exchangerate.ExchangeRateSnapshot
import io.premiumspread.domain.job.JobId
import io.premiumspread.domain.job.JobLastSuccessReadPort
import io.premiumspread.domain.job.JobLock
import io.premiumspread.domain.job.JobRunOutcome
import io.premiumspread.domain.job.JobRunRecorder
import io.premiumspread.domain.market.FxRateReadPort
import io.premiumspread.domain.owneralert.OwnerAlertChannels
import io.premiumspread.domain.owneralert.OwnerAlertRouting
import io.premiumspread.domain.ticker.Currency
import io.premiumspread.infrastructure.batch.exchange.binance.BinanceFillHistoryPrivateAccountAdapter
import io.premiumspread.infrastructure.batch.exchange.bithumb.BithumbFillHistoryPrivateAccountAdapter
import io.premiumspread.support.BatchIntegrationTestBase
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.web.reactive.function.client.WebClient
import java.math.BigDecimal
import java.sql.Timestamp
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * #183 dod AC7 — 정산 Job 이 건을 확정하면 정산 확정 알림 outbox 행이 건·seq 당 정확히 1개 생긴다(design D7).
 *
 * [AccountRealizedPnlSettlementIntegrationTest] 와 같은 방식이다: 실제 빗썸·바이낸스 체결 adapter 를 이 테스트의 MockWebServer
 * fixture 에 붙이고, 실제 [AccountRealizedPnlStore](Spring context 의 JDBC 구현)를 MySQL 에 붙여 실제 [AccountRealizedPnlJob] 을
 * 돌린다. 건·사건·관측 행은 SQL fixture 다. 경로는 메일·Discord 채널이 모두 있는 라우팅이라 종류 기본 경로(email=false,
 * Discord PNL SILENT)가 그대로 드러난다. "재기동" 은 새 Job 인스턴스가 같은 DB 상태로 다시 도는 것이다.
 * 전달(발송)은 이 테스트의 범위가 아니다 — 행 수는 enqueue 기준이다.
 */
class AccountRealizedPnlSettledAlertIntegrationTest : BatchIntegrationTestBase() {

    @Autowired
    private lateinit var store: AccountRealizedPnlStore

    private lateinit var bithumbServer: MockWebServer
    private lateinit var binanceServer: MockWebServer
    private val clock = MutableClock(Instant.parse("2026-11-10T00:00:00Z"))
    private val executors = mutableListOf<JobExecutor>()

    private val bithumbOrders = CopyOnWriteArrayList<BithumbOrder>()
    private val binanceTrades = CopyOnWriteArrayList<BinanceTrade>()

    /** 남은 횟수만큼 `/fapi/v1/income` 이 503 을 돌려준다. */
    private val incomeFailuresLeft = AtomicInteger(0)

    /** 다음 빗썸 요청 한 번에 앞서 실행한다(다른 실행이 먼저 정산을 끝낸 상황을 만든다). */
    private val beforeNextBithumbRequest = AtomicReference<(() -> Unit)?>(null)

    @BeforeEach
    fun startServers() {
        bithumbServer = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    beforeNextBithumbRequest.getAndSet(null)?.invoke()
                    val url = request.requestUrl!!
                    return when (url.encodedPath) {
                        "/v1/orders" -> json(bithumbOrderList(url.queryParameter("page")!!.toInt()))

                        "/v1/order" -> bithumbOrders.firstOrNull { it.uuid == url.queryParameter("uuid") }
                            ?.let { json(it.detailJson()) }
                            ?: MockResponse().setResponseCode(404)

                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            start()
        }
        binanceServer = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val url = request.requestUrl!!
                    return when (url.encodedPath) {
                        "/fapi/v1/time" -> json("""{"serverTime":${clock.millis()}}""")

                        "/fapi/v1/userTrades" -> json(
                            binanceUserTrades(url.queryParameter("startTime")!!.toLong(), url.queryParameter("endTime")!!.toLong()),
                        )

                        "/fapi/v1/income" -> if (incomeFailuresLeft.getAndUpdate { maxOf(0, it - 1) } > 0) {
                            MockResponse().setResponseCode(503)
                        } else {
                            json("[]")
                        }

                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            start()
        }
    }

    @AfterEach
    fun stopServers() {
        executors.forEach { it.close() }
        bithumbServer.shutdown()
        binanceServer.shutdown()
    }

    @Test
    fun `CONFIRMED 확정이면 그 seq 키의 DISCORD 행이 1개이고 EMAIL 행은 없으며 같은 seq 재실행과 새 인스턴스 재실행에도 늘지 않는다`() {
        val episode = seedClosedEpisode()
        clock.set(CLOSED_AT.plus(Duration.ofMinutes(5)))

        val job = newJob()
        assertThat(job.run()).isEqualTo(JobResult.Success)

        assertThat(settledSeq(episode)).isEqualTo(CLOSED_SEQ)
        val rows = outboxRows()
        assertThat(rows).hasSize(1)
        val row = rows.single()
        assertThat(row["event_key"]).isEqualTo("account-realized-pnl-settled-$episode-$CLOSED_SEQ")
        assertThat(row["channel"]).isEqualTo("DISCORD")
        assertThat(row["discord_target"]).isEqualTo("PNL")
        assertThat(row["discord_push"]).isEqualTo("SILENT")
        assertThat(row["status"]).isEqualTo("PENDING")
        assertThat(row["subject"] as String).startsWith("💰 확정 손익 ")
        assertThat(rows.filter { it["channel"] == "EMAIL" }).isEmpty()

        // 같은 인스턴스로 같은 회차를 다시 돈다
        assertThat(job.run()).isEqualTo(JobResult.Success)
        assertThat(outboxRows()).isEqualTo(rows)

        // 재기동: 새 Job 인스턴스가 시간이 더 지난 뒤 같은 DB 상태로 다시 돈다
        clock.advance(Duration.ofMinutes(10))
        assertThat(newJob().run()).isEqualTo(JobResult.Success)
        assertThat(outboxRows()).isEqualTo(rows)
        assertThat(settledSeq(episode)).isEqualTo(CLOSED_SEQ)
    }

    @Test
    fun `MANUAL 확정도 DISCORD 행 1개이고 EMAIL 행은 없다`() {
        val episode = seedClosedEpisode()
        clock.set(CLOSED_AT.plus(Duration.ofMinutes(5)))

        assertThat(newJob(manual = true).run()).isEqualTo(JobResult.Success)

        assertThat(settledSeq(episode)).isEqualTo(CLOSED_SEQ)
        val row = outboxRows().single()
        assertThat(row["event_key"]).isEqualTo("account-realized-pnl-settled-$episode-$CLOSED_SEQ")
        assertThat(row["channel"]).isEqualTo("DISCORD")
        assertThat(row["subject"] as String).startsWith("💰 확정 손익(빗썸) ")
    }

    @Test
    fun `미확정 회차는 행을 만들지 않고 backoff 뒤 확정되는 회차에 1개가 생긴다`() {
        val episode = seedClosedEpisode()
        incomeFailuresLeft.set(1)
        clock.set(CLOSED_AT.plus(Duration.ofMinutes(5)))

        assertThat(newJob().run()).isEqualTo(JobResult.Success)
        assertThat(settledSeq(episode)).isNull()
        assertThat(outboxRows()).isEmpty()

        clock.advance(Duration.ofMinutes(6))
        assertThat(newJob().run()).isEqualTo(JobResult.Success)
        assertThat(settledSeq(episode)).isEqualTo(CLOSED_SEQ)
        assertThat(outboxRows().map { it["event_key"] }).containsExactly("account-realized-pnl-settled-$episode-$CLOSED_SEQ")
    }

    @Test
    fun `기록 직전에 다른 실행이 같은 seq 를 확정했으면 단조 조건에 막혀 행이 생기지 않는다`() {
        val episode = seedClosedEpisode()
        clock.set(CLOSED_AT.plus(Duration.ofMinutes(5)))
        // 시도 시작(beginAttempt) 뒤, 거래소를 읽는 사이에 다른 실행이 이 seq 를 확정했다
        beforeNextBithumbRequest.set {
            jdbcTemplate.update("UPDATE account_position_episode SET settled_seq = ? WHERE id = ?", CLOSED_SEQ, episode)
        }

        assertThat(newJob().run()).isEqualTo(JobResult.Success)

        assertThat(settledSeq(episode)).isEqualTo(CLOSED_SEQ)
        // 다른 실행이 직접 쓴 settled_seq 만 있고 이 실행의 합계는 기록되지 않았다
        val total = jdbcTemplate.queryForObject(
            "SELECT total_realized_krw FROM account_position_episode WHERE id = ?",
            BigDecimal::class.java,
            episode,
        )
        assertThat(total).isNull()
        assertThat(outboxRows()).isEmpty()
    }

    @Test
    fun `새 seq 로 재정산되면 그 seq 키로 행이 1개 더 생긴다`() {
        val episode = insertEpisode(OPENED_AT)
        insertEvent(episode, 1, "OPENED", OPENED_AT.plusSeconds(60), korea = "0.02", foreign = "-0.02")
        insertEvent(episode, 2, "REDUCED", REDUCED_AT, korea = "0.01", foreign = "-0.01")
        insertObservation(episode, REDUCED_AT, "1390.00")
        bithumbOrders += BithumbOrder("buy", "bid", OPENED_AT.plusSeconds(10), "20", "0.02", "2000000")
        bithumbOrders += BithumbOrder("sell-1", "ask", REDUCED_AT.minusSeconds(60), "11", "0.01", "1050000")
        binanceTrades += BinanceTrade(301, "SELL", "0.02", "0", "0.48", OPENED_AT.plusSeconds(30))
        binanceTrades += BinanceTrade(302, "BUY", "0.01", "-3.00", "0.24", REDUCED_AT.minusSeconds(30))

        clock.set(REDUCED_AT.plus(Duration.ofMinutes(5)))
        assertThat(newJob().run()).isEqualTo(JobResult.Success)
        assertThat(settledSeq(episode)).isEqualTo(2)
        assertThat(outboxRows().map { it["event_key"] }).containsExactly("account-realized-pnl-settled-$episode-2")

        bithumbOrders += BithumbOrder("sell-2", "ask", CLOSED_AT.minusSeconds(60), "11", "0.01", "1060000")
        binanceTrades += BinanceTrade(303, "BUY", "0.01", "-4.00", "0.24", CLOSED_AT.minusSeconds(30))
        insertEvent(episode, 3, "CLOSED", CLOSED_AT, korea = "0", foreign = "0")
        insertObservation(episode, CLOSED_AT, "1385.20")
        closeEpisode(episode, CLOSED_AT)

        clock.set(CLOSED_AT.plus(Duration.ofMinutes(5)))
        assertThat(newJob().run()).isEqualTo(JobResult.Success)
        assertThat(settledSeq(episode)).isEqualTo(3)
        val rows = outboxRows()
        assertThat(rows.map { it["event_key"] }).containsExactly(
            "account-realized-pnl-settled-$episode-2",
            "account-realized-pnl-settled-$episode-3",
        )
        assertThat(rows.map { it["channel"] }).containsOnly("DISCORD")
    }

    // ---------------------------------------------------------------- fixture

    /** OPENED(seq 1) → CLOSED(seq 2). 빗썸 0.02 매수·매도, 바이낸스 0.02 숏 진입·환매, 사건 시각 관측 행 1개. */
    private fun seedClosedEpisode(): Long {
        val episode = insertEpisode(OPENED_AT)
        insertEvent(episode, 1, "OPENED", OPENED_AT.plusSeconds(60), korea = "0.02", foreign = "-0.02")
        insertEvent(episode, CLOSED_SEQ, "CLOSED", CLOSED_AT, korea = "0", foreign = "0")
        closeEpisode(episode, CLOSED_AT)
        insertObservation(episode, CLOSED_AT, "1385.20")
        bithumbOrders += BithumbOrder("buy", "bid", OPENED_AT.plusSeconds(10), "20", "0.02", "2000000")
        bithumbOrders += BithumbOrder("sell", "ask", CLOSED_AT.minusSeconds(60), "22", "0.02", "2100000")
        binanceTrades += BinanceTrade(201, "SELL", "0.02", "0", "0.48", OPENED_AT.plusSeconds(30))
        binanceTrades += BinanceTrade(202, "BUY", "0.02", "-7.00", "0.47", CLOSED_AT.minusSeconds(30))
        return episode
    }

    private fun insertEpisode(opened: Instant): Long {
        jdbcTemplate.update(
            """
            INSERT INTO account_position_episode (status, opened_at, closed_at, korea_quantity, korea_average_price,
                foreign_signed_quantity, foreign_entry_price, position_source, event_count, created_at, updated_at)
            VALUES ('OPEN', ?, NULL, '0', '0', '0', '0', 'EXCHANGE_API', 1, ?, ?)
            """.trimIndent(),
            Timestamp.from(opened),
            Timestamp.from(opened),
            Timestamp.from(opened),
        )
        return jdbcTemplate.queryForObject("SELECT MAX(id) FROM account_position_episode", Long::class.java)!!
    }

    private fun closeEpisode(episode: Long, closedAt: Instant) {
        jdbcTemplate.update(
            "UPDATE account_position_episode SET status = 'CLOSED', closed_at = ?, updated_at = ? WHERE id = ?",
            Timestamp.from(closedAt),
            Timestamp.from(closedAt),
            episode,
        )
    }

    private fun insertEvent(episode: Long, seq: Int, type: String, at: Instant, korea: String, foreign: String) {
        jdbcTemplate.update(
            """
            INSERT INTO account_position_event (episode_id, seq, event_type, occurred_at, korea_quantity,
                korea_average_price, foreign_signed_quantity, foreign_entry_price, hedged, position_source, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, TRUE, 'EXCHANGE_API', ?)
            """.trimIndent(),
            episode,
            seq,
            type,
            Timestamp.from(at),
            korea,
            if (korea == "0") "0" else "100000000",
            foreign,
            if (foreign == "0") "0" else "70000",
            Timestamp.from(at),
        )
    }

    private fun insertObservation(episode: Long, at: Instant, fxRate: String) {
        jdbcTemplate.update(
            """
            INSERT INTO account_pnl_observation (episode_id, kind, observed_at, net_percent, net_krw,
                current_premium_percent, entry_premium_percent, premium_gap_percent_point, fx_rate,
                korea_exit_price, foreign_exit_price, created_at)
            VALUES (?, 'FLAT', ?, NULL, NULL, 1.0, 1.0, 0.0, ?, 100, 70, ?)
            """.trimIndent(),
            episode,
            Timestamp.from(at),
            BigDecimal(fxRate),
            Timestamp.from(at),
        )
    }

    private fun settledSeq(episode: Long): Int? = jdbcTemplate.queryForObject(
        "SELECT settled_seq FROM account_position_episode WHERE id = ?",
        Int::class.javaObjectType,
        episode,
    )

    private fun outboxRows(): List<Map<String, Any?>> = jdbcTemplate.queryForList(
        "SELECT id, event_key, channel, subject, discord_target, discord_push, status FROM account_pnl_mail ORDER BY id",
    )

    // ---------------------------------------------------------------- Job·adapter 조립

    /** [manual] 이면 바이낸스 체결 port 없이(수동 모드) 만든다 — 바이낸스 쪽이 MANUAL 이다. */
    private fun newJob(manual: Boolean = false): AccountRealizedPnlJob {
        val executor = JobExecutor(AlwaysLock, NoopRecorder, { }, clock).also { executors += it }
        val korea = BithumbFillHistoryPrivateAccountAdapter(
            WebClient.builder().baseUrl(bithumbServer.url("/").toString().removeSuffix("/")).build(),
            "test-access-key",
            "test-secret-key",
            clock,
        )
        val foreign = if (manual) {
            null
        } else {
            BinanceFillHistoryPrivateAccountAdapter(
                WebClient.builder().baseUrl(binanceServer.url("/").toString().removeSuffix("/")).build(),
                "test-api-key",
                "test-secret-key",
                clock,
            )
        }
        return AccountRealizedPnlJob(
            korea = korea,
            foreign = foreign,
            store = store,
            fx = NoLatestFx,
            market = testBatchMarket(),
            lastSuccess = JobLastSuccessReadPort { clock.instant() },
            executor = executor,
            clock = clock,
            routing = ALL_CHANNELS,
        )
    }

    // ---------------------------------------------------------------- 거래소 응답

    private fun bithumbOrderList(page: Int): String {
        if (page != 1) return "[]"
        return bithumbOrders.sortedByDescending { it.createdAt }.joinToString(",", "[", "]") { it.listJson() }
    }

    private fun binanceUserTrades(start: Long, end: Long): String =
        binanceTrades.filter { it.time.toEpochMilli() in start..end }.joinToString(",", "[", "]") { it.json() }

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    /** 체결 1건짜리 빗썸 주문. */
    private data class BithumbOrder(
        val uuid: String,
        val side: String,
        val createdAt: Instant,
        val paidFee: String,
        val volume: String,
        val funds: String,
    ) {
        private fun tradeJson() =
            """{"market":"KRW-BTC","uuid":"$uuid-t","volume":"$volume","funds":"$funds","created_at":"$createdAt"}"""

        fun listJson() =
            """{"uuid":"$uuid","side":"$side","state":"done","market":"KRW-BTC","created_at":"$createdAt",""" +
                """"executed_volume":"$volume","paid_fee":"$paidFee"}"""

        fun detailJson() =
            """{"uuid":"$uuid","side":"$side","state":"done","market":"KRW-BTC","paid_fee":"$paidFee",""" +
                """"executed_volume":"$volume","trades":[${tradeJson()}]}"""
    }

    private data class BinanceTrade(
        val id: Long,
        val side: String,
        val qty: String,
        val realizedPnl: String,
        val commission: String,
        val time: Instant,
    ) {
        fun json() =
            """{"symbol":"BTCUSDT","id":$id,"orderId":$id,"side":"$side","price":"70000","qty":"$qty",""" +
                """"realizedPnl":"$realizedPnl","commission":"$commission","commissionAsset":"USDT",""" +
                """"positionSide":"BOTH","buyer":${side == "BUY"},"maker":false,"time":${time.toEpochMilli()}}"""
    }

    private class MutableClock(private var now: Instant) : Clock() {
        @Synchronized fun set(instant: Instant) {
            now = instant
        }

        @Synchronized fun advance(duration: Duration) {
            now = now.plus(duration)
        }

        @Synchronized override fun instant(): Instant = now

        override fun getZone(): ZoneId = ZONE

        override fun withZone(zone: ZoneId?): Clock = this
    }

    private object AlwaysLock : JobLock {
        override fun tryAcquire(key: String, owner: String, lease: Duration, acquiredAt: Instant) = true

        override fun renew(key: String, owner: String, lease: Duration) = true

        override fun release(key: String, owner: String) = Unit
    }

    private object NoopRecorder : JobRunRecorder {
        override fun started(jobId: JobId, runId: String, at: Instant) = Unit

        override fun completed(jobId: JobId, runId: String, outcome: JobRunOutcome, at: Instant, detail: String?) = Unit
    }

    /** 환율은 사건 시각 관측 행에서만 온다 — 최신 FX 가 쓰이면 FX 사유로 PENDING 이 되어 단언이 깨진다. */
    private object NoLatestFx : FxRateReadPort {
        override fun findLatest(base: Currency, quote: Currency): ExchangeRateSnapshot? = null
    }

    private companion object {
        val ZONE: ZoneId = ZoneId.of("Asia/Seoul")
        const val CLOSED_SEQ = 2

        /** 메일·Discord 채널이 모두 있다. 정산 확정 알림 기본 경로가 email=false 이므로 EMAIL 행은 생기지 않아야 한다. */
        val ALL_CHANNELS = OwnerAlertRouting(OwnerAlertChannels(email = true, discord = true))

        val OPENED_AT: Instant = Instant.parse("2026-10-20T00:00:00Z")
        val REDUCED_AT: Instant = Instant.parse("2026-10-20T06:00:00Z")
        val CLOSED_AT: Instant = Instant.parse("2026-10-20T12:00:00Z")
    }
}
