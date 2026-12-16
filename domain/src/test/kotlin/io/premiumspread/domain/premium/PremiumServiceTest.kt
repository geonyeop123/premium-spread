package io.premiumspread.domain.premium

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.premiumspread.PremiumFixtures
import io.premiumspread.domain.InvalidPremiumInputException
import io.premiumspread.domain.aggregation.AggregationZone
import io.premiumspread.domain.market.MarketPair
import io.premiumspread.domain.ticker.Exchange
import io.premiumspread.domain.ticker.Symbol
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant

class PremiumServiceTest {

    private lateinit var premiumRepository: PremiumRepository
    private lateinit var service: PremiumService

    @BeforeEach
    fun setUp() {
        premiumRepository = mockk()
        service = PremiumService(premiumRepository)
    }

    @Nested
    inner class FindLatestSnapshot {
        @Test
        fun `마켓 페어로 최신 프리미엄 스냅샷을 조회한다`() {
            val pair = MarketPair(Symbol("BTC"), Exchange.BITHUMB, Exchange.BINANCE)
            val snapshot = PremiumSnapshot(
                pair = pair,
                premiumRate = BigDecimal("1.30"),
                koreaPrice = BigDecimal("129555000"),
                foreignPrice = BigDecimal("89277"),
                foreignPriceInKrw = BigDecimal("127916893.2"),
                fxRate = BigDecimal("1432.6"),
                observedAt = Instant.parse("2024-01-01T00:00:00Z"),
            )
            every { premiumRepository.findLatestSnapshotByPair(pair) } returns snapshot

            val result = service.findLatestSnapshot(pair)

            assertThat(result).isEqualTo(snapshot)
            verify(exactly = 1) { premiumRepository.findLatestSnapshotByPair(pair) }
        }

        @Test
        fun `마켓 페어의 스냅샷이 없으면 null을 반환한다`() {
            val pair = MarketPair(Symbol("BTC"), Exchange.BITHUMB, Exchange.BINANCE)
            every { premiumRepository.findLatestSnapshotByPair(pair) } returns null

            assertThat(service.findLatestSnapshot(pair)).isNull()
        }

        @Test
        fun `같은 심볼이어도 거래소 페어별 스냅샷을 섞지 않는다`() {
            val bithumbPair = MarketPair(Symbol("BTC"), Exchange.BITHUMB, Exchange.BINANCE)
            val upbitPair = MarketPair(Symbol("BTC"), Exchange.UPBIT, Exchange.BINANCE)
            val observedAt = Instant.parse("2024-01-01T00:00:00Z")
            fun snapshot(pair: MarketPair, rate: String) = PremiumSnapshot(
                pair = pair,
                premiumRate = BigDecimal(rate),
                koreaPrice = BigDecimal("100000"),
                foreignPrice = BigDecimal("100"),
                foreignPriceInKrw = BigDecimal("100000"),
                fxRate = BigDecimal("1000"),
                observedAt = observedAt,
            )
            every { premiumRepository.findLatestSnapshotByPair(bithumbPair) } returns snapshot(bithumbPair, "1.00")
            every { premiumRepository.findLatestSnapshotByPair(upbitPair) } returns snapshot(upbitPair, "2.00")

            assertThat(service.findLatestSnapshot(bithumbPair)?.pair).isEqualTo(bithumbPair)
            assertThat(service.findLatestSnapshot(upbitPair)?.pair).isEqualTo(upbitPair)
            verify(exactly = 1) { premiumRepository.findLatestSnapshotByPair(bithumbPair) }
            verify(exactly = 1) { premiumRepository.findLatestSnapshotByPair(upbitPair) }
        }

        @Test
        fun `요청과 다른 거래소 페어의 스냅샷은 거부한다`() {
            val requested = MarketPair(Symbol("BTC"), Exchange.BITHUMB, Exchange.BINANCE)
            val returned = MarketPair(Symbol("BTC"), Exchange.UPBIT, Exchange.BINANCE)
            every { premiumRepository.findLatestSnapshotByPair(requested) } returns PremiumSnapshot(
                pair = returned,
                premiumRate = BigDecimal("1.00"),
                koreaPrice = BigDecimal("100000"),
                foreignPrice = BigDecimal("100"),
                foreignPriceInKrw = BigDecimal("100000"),
                fxRate = BigDecimal("1000"),
                observedAt = Instant.parse("2024-01-01T00:00:00Z"),
            )

            assertThatThrownBy { service.findLatestSnapshot(requested) }
                .isInstanceOf(IllegalArgumentException::class.java)
                .hasMessageContaining("pair")
        }
    }

