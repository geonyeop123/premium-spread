# plan — #221 cache·redis 정리

- 계약: `dod.md` (FROZEN, D1 = (a) 공백 수용)
- 구현: 메인 세션. 태스크 7개이고 서로 같은 파일(`RedisKeyGenerator`, reader, runbook)에 기대므로 위임하지 않는다(병렬 조건 불충족, 8개 미만).
- 테스트 범위: 태스크 중에는 클래스 필터·변경 모듈만. 전체 명령(AC10)은 리뷰 수정 뒤 1회.

## T1. modules:redis — Redisson 제거, key·TTL 정리, key 형식 단일화, Lua `add`

- 바꿀 파일: `modules/redis/build.gradle.kts`, `gradle.properties`, root `build.gradle.kts`(expected versions 2행), `redis.yml`, `RedisFoundationAutoConfiguration`, `RedisRuntimeProperties`(RedissonClientProperties 삭제), `RedisKeyGenerator`, `RedisTtl`, `AggregationTimeUnit`, `TickerAggregationTimeUnit`, `support/TimeSeriesCacheSupport`, 삭제: `DistributedLockManager.kt`, `RedissonConfig.kt`. 테스트: `RedisFoundationAutoConfigurationTest`, `RedisRuntimePropertiesTest`, `RedisKeyGeneratorTest`, `TimeSeriesCacheSupportTest`, testFixtures 주석. 호출부: `apps/batch/.../BatchTestConfig.kt`, `CommonInfrastructureAutoConfigurationTest`. lockfile 6개 재생성.
- 공개 시그니처:
  - `RedisKeyGenerator.premiumLegacyAggregationKey(unit: String, symbol: String)` = `premium:{unit}:{symbol}`
  - `RedisKeyGenerator.tickerTimeSeriesKey(unit: String, exchange: String, symbol: String, quote: String)` = `ticker:{unit}:{exchange}:{symbol}:{quote}` (모두 소문자)
  - `AggregationTimeUnit.keyFor(symbol)` → 위 legacy 함수 위임. `TickerAggregationTimeUnit.keyFor(exchange, symbol, quote)`
  - `TimeSeriesCacheSupport.add(key, value, timestamp, ttl, retentionPeriod)` 시그니처 불변, 내부는 Lua 1회
- Lua(비자명 알고리즘):
  ```lua
  -- KEYS[1]=key ARGV: score member ttlMs cutoff(없으면 빈 문자열)
  redis.call('ZREMRANGEBYSCORE', KEYS[1], ARGV[1], ARGV[1])
  redis.call('ZADD', KEYS[1], ARGV[1], ARGV[2])
  redis.call('PEXPIRE', KEYS[1], ARGV[3])
  if ARGV[4] ~= '' then redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', '(' .. ARGV[4]) end
  return 1
  ```
  cutoff는 현재 구현과 같은 기준(`now - retention`, 미만 삭제)을 유지한다 — 구현 시 현재 코드의 경계(`-inf..cutoff` 포함 여부)를 그대로 옮긴다.
- 테스트: `RedisFoundationAutoConfigurationTest` — `org.redisson.api.RedissonClient` classpath 부재, `DistributedLockManager` 타입 부재(이름 기반) (AC1). `RedisKeyGeneratorTest` — 새 두 함수 형식·소문자 (AC7). `TimeSeriesCacheSupportTest` — `add`가 script 1회 실행, `rangeByTime` from≥to 거부.
- 검증: `./gradlew :modules:redis:test --offline --no-daemon`, 컴파일 `./gradlew compileKotlin compileTestKotlin --offline`(의존 모듈).

## T2. 실제 Redis ZSet 통합 테스트

- 새 파일: `infrastructure/common/src/integrationTest/.../cache/TimeSeriesCacheSupportIntegrationTest.kt` (`RedisTestContainersConfig.host()/port()` + Lettuce, `@Tag("integration")`, 고정 Instant)
- 테스트: same score replace / `[from,to)` 경계 / retention cutoff / TTL / 16스레드 동시 같은 score → 1 member (AC8)
- 검증: `./gradlew :infrastructure:common:integrationTest --tests '*TimeSeriesCacheSupportIntegrationTest' --offline --no-daemon`

## T3. infra:common cache — reader·writer 정리, metadata 합성 금지, 이중 계수, after-commit 삭제

