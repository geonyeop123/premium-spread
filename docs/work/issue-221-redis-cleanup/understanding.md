# 개발자 이해문서 — refactor: cache·redis 미사용 Redisson·락·key·reader 제거와 옛 포맷 분기·metadata 합성 정리

- PR: https://github.com/geonyeop123/premium-spread/pull/236
- 브랜치: refactor/issue-221-redis-cleanup ← dev
- 이슈: #221 (#210 전수조사 wave 2, W2-4)
- 작성: 2026-12-16 · 문맥: warm

## 1. TL;DR

- 아무도 쓰지 않던 Redisson·분산락·Redis key·cache reader/writer 메서드·after-commit 실행기를 지웠다. Redis는 이제 Spring Data Redis(Lettuce) + `StringRedisTemplate` 하나로만 접속한다.
- #214가 남긴 호환 분기(premium seconds 4-segment, ticker seconds `{price}` 단독 member)를 지웠다. v2 premium payload의 metadata 합성을 금지했고, legacy hit 때 outcome이 두 번 계수되던 문제를 고쳤다.
- ticker 시계열 key에 quote를 붙였다(`ticker:{unit}:{exchange}:{symbol}:{quote}`). 시계열 쓰기(같은 score 제거 → ZADD → PEXPIRE → retention 삭제)는 Lua 스크립트 하나로 원자 실행한다.

## 2. 왜

- **죽은 코드가 계약처럼 보였다.** Redisson client·`DistributedLockManager`·`lock:fx`/`lock:premium`/`batch:health` key 등은 호출처가 없었다. 그런데 runbook과 설정(`REDIS_POOL_*`)에는 운영 계약처럼 적혀 있었다. 앱이 뜰 때 Redisson client도 함께 초기화됐다. job lock은 이미 `RedisJobLockAdapter`(owner token, `StringRedisTemplate`)가 맡고 있었다.
- **#214 후속.**
  - #214는 premium seconds member에 epoch를 넣고, 옛 4-segment member를 읽는 분기를 TTL(5분) 동안만 남겨 두었다. 그 기간이 지났으므로 분기를 지운다.
  - 같은 이슈 코멘트에서 `ZREMRANGEBYSCORE`→`ZADD`가 따로 나가는 비원자성도 지적됐다. job lease가 만료돼 writer 둘이 겹치면 같은 score에 member가 둘 남고, 그만큼 집계 count·avg가 오염된다.
