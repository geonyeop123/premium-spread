package io.premiumspread.redis

import java.time.Duration

/**
 * Redis TTL 상수
 */
object RedisTtl {
    // Ticker 캐시: 5초 (1초 갱신 * 5회 여유)
    val TICKER: Duration = Duration.ofSeconds(5)

    // FX 캐시: 40분. FX 수집 허용 공백(Domain FxIngestionFreshness, 30분) + 5분 이상이어야 한다 — 캐시가 freshness 판정보다
    // 먼저 만료되면 판정은 신선인데 값이 없는 #93 이 재발한다. infrastructure:common FxCacheTtlContractTest 가 강제한다.
    val FX: Duration = Duration.ofMinutes(40)

    // Premium 캐시: 15초. 현재값 신선도 판정(Domain MarketEvidence.CURRENT_MAX_AGE, 10초)보다 길어야 한다 — 쓰기 공백에 키가 먼저 사라지면
    // 판정은 신선인데 값이 없다. infrastructure:common PremiumCacheTtlContractTest 가 강제한다.
    val PREMIUM: Duration = Duration.ofSeconds(15)

    /** Legacy symbol-only premium key를 읽는 cutover window. Writer는 이 key를 갱신하지 않는다. */
    val PREMIUM_LEGACY_READ_WINDOW: Duration = Duration.ofSeconds(5)

    // Premium History: 1시간
    val PREMIUM_HISTORY: Duration = Duration.ofHours(1)

    // 초당 데이터 (ZSet): 5분
    val SECONDS_DATA: Duration = Duration.ofMinutes(5)

    // 분 집계 데이터: 25시간 (차트 최대 24시간 + 1시간 버퍼)
    val MINUTES_DATA: Duration = Duration.ofHours(25)

    // 시간 집계 데이터: 31일 (차트 최대 30일 + 1일 버퍼)
    val HOURS_DATA: Duration = Duration.ofDays(31)

    // 일 집계 데이터: 366일 (차트 최대 365일 + 1일 버퍼)
    val DAYS_DATA: Duration = Duration.ofDays(366)

    // 서머리 캐시
    object Summary {
        val ONE_MINUTE: Duration = Duration.ofSeconds(10)
        val TEN_MINUTES: Duration = Duration.ofSeconds(30)
        val ONE_HOUR: Duration = Duration.ofMinutes(1)
        val ONE_DAY: Duration = Duration.ofMinutes(5)
    }

    // 배치 헬스 체크: 5분
    val BATCH_HEALTH: Duration = Duration.ofMinutes(5)

    // Lock lease time
    object Lock {
        // FX 락: 30초
        val FX_LEASE: Duration = Duration.ofSeconds(30)

        // Premium 락: 2초
        val PREMIUM_LEASE: Duration = Duration.ofSeconds(2)
    }
}