- 삭제: `CommonCacheMarker`, `AfterCommitCacheExecutor`(+등록, 테스트), `PremiumCacheTransactionIntegrationTest`, 3 writer `saveAfterCommit`(생성자에서 executor 제거), reader 미사용 메서드(design §1).
- `PremiumCacheReader`: 중복 version 검사 삭제, v2는 metadata 4키 필수(없으면 CORRUPT·null), unversioned legacy만 default 합성, legacy 경로 계수 = 한 결과. `CachedPremium` 기본값 인자 제거.
- `PremiumAggregationCacheReader`: legacy 계수 한 결과. legacy key는 `AggregationTimeUnit.keyFor` 유지.
- 테스트: `PremiumCacheCutoverTest`, `PremiumAggregationCacheReaderTest` 갱신 (AC6).
- 검증: `./gradlew :infrastructure:common:test --offline --no-daemon`

## T4. infra:common persistence — 변환·주석·미사용 repository 메서드

- `JpaPremiumRepositoryAdapter`: cache hit `cached.toDomain()`, `findAggregationByPair` 주석 D4 세 근거.
- `JpaTickerRepositoryAdapter`: cache hit `cached.toDomain()`.
- `JdbcExchangeRateRepositoryAdapter`: cache hit `toDomain()`, DB 분기 `ExchangeRateQueryRepository.ExchangeRateSnapshot.toDomain()` 추가.
- 삭제: `PremiumAggregationRepository`·`TickerAggregationRepository`의 `findLatestMinute/Hour/Day`, `ActiveSubscriptionReadRepository.findActiveBySymbol`·`ThresholdDirectionView`.
- 호출부(apps/batch integrationTest): 새 `support/AggregationRowQueries`(JdbcTemplate) + 4개 테스트 receiver 교체, `ActiveSubscriptionReadRepositoryTest` → `findActiveByPair(MarketPair.default(...))`.
- AC11 (a)(b).
- 검증: `./gradlew :infrastructure:common:test :apps:batch:compileIntegrationTestKotlin --offline --no-daemon`

## T5. infra:batch cache — 옛 포맷 분기·ticker key quote·쓰기 경로 통일

- `PremiumCacheOperations`: `readLegacySeconds`·4-segment 분기·`LEGACY_FORMAT_SEGMENTS` 삭제, v2 empty → MISS 1회. `readLegacySummary` 계수 한 결과.
- `TickerCacheService`: `saveAll`·`saveToSeconds` 삭제, seconds 쓰기 `timeSeriesCache.add` 경유, `parseTickerSeconds` `{epochMs}:{price}`만·epoch==score, key에 quote(`saveSecond`는 `MarketTick.quote`, `saveAggregation`/`getAggregationData`/`getSecondsData`/`aggregateSecondsData`/`aggregateData`에 quote 인자). `get` 손 변환 정리. 미사용 생성자 인자(redisTemplate·clock) 정리는 등록부(`BatchInfrastructureAutoConfiguration`, #220 소유)를 건드리지 않는 범위에서만.
- `TickerAggregateAdapter`: quote를 넘긴다(같은 패키지 `cache/**`).
- `FxCacheService`: `getUsdKrw*` 삭제.
- 새 `RedisCleanupContractTest`(리플렉션, AC3). `TickerCacheServiceBranchTest`(AC5·AC7), `PremiumCacheOperationsBranchTest`(AC4·AC6 summary) 갱신.
- 검증: `./gradlew :infrastructure:batch:test --offline --no-daemon`

## T6. apps/batch·infra:common 통합 테스트 정리

- `PremiumAggregationE2ETest.seedSecondsData` 5-segment, `PremiumSecondsCacheIntegrationTest` 혼재 테스트 → 4-segment CORRUPT 테스트(AC4), `TickerAggregationE2ETest` key quote(AC7).
- MySQL 6개 → `SharedMySqlContainer.database(...)` (AC11 c).
- 검증: `./gradlew :apps:batch:integrationTest --tests '*PremiumSecondsCacheIntegrationTest' --tests '*AggregationE2ETest' --tests '*AggregationRepositoryTest' --tests '*ActiveSubscriptionReadRepositoryTest' --offline --no-daemon`, `./gradlew :infrastructure:common:integrationTest --offline --no-daemon`

## T7. runbook·문서

- `docs/runbooks/redis-contract.md`: ticker 시계열 3행 quote, premium seconds 4-segment 문장 삭제, legacy cutover 표 seconds 행 삭제, 계수 규칙, D1 이행·배포·롤백·부분 row·옛 key TTL 소멸 시점, Redisson·lock·batch:health 0.
- `docs/runbooks/configuration-profiles.md` Redisson 문장.
- `PremiumRedisContractTest` 확장(AC9).
- 검증: `./gradlew :infrastructure:batch:test --tests '*PremiumRedisContractTest' --offline --no-daemon`, `bash docs/check-documentation.sh`
- 정본 문서(README·AGENTS·ARCHITECTURE_DESIGN·PROJECT_STATUS 자기 행)는 tech-docs 에이전트 단계에서.