- **quote가 key에 없었다.** ticker 시계열 key는 `ticker:minutes:bithumb:btc`처럼 quote가 빠져 있었다. 같은 거래소·심볼에 quote가 둘인 시장이 생기면 한 key에 섞인다.
- **계수 왜곡.** premium current·aggregation·summary reader는 v2 miss에서 MISS를 기록했다. 그 뒤 legacy에서 찾으면 LEGACY_HIT를 또 기록했다. 그래서 `cache.read.total`의 hit ratio가 실제와 달랐다.
- **제약.**
  - wave 2 병렬 PR(#218~#223)과 파일이 겹치지 않아야 한다. `apps/batch/**`·`domain/**`·cache 밖 `infrastructure/batch/**`는 #220 소유다.
  - Redis key/TTL/payload 변경은 `modules:redis`와 `docs/runbooks/redis-contract.md`를 함께 바꾼다(아키텍처 규칙).

## 3. 무엇을 바꿨나

| 영역 | 변경 | 핵심 파일 |
|---|---|---|
| Redisson 제거 | 의존성·버전·`RedissonConfig`·`DistributedLockManager`·`RedissonClientProperties`·`RedisTtl.Lock`·yml `redisson` 블록 삭제, lockfile 재생성 | `modules/redis/build.gradle.kts`, `modules/redis/src/main/resources/redis.yml`, `RedisRuntimeProperties.kt` |
| key 정리 | `tickerSecondsKey`·`premiumSecondsKey`·`premium{Minutes,Hours,Days}Key`·`lockFx`·`lockPremium`·`batchHealth` 삭제. `tickerTimeSeriesKey(unit, exchange, symbol, quote)`·`premiumLegacyAggregationKey` 추가 | `RedisKeyGenerator.kt`, `TickerAggregationTimeUnit.kt`, `AggregationTimeUnit.kt` |
| Lua 원자 쓰기 | `TimeSeriesCacheSupport.add`가 네 명령을 스크립트 하나로 실행. 시그니처 유지 | `modules/redis/.../support/TimeSeriesCacheSupport.kt` |
| ticker 시계열 | seconds key에 quote, member `{epochMs}:{price}`만 허용(epoch≠score → corrupt). 집계 저장·조회도 quote key. `saveAll`·`saveToSeconds`·`get` 삭제 | `infrastructure/batch/.../cache/TickerCacheService.kt`, `TickerAggregateAdapter.kt` |
| premium seconds | 5-segment만 읽는다. legacy `premium:seconds:{symbol}` 읽기 없음 | `PremiumCacheOperations.kt` |
| common reader/writer | 미사용 메서드(`getBithumbBtc`·`getUsdKrw*`·`getBtc`·`exists` 등) 삭제. writer는 즉시 쓰기만 하고 `AfterCommitCacheExecutor`·`CommonCacheMarker`는 삭제. v2 payload에 metadata 4키 중 하나라도 없으면 CORRUPT. 합성은 unversioned legacy에만 | `infrastructure/common/.../cache/**` |
| 한 읽기 한 outcome | current·aggregation·summary·seconds 모두 HIT/LEGACY_HIT/CORRUPT/MISS/ERROR 중 하나만 기록 | `PremiumCacheReader.kt`, `PremiumAggregationCacheReader.kt`, `PremiumCacheOperations.kt` |
| adapter | cache hit 변환을 `toDomain()`으로 통일. 테스트에서만 쓰던 `findLatestMinute/Hour/Day`·`findActiveBySymbol` 삭제(통합 테스트는 `AggregationRowQueries` JDBC helper로) | `JpaPremiumRepositoryAdapter.kt`, `JpaTickerRepositoryAdapter.kt`, `JdbcExchangeRateRepositoryAdapter.kt`, `apps/batch/src/integrationTest/.../support/AggregationRowQueries.kt` |
| 테스트 | 실제 Redis 원자성·범위 테스트 신설, 통합 테스트 seed를 새 포맷으로, common migration 테스트를 공용 MySQL 컨테이너로 이동, 삭제 계약을 reflection으로 고정 | `TimeSeriesCacheSupportIntegrationTest`, `RedisCleanupContractTest`, `PremiumRedisContractTest`, `*AggregationE2ETest`, `PremiumSecondsCacheIntegrationTest` |
| 문서 | runbook key 표·계수 규칙·Lua·ticker key 이행 절, configuration-profiles의 Redisson 문장 | `docs/runbooks/redis-contract.md`, `docs/runbooks/configuration-profiles.md` |

## 4. 설계

시계열 쓰기와 읽기의 경로다. writer 셋이 한 지원 객체를 거치고, reader는 `[from,to)`로 읽어 한 outcome만 남긴다.

```mermaid
flowchart LR
  subgraph writers[batch writers]
    TS[TickerCacheService<br/>seconds·minutes·hours]
    PS[PremiumSecondsCacheOperations]
    PA[Premium aggregation]
  end
  TS --> ADD
  PS --> ADD
  PA --> ADD
  ADD["TimeSeriesCacheSupport.add<br/>Lua: ZREMRANGEBYSCORE s s → ZADD → PEXPIRE → ZREMRANGEBYSCORE -inf cutoff"] --> R[(Redis ZSet<br/>ticker:unit:ex:sym:quote<br/>premium:k:f:sym:unit)]
  R --> RANGE["rangeByTime [from,to)"]
  RANGE --> PARSE{member 전부 유효?}
  PARSE -- 예 --> HIT[hit 1회]
  PARSE -- 하나라도 손상 --> CORRUPT[corrupt 1회 · 빈 결과]
  RANGE -- 비어 있음 --> MISS[miss 1회]
```

premium current/aggregation reader의 legacy 분기다. 어느 경로든 계수는 한 번이다.

```mermaid
flowchart TD
  A[v2 key 읽기] -->|found| V[v2 파싱: metadata 4키 필수] --> H[HIT 또는 CORRUPT]
  A -->|Redis 오류| E[ERROR]
  A -->|missing| D{default pair?}
  D -- 아니오 --> M[MISS]
  D -- 예 --> L[legacy key 읽기 · TTL 5초로 단축]
  L -->|found| LH[LEGACY_HIT 또는 CORRUPT]
  L -->|missing| M
```

## 5. 주요 결정과 버린 대안

- **D1. ticker 시계열 key에 quote를 넣는다. 기존 key는 이행하지 않는다(코디네이터 승인, 안 (a)).**
  - **이유.** 이슈의 두 번째 안("저장된 quote가 다르면 miss")은 member에 currency가 없어서 payload 포맷부터 바꿔야 한다. 그렇게 해도 quote가 다른 두 시장이 한 key를 나눠 쓰는 문제는 그대로 남는다.
  - **버린 대안 (b) 배포 때 `RENAME`.** 배포 스크립트가 모르는 수동 단계가 끼어든다.
  - **버린 대안: 코드 dual-read.** 이 이슈가 지우는 종류의 cutover 분기를 새로 만드는 셈이다.
  - **trade-off.** 배포 직후 거래소·심볼마다 `ticker_minute`·`ticker_hour`·`ticker_day` 부분 집계 row가 1건씩 생긴다. 운영에서 읽는 곳은 API ticker fallback의 최신 minute `close`뿐이고, 부분 minute의 `close`도 그 분 마지막 초 가격이라 값이 맞다.
- **D2. Lua 원자화. retention cutoff는 앱 `Clock`으로 계산한다.**
  - **codex 지적.** codex 집중 리뷰가 "cutoff를 Redis `TIME`으로 계산하라"고 지적했다.
  - **반박 근거.**
    - dev 구현도 앱 시각을 읽은 뒤 별도 round trip을 보냈다. 지연은 오히려 줄었다.
    - retention은 정합 계약이 아니라 메모리 상한이다.
    - 고정 `Clock` 테스트로 결정적으로 검증할 수 있어야 한다.
  - **결과.** 위 근거로 반박했고 codex가 ACCEPTED했다.
- **D3. v2 metadata 합성 금지.** `schema_version=2`인데 metadata 4키 중 하나라도 없으면 corrupt로 본다. default pair·`FX_PROVIDER` 합성은 unversioned legacy payload에만 남긴다. legacy key는 정의상 default pair라 합성해도 identity가 바뀌지 않는다. `CachedPremium`의 기본 인자도 지워 합성 지점을 reader 하나로 줄였다.
- **D4. aggregation 조회는 cache hit여도 DB와 병합한다.** 코드 주석으로 남긴 이유는 셋이다.
  - cache만으로는 coverage를 판정할 수 없다.
  - 같은 bucket이면 DB가 정본이다(백필·재집계 반영).
  - interval별 범위 상한이 있어 DB 조회 비용이 작다.
- **버린 것: `RedisJobLockAdapter`·`BATCH_HEALTH` 삭제.** 둘 다 실제로 쓰이는 job lock과 `batch:last_run` TTL이라 남겼다.

## 6. 동작 확인 방법

```bash
# 이슈 완료 기준 1 (Docker 필요, 단일 Gradle 호출)
./gradlew test architectureTest :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest \
  :apps:api:integrationTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon

# 원자성·[from,to)·retention·TTL·16스레드 동시 쓰기 (실제 Redis)
./gradlew :infrastructure:common:integrationTest --tests '*TimeSeriesCacheSupportIntegrationTest' --offline --no-daemon

# runbook ↔ 코드 key/TTL 대조, 삭제 문자열 부재
./gradlew :infrastructure:batch:test --tests '*PremiumRedisContractTest' --tests '*RedisCleanupContractTest' --offline --no-daemon

# quote key·옛 4-segment corrupt·집계 E2E
./gradlew :apps:batch:integrationTest --tests '*TickerAggregationE2ETest' --tests '*PremiumSecondsCacheIntegrationTest' --offline --no-daemon
```

이슈 완료 기준 3(기동 로그에 Redisson 없음)은 AC10 실행의 JUnit XML `system-out`을 `redisson`으로 grep해 확인한다(dod 증거 로그).

## 7. 후속·리스크·함정

- **DB 집계 unique key에 currency가 없다(범위 밖).**
  - V6의 `uk_exchange_symbol_minute`(`V6__create_ticker_and_exchange_rate_tables.sql:14`), `uk_exchange_symbol_hour`(`:31`), `uk_exchange_symbol_day`(`:48`)에 currency가 빠져 있다.
  - Redis key는 quote로 갈렸지만, 같은 거래소·심볼에서 quote 두 개를 수집하면 DB row는 서로 덮어쓴다.
  - 고치려면 migration이 필요한 별도 이슈다.
- **USD·USDT는 key로 갈리지 않는다.**
  - `Currency`는 KRW·USD 둘뿐이다. Binance USDT는 `MarketData.kt`에서 `USD`로 정규화되므로 key가 `...:binance:btc:usd`다.
  - 같은 거래소에서 USD·USDT 시장을 함께 수집하면 섞인다. 지금은 그런 수집이 없다.
- **배포 직후 부분 집계 row.**
  - 거래소·심볼마다 `ticker_minute`·`ticker_hour`·`ticker_day` row가 1건씩 부분 집계로 생긴다.
  - 옛 key는 seconds 5분, minutes 25시간, hours 31일 뒤 사라진다.
  - 롤백하면 롤백 시점의 bucket에 같은 일이 한 번 더 생긴다. 자세한 내용은 `docs/runbooks/redis-contract.md`의 "Ticker 시계열 key 이행" 절에 있다.
- **함정: 공유 meter.** 공용 Spring context의 batch 통합 테스트에서 meter registry가 테스트 사이에 공유된다. 그래서 `cache.read.total`은 before/after 차이로만 단언한다.
- **함정: retention 테스트는 고정 시계에 의존한다.** `TickerCacheServiceScoreTest`의 retention은 `TimeSeriesCacheSupport`가 `FixedClockTestConfig`의 `Clock` bean을 받아야 성립한다.
- **#220과 머지가 충돌할 수 있다.** #220 소유인 `apps/batch` 테스트 파일을 호출부만 최소한으로 고쳤다.
  - `BatchTestConfig`, `TickerCacheServiceScoreTest`
  - 집계 테스트 4개
  - `ActiveSubscriptionReadRepositoryTest`, `PremiumSecondsCacheIntegrationTest`
  - 신규 `support/AggregationRowQueries.kt`

  apps/api의 `PremiumRepositoryImplTest`도 `CachedPremium` 필수 인자를 넣느라 수정했다.
- **남겨 둔 것.**
  - `gradle/verification-metadata.xml`의 redisson 항목: 의존성에서 빠졌으니 검증 대상이 아니라 무해하다.
  - `supports/logging` logback의 `org.redisson` logger: #222 소유 영역이다.
  - `ActiveSubscriptionView`: 이제 쓰이지 않지만 plan 범위 밖이라 남겼다.