    @Nested
    inner class FindAll {

        private val pair = MarketPair.default(Symbol("BTC"))
        private val to = Instant.parse("2024-01-03T00:00:00Z")

        @Test
        fun `기간 안의 프리미엄 목록을 그대로 조회한다`() {
            val from = to.minus(Duration.ofHours(1))
            val premiums = listOf(PremiumFixtures.premium(symbol = "BTC", id = 1L))
            every { premiumRepository.findAllByPair(pair, from, to) } returns premiums

            assertThat(service.findAll(pair, from, to)).isEqualTo(premiums)
        }

        @Test
        fun `history 범위가 24시간을 넘으면 최근 24시간만 조회한다`() {
            every { premiumRepository.findAllByPair(any(), any(), any()) } returns emptyList()

            service.findAll(pair, to.minus(Duration.ofHours(48)), to)

            verify(exactly = 1) { premiumRepository.findAllByPair(pair, to.minus(Duration.ofHours(24)), to) }
        }

        @Test
        fun `history 범위가 정확히 24시간이면 자르지 않는다`() {
            val from = to.minus(Duration.ofHours(24))
            every { premiumRepository.findAllByPair(any(), any(), any()) } returns emptyList()

            service.findAll(pair, from, to)

            verify(exactly = 1) { premiumRepository.findAllByPair(pair, from, to) }
        }

        @Test
        fun `history도 from과 to가 같으면 저장소를 부르지 않고 거부한다`() {
            assertThatThrownBy { service.findAll(pair, to, to) }
                .isInstanceOf(IllegalArgumentException::class.java)
                .hasMessageContaining("from < to")
            verify(exactly = 0) { premiumRepository.findAllByPair(any(), any(), any()) }
        }
    }

