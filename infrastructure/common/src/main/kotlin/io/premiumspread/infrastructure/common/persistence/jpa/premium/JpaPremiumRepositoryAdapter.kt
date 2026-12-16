package io.premiumspread.infrastructure.common.persistence.jpa.premium

import io.premiumspread.domain.aggregation.AggregationUnit
import io.premiumspread.domain.aggregation.AggregationWindow
import io.premiumspread.domain.aggregation.PremiumAggregationReadPort
import io.premiumspread.infrastructure.common.cache.premium.PremiumAggregationCacheReader
import io.premiumspread.infrastructure.common.cache.premium.PremiumCacheReader
import io.premiumspread.infrastructure.common.persistence.jdbc.premium.PremiumAggregationQueryRepository
import io.premiumspread.domain.premium.Premium
import io.premiumspread.domain.premium.PremiumAggregationSnapshot
import io.premiumspread.domain.premium.PremiumRepository
import io.premiumspread.domain.premium.PremiumSnapshot
import io.premiumspread.domain.market.MarketPair
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class JpaPremiumRepositoryAdapter(
    private val premiumRepository: SpringDataPremiumRepository,
    private val premiumCacheReader: PremiumCacheReader? = null,
    private val premiumAggregationCacheReader: PremiumAggregationCacheReader? = null,
    private val premiumAggregationQueryRepository: PremiumAggregationQueryRepository,
) : PremiumRepository,
    PremiumAggregationReadPort {

    private val log = LoggerFactory.getLogger(javaClass)

    override fun save(premium: Premium): Premium = premiumRepository.save(premium)

    override fun findById(id: Long): Premium? = premiumRepository.findByIdAndDeletedAtIsNull(id)

    override fun findLatestByPair(pair: MarketPair): Premium? = premiumRepository.findLatestByPair(
        symbol = pair.symbol.code,
        koreaExchange = pair.koreaExchange,
        foreignExchange = pair.foreignExchange,
    )

    override fun findLatestSnapshotByPair(pair: MarketPair): PremiumSnapshot? {
        val symbol = pair.symbol
        val cached = premiumCacheReader?.get(pair)
        if (cached != null && pair == cached.pair) {
            log.debug("Premium snapshot cache hit: {}", symbol.code)
            return cached.toDomain()
        }

        log.debug("Premium snapshot cache miss, falling back to pair DB JOIN query: {}", pair)
        return premiumRepository.findLatestSnapshotByPair(
            symbol = symbol.code,
            koreaExchange = pair.koreaExchange,
            foreignExchange = pair.foreignExchange,
        )?.toDomain()
    }

    override fun findAllByPair(pair: MarketPair, from: Instant, to: Instant): List<Premium> =
        premiumRepository.findAllByPairAndPeriod(
            symbol = pair.symbol.code,
            koreaExchange = pair.koreaExchange,
            foreignExchange = pair.foreignExchange,
            from = from,
            to = to,
        )

    override fun findAggregationByPair(
        pair: MarketPair,
        interval: String,
        from: Instant,
        to: Instant,
    ): List<PremiumAggregationSnapshot> {
        require(from < to) { "Aggregation range must satisfy from < to." }
        val symbol = pair.symbol
        val cached = premiumAggregationCacheReader?.findByInterval(pair, interval, from, to)
        val persisted = premiumAggregationQueryRepository.findByInterval(pair, interval, from, to)
        if (cached == null) {
            log.debug("Aggregation cache miss, using DB: {} {}", symbol.code, interval)
            return persisted
        }

        // cache hit 여도 DB 를 조회해 병합한다. cache 만으로 끝내지 않는 이유는 셋이다.
        // 1) coverage 판정 불가: payload 에 범위가 다 적재됐다는 표식이 없다. 빈 bucket 이 eviction 때문인지,
        //    batch 정지로 원래 없는지, 아직 진행 중인 마지막 bucket 인지 구별할 수 없다.
        // 2) DB 정본: 같은 시각 bucket 은 DB 값을 쓴다. 백필·재집계로 DB 를 고친 경우 cache 가 그 값을 가리면 안 된다.
        // 3) 범위 상한: interval 별 조회 범위에 상한이 있어 DB 조회 비용이 작다.
        log.debug(
            "Aggregation cache/DB merge: {} {} (cache={}, DB={})",
            symbol.code,
            interval,
            cached.size,
            persisted.size,
        )
        return (cached + persisted)
            .associateBy(PremiumAggregationSnapshot::observedAt)
            .values
            .sortedBy(PremiumAggregationSnapshot::observedAt)
    }

    /**
     * [window] 의 [from, to) 를 [unit] interval 로 findAggregationByPair 에 위임한다.
     * [window] 의 zone 은 쓰지 않는다 — DAY 의 날짜 변환은 infra AggregationInfrastructureProperties.aggregationZone(= aggregation.zone)이 한다.
     * pair 불일치 검사는 방어적 이중 확인이다(현재 원천은 요청 pair 로만 snapshot 을 만든다 — design §2.2).
     */
    override fun read(
        pair: MarketPair,
        window: AggregationWindow,
        unit: AggregationUnit,
    ): List<PremiumAggregationSnapshot> {
        val interval = when (unit) {
            AggregationUnit.MINUTE -> "1m"
            AggregationUnit.HOUR -> "1h"
            AggregationUnit.DAY -> "1d"
        }
        val snapshots = findAggregationByPair(pair, interval, window.from, window.to)
        check(snapshots.none { it.pair != pair }) { "premium aggregation pair mismatch" }
        return snapshots
    }
}
