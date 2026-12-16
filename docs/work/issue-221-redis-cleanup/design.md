# 설계 — #221 cache·redis 정리

- 이슈: https://github.com/geonyeop123/premium-spread/issues/221 (상위 #210 wave 2, W2-4)
- 트랙: **L** — 3개 이상 모듈(`modules:redis`·`infrastructure:common`·`infrastructure:batch`)에 걸치고, ZSet 쓰기 원자성(동시성)과 ticker 시계열 Redis key 계약을 바꾼다.
- 기준 코드: dev `9a9e84b8` (wave 1 #211~#217 머지 뒤)

이슈 본문의 "정해진 것"은 사용자 결정이다. 이 문서는 그 결정을 현재 dev 코드 위치에 대응시키고, 이슈가 구현자에게 맡긴 선택(둘 중 하나·판단)만 근거와 함께 정한다.

## 1. 지우는 것 — 운영 사용 0을 다시 증명한 목록

grep(`--include=*.kt`, `build/` 제외)으로 main 소스 호출이 0인 것만 지운다. 지운 뒤 컴파일과 테스트가 마지막 증명이다.

| 대상 | 위치 | 현재 사용처 | 처리 |
|---|---|---|---|
| `DistributedLockManager`, `RedissonConfig`, `RedissonClientProperties` | `modules/redis` | `BatchTestConfig`(apps/batch 통합 테스트 bean)뿐. job lock은 `batch.jobs.*.lock-key` owner token lock(StringRedisTemplate)이라 무관 | 삭제. auto-config `@Import`·`@EnableConfigurationProperties`에서 뺀다 |
| Redisson 의존성 | `modules/redis/build.gradle.kts:14` `api(redisson)`, `gradle.properties:25`, root `build.gradle.kts:191,205` 버전 검증 map | — | 삭제. 6개 `gradle.lockfile` 재생성(`--write-locks`) |
| `spring.data.redis.redisson.*` 블록(`REDIS_POOL_SIZE` 등 6개 env) | `modules/redis/src/main/resources/redis.yml:6-12` | `RedissonClientProperties` 바인딩뿐 | 삭제. `docs/runbooks/configuration-profiles.md:30` 문장 정리 |
| `RedisKeyGenerator.tickerSecondsKey`, `premiumMinutesKey/HoursKey/DaysKey`, `lockFxKey`, `lockPremiumKey`, `batchHealthKey` | `modules/redis` | 0 | 삭제 |
| `RedisKeyGenerator.premiumSecondsKey` | `modules/redis` | `readLegacySeconds`뿐 → 그 분기를 지우면 0 | 삭제 |
| `RedisTtl.Lock.*` | `modules/redis` | 0 | 삭제 |
| `PremiumCacheReader.getBtc`, `get(symbol)`, `exists(pair)`, `exists(symbol)` | `infrastructure/common` | 0 (`get(symbol)`·`exists`는 테스트도 0) | 삭제 |
| `TickerCacheReader.getBithumbBtc`, `getBinanceBtc`, `exists` | `infrastructure/common` | 0 | 삭제 |
| `FxCacheReader.getUsdKrwRate`, `getUsdKrw`, `getUsdKrwSnapshot`, `exists` | `infrastructure/common` | 0 (`getUsdKrw`는 앞 둘만 부른다) | 삭제 |
| `FxCacheService.getUsdKrwData`, `getUsdKrw`, `getUsdKrwSnapshot` | `infrastructure/batch/.../cache` | 0 | 삭제 |
| `CommonCacheMarker` | `infrastructure/common` | 0 | 삭제 |
| `ActiveSubscriptionReadRepository.findActiveBySymbol`, `ThresholdDirectionView` | `infrastructure/common` | `ActiveSubscriptionReadRepositoryTest`(apps/batch 통합)뿐 | 삭제. 테스트 호출부는 `findActiveByPair(MarketPair.default(...))`로 한 줄씩 바꾼다 |
| `TickerCacheService.saveAll`, `saveToSeconds` | `infrastructure/batch/.../cache` | `TickerCacheServiceBranchTest`뿐 | 삭제 |
| `PremiumAggregationRepository.findLatestMinute/Hour/Day`, `TickerAggregationRepository.findLatestMinute/Hour/Day` | `infrastructure/common` | apps/batch 통합 테스트 4개 클래스뿐(`*AggregationRepositoryTest`, `*AggregationE2ETest`) | 삭제. 같은 SQL을 apps/batch 통합 테스트 지원 객체 하나(`AggregationRowQueries`)로 옮기고 호출부는 receiver만 바꾼다 |
| `*CacheWriter.saveAfterCommit` 3개와 `AfterCommitCacheExecutor` | `infrastructure/common` | `saveAfterCommit`는 `PremiumCacheTransactionIntegrationTest`뿐. executor는 writer 생성자 인자뿐 | **삭제**(§3 D3). writer 생성자에서 executor를 뺀다. bean 등록(`CommonInfrastructureAutoConfiguration.kt:118`)·`AfterCommitCacheExecutorTest`·`PremiumCacheTransactionIntegrationTest`도 삭제 |

이슈 목록 밖에서 추가한 것은 같은 파일의 같은 종류(호출 0인 reader 편의 메서드: `exists`, `getUsdKrw*`)뿐이다. 이슈 표현 "쓰지 않는 … reader 제거"의 범위로 본다.

**지우지 않는 것**

- `RedisTtl.BATCH_HEALTH`: `RedisJobRunRecorderAdapter`가 `batch:last_run:*` TTL로 쓴다.
- `RedisKeyGenerator.premiumKey`, `summaryKey`와 premium legacy aggregation key: runbook "Premium legacy cutover"의 current·aggregation·summary legacy 읽기는 이슈가 지우라고 하지 않았다. 이슈가 지정한 seconds legacy 읽기만 지운다.
- `PremiumCacheOperations`의 symbol 오버로드: 이슈 목록 밖이다.
- `architecture-tests`의 `VerifiedBalanceNoCacheArchitectureTest` 이름 목록(`RedissonClient`, `AfterCommitCacheExecutor`): 패턴 self-check용 문자열이라 클래스가 없어도 통과한다. `architecture-tests/**`는 W2-5(#222) 소유라 건드리지 않는다.

## 2. 옛 포맷 분기 정리

- **premium seconds legacy key 읽기 삭제** (`PremiumCacheOperations.kt:144-160` `readLegacySeconds`): v2 key 결과가 비면 `premium_seconds` MISS 한 번만 기록하고 빈 목록을 낸다.
- **premium seconds 4-segment member 분기 삭제** (`parseSeconds`, `LEGACY_FORMAT_SEGMENTS`): #214 배포 뒤 `SECONDS_DATA`(5분)가 지나 옛 member는 없다. 5 segment가 아니면 corrupt다. epoch==score 검사는 유지한다.
- **ticker seconds `{price}` 단독 member 분기 삭제** (`parseTickerSeconds`): member는 `{epochMs}:{price}`만 받는다. 첫 segment가 정수가 아니거나 score와 다르면 corrupt다(premium seconds와 같은 규칙). key가 바뀌므로(§3 D1) 옛 key의 옛 member는 애초에 읽히지 않는다.
- **`PremiumCacheReader` 중복 version 검사 삭제** (현재 `:130`): 바로 앞 `hasSupportedVersion`과 같은 조건이다.
- **v2 payload의 metadata 합성 금지** (현재 `:137-145`, `:157-162`): `schema_version=2` payload는 `korea_exchange`·`foreign_exchange`·`fx_source`·`fx_observed_at` 4개가 모두 있어야 한다. 하나라도 없으면 corrupt(CORRUPT 기록)다. default pair·`FX_PROVIDER`·`fxObservedAt=observedAt` 합성은 unversioned legacy payload(legacy key `premium:{symbol}`에서만 읽힌다)에만 남긴다. legacy key는 정의상 default pair이므로 그 합성은 identity를 바꾸지 않는다. `CachedPremium`의 기본값 인자도 지워 합성 지점을 reader 하나로 줄인다.
- **legacy hit 이중 계수 수정**: `PremiumCacheReader`, `PremiumAggregationCacheReader`, `PremiumSummaryCacheOperationsImpl`은 v2 miss에서 먼저 MISS를 기록하고 legacy에서 찾으면 LEGACY_HIT를 또 기록한다. 한 번의 읽기는 결과 하나만 기록한다: legacy에서 찾으면 LEGACY_HIT(파싱 실패면 CORRUPT)만, legacy도 없거나 non-default pair면 MISS만.

## 3. 결정

### D1. ticker 시계열 key에 quote를 넣는다 (열린 결정: 기존 key 이행 방법)

이슈가 허용한 두 안(key에 quote 포함 / 저장된 quote가 다르면 miss) 중 **key에 quote를 넣는다.** 현재 ticker 시계열 payload에는 currency가 없어서(`high:low:open:close:avg:count`, `{epochMs}:{price}`) 두 번째 안은 payload 포맷까지 바꿔야 하고, 같은 거래소·심볼에 quote가 둘인 시장(예: 업비트 KRW·USDT)이 한 key를 나눠 쓰는 문제를 남긴다.

- 새 key: `ticker:{seconds|minutes|hours}:{exchange}:{symbol}:{quote}` — 모두 소문자. 예: `ticker:minutes:bithumb:btc:krw`, `ticker:minutes:binance:btc:usd`. quote 는 `Currency.code` 소문자이고, Binance USDT 시장은 수집 단계(`TickerData.toMarketTick`)에서 `USD`로 정규화되므로 `usd`다. `Currency`가 KRW·USD 둘뿐이라 같은 거래소의 USD·USDT 시장은 key로 갈리지 않는다(리뷰 반영, 남은 위험).
- member·TTL·score는 바꾸지 않는다.
- quote는 이미 호출 경로에 있다(`TickerAggregateAdapter`의 `quote.currency.code`, `MarketTick.quote`). `apps/batch`·`domain` 시그니처는 바뀌지 않는다.

**기존 key 이행.** 옛 key(`ticker:{unit}:{exchange}:{symbol}`)는 새 코드가 읽지도 쓰지도 않고 TTL(seconds 5분, minutes 25시간, hours 31일)로 사라진다. 배포 순간 새 key는 비어 있으므로:

- 배포 시각이 속한 분의 ticker minute 집계는 배포 뒤 초 데이터만으로, 그 시간의 hour 집계는 배포 뒤 minute만으로, 그 날의 day 집계는 배포 뒤 hour만으로 만들어진다(각 1건, `ticker_minute`/`ticker_hour`/`ticker_day` DB row).
- 운영 조회 경로에서 이 테이블을 읽는 곳은 `TickerAggregationQueryRepository.findLatestMinute`(API 티커 cache miss fallback, 최신 1건의 close)뿐이다. hour·day row는 운영에서 읽는 곳이 없다.

선택지:

- **(a) 공백 수용 (권장)** — 수동 단계 없이 배포한다. 위 3건의 부분 집계를 받아들인다. runbook에 그 사실과 근거를 적는다.
- **(b) 배포 때 RENAME** — batch를 멈춘 뒤 옛 minutes·hours key를 새 이름으로 `RENAME`하고(거래소→quote: bithumb·upbit→krw, binance→usd) 새 batch를 띄운다. runbook에 명령을 적는다. 자동 배포 스크립트(`deploy-local.sh`)는 이 단계를 모르므로 사람이 끼어들어야 한다.

코드 안 dual-read는 하지 않는다. 이 이슈가 지우는 종류의 cutover 분기를 새로 만드는 것이고, 영향(읽는 곳 없는 집계 row 3건)에 비해 비용이 크다.

**부분 집계 row의 실제 영향.** `ticker_minute`를 읽는 유일한 경로(`findLatestMinute`)는 최신 row의 `close`만 쓴다. 부분 minute의 `close`도 그 분의 마지막 초 가격이라 값이 맞다. high·low·open·avg·count가 틀린 row는 읽는 곳이 없다. 그래서 복구 절차를 두지 않는다. 초 데이터는 5분 TTL이라 사후 재집계도 할 수 없다.

**배포·롤백 순서.** 로컬 운영 batch는 인스턴스 하나이고, 배포 스크립트는 옛 batch를 내린 뒤 새 batch를 띄운다(롤링 없음). 그래서 옛 writer와 새 writer가 동시에 다른 key를 쓰는 구간이 없다. 롤백은 옛 batch를 다시 띄우는 것이다. 옛 key는 TTL 안이면 남아 있고(배포 이후 구간은 비어 있음), 롤백 시점의 minute·hour·day에 같은 부분 집계 1건이 한 번 더 생긴다. 새 key는 TTL로 사라진다. 롤백 뒤 옛 batch가 그 시점 bucket을 같은 `(exchange, symbol, bucket)` row에 다시 upsert해도, 집계는 `[bucket 시작, 끝)` 안의 초 데이터만 쓰므로 `close`는 그 분 마지막 초 가격이라 맞고, 초 데이터가 하나도 없는 bucket은 row를 쓰지 않는다. 그래서 API fallback이 읽는 최신 `close`는 롤백으로 틀어지지 않는다. runbook에 이 순서와 영향을 적는다.

**codex 스펙 리뷰 처리.** ISSUE-1(DB quote 한계) 수용 — 위 "보장하지 않는 것" 절. ISSUE-2 일부 수용(배포·롤백 순서, 부분 row 영향 기록), 나머지 반박 유지 — 이행 방식 확정은 계약 승인에서 사용자가 하고, 옛·새 writer 혼재 테스트와 롤백 시 DB bucket 복구 절차는 위 근거(단일 인스턴스 정지→기동, `close` 정확성)로 두지 않는다. codex는 REBUT 라운드에서 MAINTAINED였고 Claude가 최종 결정했다.

**이 결정이 보장하지 않는 것 — DB 집계 테이블의 quote.** `ticker_minute`·`ticker_hour`·`ticker_day`의 unique key는 `(exchange, symbol, bucket)`이고 `currency`가 빠져 있다(V6). 같은 거래소·심볼에서 quote 두 개를 수집하면 DB row는 서로 덮어쓴다. 지금은 거래소마다 quote가 하나라(Bithumb·Upbit KRW, Binance USD — USDT를 USD로 정규화) 충돌이 없다. 이 이슈의 결정은 Redis 시계열 key 범위이고, DB unique key 변경은 migration이 필요한 별개 작업이라 하지 않는다. 별도 이슈로 제안한다(완료 보고에 기록). 최신 ticker hash(`ticker:{exchange}:{symbol}`)도 key에 quote가 없지만 payload에 currency가 있고 `TickerReadAdapter`가 요청 quote와 다르면 miss로 처리하므로(이슈의 두 번째 안과 같은 방식) 이 이슈에서 바꾸지 않는다.

### D2. `TimeSeriesCacheSupport.add`를 Lua 한 번으로 원자화한다

이슈 코멘트(#214 후속)의 판단 요청에 대한 결정. 현재 `add`는 `ZREMRANGEBYSCORE score score` → `ZADD` → `EXPIRE` → retention `ZREMRANGEBYSCORE`를 따로 보낸다. job lease가 만료돼 두 writer가 겹치면 같은 score에 member 2개가 남을 수 있다(같은 관측 시각 1표본 규칙 위반 → 집계 count·avg 오염).

- 네 명령을 Lua 스크립트 하나(`DefaultRedisScript`, `EVALSHA`)로 보낸다. 인자: key, score(epoch ms 정수 문자열), member, ttl ms, retention cutoff(epoch ms). Redis는 스크립트를 원자적으로 실행하므로 같은 key·score 동시 쓰기의 결과는 마지막 실행 member 하나다.
- 시그니처 `add(key, value, timestamp, ttl, retentionPeriod)`는 그대로 둔다.
- ticker seconds 쓰기(`TickerCacheService.saveToSecondsWithScore`)는 지금 이 지원 객체를 우회해 같은 score 제거 없이 `ZADD`한다. 이것도 `timeSeriesCache.add`로 보낸다. 그러면 ticker·premium seconds·aggregation 쓰기가 한 경로로 모인다.

MULTI/EXEC 대신 Lua를 고른 이유: Spring `StringRedisTemplate`의 MULTI는 `SessionCallback`과 connection 고정이 필요하고, 쓰기 4개를 한 번의 왕복으로 보내는 점은 같다. Lua 쪽이 코드가 짧고 실제 Redis 테스트로 원자성을 직접 확인하기 쉽다.

### D3. after-commit 경로는 삭제한다

이슈가 "삭제 또는 `ObservedNotificationDeliveryPort.kt:109`와 하나의 executor로 합치기, 둘 중 하나"를 맡겼다. **삭제**를 고른다.

- 운영에서 `saveAfterCommit`를 부르는 곳이 0이고, 캐시 writer는 모두 트랜잭션 밖(수집·job 경로)에서 `save`를 부른다.
- 합치기는 `infrastructure/batch/.../notification/**`(W2-3 #220 소유)를 고쳐야 한다. 병렬 PR 충돌 지점이다.
- 그래서 이슈 테스트 항목 "`AfterCommitCacheExecutorTest`를 실제 rollback 검증으로"는 대상 클래스와 함께 사라진다. 지금 실제 rollback을 검증하던 `PremiumCacheTransactionIntegrationTest`도 대상 메서드가 없어져 삭제한다.

### D4. aggregation cache hit여도 DB 조회는 유지하고, 이유를 주석으로 남긴다

`JpaPremiumRepositoryAdapter.findAggregationByPair`는 cache hit에도 DB를 조회해 병합한다(DB가 같은 시각 bucket의 정본). 이슈는 "cache가 범위를 덮으면 DB를 건너뛰고, 아니면 이유를 주석으로" 중 하나를 요구한다. **유지 + 주석**을 고른다.

- "덮는다"를 판정할 근거가 payload에 없다. 비어 있는 bucket이 eviction 때문인지, batch 정지로 원래 없는 것인지, 진행 중인 마지막 bucket이라 아직 없는 것인지 구별할 수 없다. 화면 요청 대부분은 현재 시각까지라 마지막 bucket이 늘 비어 있어 "연속 coverage" 규칙을 만들어도 DB 생략은 거의 일어나지 않는다.
- 생략하면 같은 시각 bucket에서 DB를 정본으로 삼는 규칙(백필·재집계가 DB를 고친 경우)이 깨진다.
- 조회 범위는 interval별 상한이 있어 DB 비용이 작다.

기존 주석을 이 세 근거로 바꿔 적는다. 동작은 바꾸지 않는다.

### D5. key 형식 정의를 `RedisKeyGenerator` 한 곳으로 모은다

`AggregationTimeUnit.keyFor`(premium legacy `premium:{unit}:{symbol}`)와 `TickerAggregationTimeUnit.keyFor`가 형식 문자열을 따로 갖는다. 형식은 `RedisKeyGenerator`의 `premiumLegacyAggregationKey(unit, symbol)`, `tickerTimeSeriesKey(unit, exchange, symbol, quote)`로 옮기고, enum의 `keyFor`는 이 함수에 위임만 한다(enum은 단위와 TTL을 소유). enum `keyFor`를 남기는 이유: apps/batch 통합 테스트 2개(`OwnerMarketAlertIntegrationTest`, `OwnerAlertDiscordLayoutIntegrationTest`)가 legacy key 정리에 쓴다. 위임만 남기면 호출부를 바꾸지 않는다.

### D6. 손으로 쓴 변환을 기존 변환 메서드로 바꾼다

- `JpaPremiumRepositoryAdapter.findLatestSnapshotByPair` → `cached.toDomain()`
- `JpaTickerRepositoryAdapter.findLatestSnapshotByExchangeAndSymbol` cache hit → `cached.toDomain()`
- `JdbcExchangeRateRepositoryAdapter` cache hit(`:22`) → `cached.toDomain()`. DB fallback(`:36`)은 기존 변환 메서드가 없어 `ExchangeRateQueryRepository.ExchangeRateSnapshot.toDomain()`을 추가한다(`source`는 지금처럼 domain 기본값).
- `TickerCacheService.get`, `PremiumCacheService.get`의 같은 종류 수작업 변환도 정리한다(`cache/**` 소유).

## 4. 테스트

- **실제 Redis ZSet 의미 검증**: `infrastructure/common` 통합 테스트에 `TimeSeriesCacheSupportIntegrationTest`를 추가한다(실제 Redis Testcontainers). 같은 score 교체, `[from,to)` 경계(to 미포함), retention cutoff 삭제, TTL 설정, 같은 key·score 동시 쓰기 뒤 member 1개를 단언한다. W1-d의 `PremiumSecondsCacheIntegrationTest`(apps/batch)는 premium 서비스 경유 검증이라 지원 객체의 계약 자체는 덮지 않는다.
- **mock 테스트 정리**: `TimeSeriesCacheSupportTest`(mock 호출 검증)는 Lua 호출 하나로 바뀌므로 범위 검증(`require(from<to)`, `nextDown`)만 남긴다.
- **MySQL 6개 테스트 공용 컨테이너 전환**: `OwnerAlertDiscordLayoutStoreIntegrationTest`, `V23`·`V24`·`V25`·`V26`·`V28` migration 통합 테스트가 자기 `MySQLContainer`를 띄운다. `SharedMySqlContainer.database(...)`로 바꾼다(튜닝은 공용 컨테이너가 이미 적용).
- **legacy seed 제거**: `PremiumAggregationE2ETest.seedSecondsData`의 4-segment member를 5-segment로, `PremiumSecondsCacheIntegrationTest`의 "legacy and epoch members mixed" 테스트를 "4-segment member는 corrupt"로 바꾼다.
- **ticker key**: `TickerAggregationE2ETest`의 key 문자열을 새 형식으로 바꾼다.
- **Redisson 제거 확인**: api·batch 통합 테스트 Spring context에 `org.redisson` 클래스가 classpath에 없고 Redisson bean이 없음을 단언한다. 사용자의 상시 api·batch 프로세스는 재기동하지 않으므로 "기동 로그에 Redisson 초기화 없음"은 통합 테스트 context 기동 로그와 classpath 부재로 증명한다.

## 5. 범위 밖 파일을 고치는 이유

이슈 "건드리지 않을 파일"은 `apps/batch/**`, `domain/**`다. 다만 "시그니처 삭제 때문에 바뀌는 호출부는 최소로만 고친다"를 따라 아래만 고친다. 모두 테스트 소스다.

| 파일 | 이유 |
|---|---|
| `apps/batch/src/integrationTest/.../config/BatchTestConfig.kt` | Redisson bean 2개 삭제(이슈 명시) |
| `apps/batch/src/integrationTest/.../repository/{Premium,Ticker}AggregationRepositoryTest.kt`, `scheduler/{Premium,Ticker}AggregationE2ETest.kt` | `findLatest*` 이동, legacy seed 제거(이슈·지시 명시), ticker key 문자열 |
| `apps/batch/src/integrationTest/.../repository/ActiveSubscriptionReadRepositoryTest.kt` | `findActiveBySymbol` 삭제 |
| `apps/batch/src/integrationTest/.../cache/PremiumSecondsCacheIntegrationTest.kt` | 4-segment 혼재 테스트 교체 |
| `apps/batch/src/integrationTest/.../support/AggregationRowQueries.kt` (신규) | `findLatest*` SQL의 새 자리 |
| `infrastructure/common/src/test/.../CommonInfrastructureAutoConfigurationTest.kt` | `RedissonClient` mock 삭제 |
| root `build.gradle.kts`, `gradle.properties`, 6개 `gradle.lockfile` | Redisson 의존성 삭제 |
| `README.md`, `AGENTS.md`, `.ai/architecture/ARCHITECTURE_DESIGN.md`, `docs/runbooks/configuration-profiles.md` | Redisson 언급 정리(문서 최신화 단계) |

W2-3(#220)이 `scheduler/*E2ETest.kt` 이름을 바꿀 수 있다. 이 PR은 그 파일의 seed·key 몇 줄만 고치므로 git rename 감지로 합쳐질 가능성이 높지만, 충돌이 나면 먼저 머지된 쪽 기준으로 다시 맞춘다.

## 6. runbook

`docs/runbooks/redis-contract.md`를 코드와 1:1로 맞춘다: ticker 시계열 key 3행(quote 포함), premium seconds 절의 4-segment 호환·삭제 예정 문장 → "5 segment만 읽는다", legacy cutover 표에서 `premium:seconds:{symbol}` 행 삭제, legacy hit 계수 규칙(한 읽기 한 결과), ticker key 이행(D1 결정 결과와 배포·롤백 순서, 부분 집계 row 영향), Redisson 언급 0. key·TTL 표와 코드 정의의 일치는 계약 테스트(`PremiumRedisContractTest`, `infrastructure/batch` test)에 ticker 시계열 key 행을 추가해 고정한다.