    @Nested
    inner class FindAggregation {

        private val pair = MarketPair.default(Symbol("BTC"))
        private val kst = AggregationZone.of("Asia/Seoul")

        private fun stubEmpty() {
            every { premiumRepository.findAggregationByPair(any(), any(), any(), any()) } returns emptyList()
        }

        @Test
        fun `pair, 인터벌, 기간으로 집계 데이터를 조회한다`() {
            val from = Instant.parse("2024-01-01T00:00:00Z")
            val to = Instant.parse("2024-01-01T01:00:00Z")
            val snapshots = listOf(
                PremiumAggregationSnapshot(
                    pair = pair,
                    high = BigDecimal("2.50"),
                    low = BigDecimal("1.00"),
                    open = BigDecimal("1.50"),
                    close = BigDecimal("2.00"),
                    avg = BigDecimal("1.75"),
                    count = 60,
                    observedAt = from,
                ),
            )
            every { premiumRepository.findAggregationByPair(pair, "1h", from, to) } returns snapshots

            val result = service.findAggregation(pair, "1h", from, to, kst)

            assertThat(result).hasSize(1)
            assertThat(result[0].high).isEqualByComparingTo(BigDecimal("2.50"))
        }

        @Test
        fun `경계에 맞은 to의 버킷은 범위에 넣지 않는다`() {
            stubEmpty()

            service.findAggregation(
                pair,
                "1h",
                Instant.parse("2024-01-01T00:00:00Z"),
                Instant.parse("2024-01-01T01:00:00Z"),
                kst,
            )

            verify(exactly = 1) {
                premiumRepository.findAggregationByPair(
                    pair,
                    "1h",
                    Instant.parse("2024-01-01T00:00:00Z"),
                    Instant.parse("2024-01-01T01:00:00Z"),
                )
            }
        }

        @Test
        fun `경계 사이의 to는 그 시각이 든 버킷까지 넣는다`() {
            stubEmpty()

            service.findAggregation(
                pair,
                "1h",
                Instant.parse("2024-01-01T00:00:00Z"),
                Instant.parse("2024-01-01T01:30:00Z"),
                kst,
            )

            verify(exactly = 1) {
                premiumRepository.findAggregationByPair(
                    pair,
                    "1h",
                    Instant.parse("2024-01-01T00:00:00Z"),
                    Instant.parse("2024-01-01T02:00:00Z"),
                )
            }
        }

        @Test
        fun `1분 집계도 겹치는 버킷만 넣는다`() {
            stubEmpty()

            service.findAggregation(
                pair,
                "1m",
                Instant.parse("2024-01-01T00:00:30Z"),
                Instant.parse("2024-01-01T00:05:00Z"),
                kst,
            )

            verify(exactly = 1) {
                premiumRepository.findAggregationByPair(
                    pair,
                    "1m",
                    Instant.parse("2024-01-01T00:00:00Z"),
                    Instant.parse("2024-01-01T00:05:00Z"),
                )
            }
        }

        @Test
        fun `from이 최대 범위를 초과하면 to에서 거꾸로 잘린다`() {
            val to = Instant.parse("2026-03-03T10:00:00Z")
            stubEmpty()

            service.findAggregation(pair, "1m", to.minus(Duration.ofHours(48)), to, kst)

            verify(exactly = 1) {
                premiumRepository.findAggregationByPair(pair, "1m", to.minus(Duration.ofHours(24)), to)
            }
        }

        @Test
        fun `1시간 집계 범위가 정확히 30일이면 자르지 않는다`() {
            val to = Instant.parse("2026-03-03T10:00:00Z")
            val from = to.minus(Duration.ofDays(30))
            stubEmpty()

            service.findAggregation(pair, "1h", from, to, kst)

            verify(exactly = 1) { premiumRepository.findAggregationByPair(pair, "1h", from, to) }
        }

        @Test
        fun `상한을 단위 미만만큼 넘는 web 첫 로드는 창 시작 버킷을 잃지 않는다`() {
            val now = Instant.parse("2026-03-03T10:00:42Z")
            val windowStart = Instant.parse("2026-03-02T10:00:00Z")
            stubEmpty()

            service.findAggregation(pair, "1m", windowStart, now, kst)

            verify(exactly = 1) {
                premiumRepository.findAggregationByPair(pair, "1m", windowStart, Instant.parse("2026-03-03T10:01:00Z"))
            }
        }

        @Test
        fun `지원하지 않는 interval이면 InvalidPremiumInputException`() {
            val to = Instant.parse("2026-03-03T10:30:45Z")

            assertThatThrownBy { service.findAggregation(pair, "5m", to.minusSeconds(60), to, kst) }
                .isInstanceOf(InvalidPremiumInputException::class.java)
                .hasMessageContaining("5m")
        }

        @Test
        fun `from과 to가 같으면 조회를 거부한다`() {
            val at = Instant.parse("2026-03-03T10:30:45Z")

            assertThatThrownBy { service.findAggregation(pair, "1h", at, at, kst) }
                .isInstanceOf(IllegalArgumentException::class.java)
                .hasMessageContaining("from < to")
        }

        @Test
        fun `from이 to보다 늦으면 조회를 거부한다`() {
            val to = Instant.parse("2026-03-03T10:30:45Z")

            assertThatThrownBy { service.findAggregation(pair, "1h", to.plusSeconds(1), to, kst) }
                .isInstanceOf(IllegalArgumentException::class.java)
                .hasMessageContaining("from < to")
        }

        @Test
        fun `반환 snapshot pair가 요청과 다르면 IllegalArgumentException이다`() {
            val from = Instant.parse("2024-01-01T00:00:00Z")
            val other = MarketPair(Symbol("BTC"), Exchange.UPBIT, Exchange.BINANCE)
            every { premiumRepository.findAggregationByPair(any(), any(), any(), any()) } returns listOf(
                PremiumAggregationSnapshot(
                    pair = other,
                    high = BigDecimal.ONE,
                    low = BigDecimal.ONE,
                    open = BigDecimal.ONE,
                    close = BigDecimal.ONE,
                    avg = BigDecimal.ONE,
                    count = 1,
                    observedAt = from,
                ),
            )

            assertThatThrownBy { service.findAggregation(pair, "1h", from, from.plusSeconds(3600), kst) }
                .isInstanceOf(IllegalArgumentException::class.java)
                .isNotInstanceOf(InvalidPremiumInputException::class.java)
                .hasMessageContaining("pair")
        }

        @Test
        fun `일 집계는 KST 업무 일자 경계로 정규화한다`() {
            stubEmpty()

            service.findAggregation(
                pair,
                "1d",
                Instant.parse("2024-01-01T16:00:00Z"),
                Instant.parse("2024-01-02T01:00:00Z"),
                kst,
            )

            verify(exactly = 1) {
                premiumRepository.findAggregationByPair(
                    pair,
                    "1d",
                    Instant.parse("2024-01-01T15:00:00Z"),
                    Instant.parse("2024-01-02T15:00:00Z"),
                )
            }
        }

        @Test
        fun `일 집계의 to가 KST 자정이면 그 날짜는 넣지 않는다`() {
            stubEmpty()

            service.findAggregation(
                pair,
                "1d",
                Instant.parse("2024-01-01T15:00:00Z"),
                Instant.parse("2024-01-03T15:00:00Z"),
                kst,
            )

            verify(exactly = 1) {
                premiumRepository.findAggregationByPair(
                    pair,
                    "1d",
                    Instant.parse("2024-01-01T15:00:00Z"),
                    Instant.parse("2024-01-03T15:00:00Z"),
                )
            }
        }

        @Test
        fun `같은 구간도 UTC 일 집계 경계는 KST와 다르다`() {
            stubEmpty()

            service.findAggregation(
                pair,
                "1d",
                Instant.parse("2024-01-01T16:00:00Z"),
                Instant.parse("2024-01-02T01:00:00Z"),
                AggregationZone.of("UTC"),
            )

            verify(exactly = 1) {
                premiumRepository.findAggregationByPair(
                    pair,
                    "1d",
                    Instant.parse("2024-01-01T00:00:00Z"),
                    Instant.parse("2024-01-03T00:00:00Z"),
                )
            }
        }
    }
}
