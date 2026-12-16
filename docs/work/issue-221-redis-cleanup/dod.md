---
feature: cache·redis 정리 — 쓰지 않는 Redisson·락·Redis key·reader 제거, 옛 포맷 분기와 metadata 합성 정리
slug: issue-221-redis-cleanup
status: FROZEN
frozen_at: 2026-12-16 (Orca 코디네이터 승인 msg_1c1b1a17c44f — D1 (a) 공백 수용. 조건: PR 본문에 배포 직후 부분 집계 minute·hour·day row와 옛 key TTL 소멸 시점 기록, #220 소유 파일 미수정(필요 시 먼저 알림), ticker unique key currency 결함은 PR '남은 위험'에 파일:라인 근거로 기록)
verdict_commit: 9515a8e1 (코드 기준. 이후 커밋은 문서·run.json 만)
source: https://github.com/geonyeop123/premium-spread/issues/221
---

## 범위

**포함**

- Redisson 의존성·설정·`DistributedLockManager`·env 문서 삭제(design §1)
- 운영 사용 0인 Redis key·TTL·reader·writer·repository 메서드 삭제(design §1 표)
- premium seconds legacy key 읽기·4-segment member 분기, ticker seconds `{price}` 단독 member 분기 삭제
- v2 premium payload metadata 합성 금지, `PremiumCacheReader` 중복 version 검사 삭제, legacy hit 이중 계수 수정
- ticker 시계열 key에 quote 추가(D1), key 형식 정의를 `RedisKeyGenerator`로 단일화(D5)
- `TimeSeriesCacheSupport.add` Lua 원자화(D2)와 ticker seconds 쓰기 경로 통일
- after-commit 경로 삭제(D3), aggregation DB 병합 유지 근거 주석(D4), 손 변환 → 기존 변환 메서드(D6)
- 실제 Redis ZSet 통합 테스트 추가, MySQL 자체 컨테이너 테스트 6개 공용 컨테이너 전환, legacy seed 제거
- `docs/runbooks/redis-contract.md`·`configuration-profiles.md`와 Redisson을 언급한 정본 문서 동기화

**제외** *(명시적으로 하지 않는 것 — scope creep 차단선)*

- premium current·aggregation·summary legacy cutover 읽기 삭제(runbook cutover 절차 유지)
- `PremiumCacheOperations`의 symbol 오버로드, payload 포맷(minutes·hours·days·summary) 변경
- `apps/batch/**`·`domain/**` 프로덕션 코드, `infrastructure/batch`의 `cache/**` 밖(예: `ObservedNotificationDeliveryPort`), `architecture-tests/**`
- 운영 Redis의 옛 ticker key 정리(D1 결정에 따름), 사용자 상시 api·batch 재기동
- ticker 집계 DB 테이블 unique key에 currency 추가(migration 필요 — 별도 이슈로 제안)
- 옛·새 batch 동시 실행 시나리오 테스트(배포가 단일 인스턴스 정지→기동이라 그 구간이 없다, design D1)

## 기존 gate 조사

| 찾아본 것 | 있었나 | 쓸 수 있나 |
|---|---|---|
| architecture test | 있음 — root `architectureTest`(모듈 의존·import·bytecode, `org.redisson` 금지 목록 포함) | 회귀 방어선(R1). Redisson 의존성 부재 자체는 재지 않는다 |
| lint 규칙 | 있음 — ktlint·detekt(`.github/workflows/quality-gate.yml`) | 회귀 방어선(R2) |
| custom gradle task | 있음 — `:infrastructure:common:integrationTest`(MySQL·Redis Testcontainers), `:apps:batch:integrationTest`, `:apps:api:integrationTest`, `verifyMigrations`, `docs/check-documentation.sh` | AC 수단으로 쓴다. 실제 Redis로 `TimeSeriesCacheSupport` 자체를 재는 테스트는 없어 새로 만든다 |
| runbook↔코드 계약 테스트 | 있음 — `PremiumRedisContractTest`(premium seconds 행), `PremiumCacheTtlContractTest`, `FxCacheTtlContractTest` | `PremiumRedisContractTest`를 확장해 ticker key·삭제 key·Redisson 부재를 고정한다 |
| CI job | 있음 — `quality-gate.yml` | PR에서 같은 gate가 다시 돈다 |

## 수용기준

| # | 수용기준 (관찰 가능) | 근거 | 출처 | 티어 | 검증 수단 | 검증 명령 | 통과 조건 |
|---|---|---|---|---|---|---|---|
| AC1 | `:apps:api`·`:apps:batch` runtimeClasspath에 `org.redisson` artifact가 없고, `RedisFoundationAutoConfiguration`으로 띄운 context에 `org.redisson.api.RedissonClient` 클래스가 classpath에 없으며 `DistributedLockManager` bean이 없다 | 이슈 "삭제" Redisson, 완료 기준 3 | `요구` | T1 | `신규테스트` `io.premiumspread.redis.RedisFoundationAutoConfigurationTest`(갱신) + 의존성 조회 | `./gradlew :modules:redis:test --tests '*RedisFoundationAutoConfigurationTest' --offline --no-daemon` 그리고 `./gradlew :apps:api:dependencies :apps:batch:dependencies --configuration runtimeClasspath --offline --no-daemon \| grep -ci redisson` | 앞 명령 exit 0, 뒤 명령 출력 `0` |
| AC2 | AC10 전체 실행에서 api·batch 통합 테스트 Spring context 기동 로그(JUnit XML `system-out`)에 `redisson`(대소문자 무시)이 한 줄도 없다 | 이슈 완료 기준 3 "기동 로그에 Redisson 초기화가 없다". 사용자 상시 프로세스는 재기동하지 않으므로 테스트 context 기동 로그로 증명 | `요구` | T1 | `기존` 통합 테스트 결과 XML | `grep -rli redisson apps/api/build/test-results/integrationTest apps/batch/build/test-results/integrationTest \| wc -l` | 출력 `0` |
| AC3 | design §1 삭제 목록이 코드에서 사라진다: `RedisKeyGenerator`에 `tickerSecondsKey`·`premiumSecondsKey`·`premiumMinutesKey`·`premiumHoursKey`·`premiumDaysKey`·`lockFxKey`·`lockPremiumKey`·`batchHealthKey`가 없고, `RedisTtl`에 `Lock`이 없고, `PremiumCacheReader`에 `getBtc`·`exists`·`get(String)`이, `TickerCacheReader`에 `getBithumbBtc`·`getBinanceBtc`·`exists`가, `FxCacheReader`에 `getUsdKrw*`·`exists`가, `FxCacheService`에 `getUsdKrw*`가, `TickerCacheService`에 `saveAll`·`saveToSeconds`가, 3개 `*CacheWriter`에 `saveAfterCommit`가, `PremiumAggregationRepository`·`TickerAggregationRepository`에 `findLatestMinute/Hour/Day`가, `ActiveSubscriptionReadRepository`에 `findActiveBySymbol`이 없고, `CommonCacheMarker`·`AfterCommitCacheExecutor`·`DistributedLockManager`·`RedissonConfig` 클래스가 로드되지 않는다 | 이슈 "삭제" | `요구` | T1 | `신규테스트` `io.premiumspread.infrastructure.batch.cache.RedisCleanupContractTest`(리플렉션) | `./gradlew :infrastructure:batch:test --tests '*RedisCleanupContractTest' --offline --no-daemon` | exit 0 |
| AC4 | premium seconds: v2 key가 비면 legacy key(`premium:seconds:{symbol}`)를 읽지 않고 `premium_seconds` MISS를 정확히 1번 기록한다. 실제 Redis v2 key에 4-segment member가 범위 안에 하나라도 있으면 `getSecondsDataFull`이 빈 목록을 내고 CORRUPT를 기록한다 | 이슈 "옛 포맷 분기", #214 후속 | `요구` | T1 | `신규테스트` `PremiumCacheOperationsBranchTest`(갱신) + `io.premiumspread.cache.PremiumSecondsCacheIntegrationTest`(4-segment 테스트로 교체) | `./gradlew :infrastructure:batch:test --tests '*PremiumCacheOperationsBranchTest' --offline --no-daemon` 그리고 `./gradlew :apps:batch:integrationTest --tests 'io.premiumspread.cache.PremiumSecondsCacheIntegrationTest' --offline --no-daemon` | 둘 다 exit 0 |
| AC5 | ticker seconds: member가 `{epochMs}:{price}`가 아니면(`{price}` 단독, epoch 비정수, epoch≠score, price 비숫자) 범위 전체를 corrupt로 보고 빈 결과·CORRUPT 기록. 같은 score로 두 번 쓰면 member가 1개다 | 이슈 "옛 포맷 분기"(`{price}` 단독), D2 쓰기 경로 통일 | `요구` | T1 | `신규테스트` `TickerCacheServiceBranchTest`(갱신) | `./gradlew :infrastructure:batch:test --tests '*TickerCacheServiceBranchTest' --offline --no-daemon` | exit 0 |
| AC6 | premium current: `schema_version=2` payload에 `korea_exchange`·`foreign_exchange`·`fx_source`·`fx_observed_at` 중 하나라도 없으면 `get(pair)`가 null이고 `premium` CORRUPT를 1번 기록한다. unversioned legacy key payload는 default pair·`FX_PROVIDER`로 읽히고 LEGACY_HIT만 1번 기록한다(MISS 없음). legacy key도 없으면 MISS만 1번이다. aggregation·summary legacy 읽기도 같은 "한 읽기 한 결과" 규칙을 따른다 | 이슈 "정합" metadata 합성 금지, 이중 계수 수정 | `요구` | T1 | `신규테스트` `PremiumCacheCutoverTest`·`PremiumAggregationCacheReaderTest`(infra:common)·`PremiumCacheOperationsBranchTest`(summary) 갱신 | `./gradlew :infrastructure:common:test --tests '*PremiumCacheCutoverTest' --tests '*PremiumAggregationCacheReaderTest' --offline --no-daemon` 그리고 AC4 의 첫 명령 | 모두 exit 0 |
| AC7 | ticker 시계열 key가 `ticker:{seconds\|minutes\|hours}:{exchange}:{symbol}:{quote}`(소문자)다: 실제 Redis에서 Bithumb KRW 집계 뒤 `ticker:minutes:bithumb:btc:krw`에 member가 있고 quote 없는 `ticker:minutes:bithumb:btc`는 없다. 같은 거래소·심볼에서 quote가 다른 Redis key의 데이터는 다른 quote 조회에 섞이지 않는다. 보장 범위는 Redis 시계열이다 — DB 집계 테이블의 quote 없는 unique key는 범위 밖(design D1) | 이슈 "정합" quote 포함, D1 | `요구` | T1 | `신규테스트` `TickerCacheServiceBranchTest`(quote 분리) + `io.premiumspread.scheduler.TickerAggregationE2ETest`(key 갱신) | AC5 명령 그리고 `./gradlew :apps:batch:integrationTest --tests 'io.premiumspread.scheduler.TickerAggregationE2ETest' --offline --no-daemon` | 둘 다 exit 0 |
| AC8 | 실제 Redis에서 `TimeSeriesCacheSupport`: (a) 같은 score 재쓰기는 member 1개로 교체, (b) `rangeByTime(from,to)`는 score==to를 빼고 score==from을 포함, (c) retention cutoff 이전 member 삭제, (d) key TTL이 지정값 이하·0 초과, (e) 같은 key·score로 16개 스레드가 서로 다른 member를 동시에 `add`하면 끝난 뒤 그 score의 member가 정확히 1개 | 이슈 "테스트"(실제 Redis ZSet), 이슈 코멘트(원자성), D2 | `요구` | T1 | `신규테스트` `io.premiumspread.infrastructure.common.cache.TimeSeriesCacheSupportIntegrationTest` | `./gradlew :infrastructure:common:integrationTest --tests '*TimeSeriesCacheSupportIntegrationTest' --offline --no-daemon` | exit 0 |
| AC9 | `docs/runbooks/redis-contract.md`가 코드와 일치한다: ticker 시계열 3행의 key가 `TickerAggregationTimeUnit.keyFor(..)`로 만든 key의 자리표시자 형태와 같고, 삭제한 key(`premium:seconds:{symbol}`, `lock:fx`, `lock:premium`, `batch:health`)와 `Redisson`·`REDIS_POOL_SIZE` 문자열이 runbook에 없고, premium seconds 절에 4-segment 호환 문장이 없다. key·TTL·payload 표 전 행을 코드 정의와 한 줄씩 대조한 결과를 증거 로그에 남긴다 | 이슈 완료 기준 2, 아키텍처 규칙 "Redis key/TTL/payload 변경은 runbook 동시 변경" | `요구` | T1 | `신규테스트` `PremiumRedisContractTest`(확장) + 수동 대조 기록 | `./gradlew :infrastructure:batch:test --tests '*PremiumRedisContractTest' --offline --no-daemon` | exit 0, 증거 로그에 표 대조 기록 |
| AC10 | 이슈 검증 명령이 통과한다 | 이슈 완료 기준 1 | `요구` | T1 | `기존` gradle task 조합(단일 Gradle 호출) | `./gradlew test architectureTest :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest :apps:api:integrationTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon` | exit 0 |
| AC11 | 구조 정리가 반영된다: (a) `JpaPremiumRepositoryAdapter`·`JpaTickerRepositoryAdapter`·`JdbcExchangeRateRepositoryAdapter`가 cache hit에서 snapshot 생성자를 직접 호출하지 않고 `toDomain()`을 쓴다, (b) `findAggregationByPair`의 DB 병합 주석이 D4의 세 근거(coverage 판정 불가·DB 정본·범위 상한)를 적는다, (c) `infrastructure/common/src/integrationTest`에 `MySQLContainer(` 직접 생성이 `SharedMySqlContainer` 정의 밖에 없다 | 이슈 "정합"(변환·DB 재조회), "테스트"(MySQL 6개) | `요구` | T2 | `정적검사` grep | `grep -nE 'PremiumSnapshot\(\|TickerSnapshot\(\|ExchangeRateSnapshot\(' <세 adapter 파일>` 그리고 `grep -rln 'MySQLContainer(' infrastructure/common/src/integrationTest \| grep -v SharedMySqlContainer` | (a) cache hit 분기에 생성자 호출 0, (b) 리뷰에서 주석 확인, (c) 출력 없음. 동작은 AC10 이 덮는다 |

**기준 개수**: 11개

**분할하지 않는 이유**: 이슈 #221 한 건이 사용자가 정한 단일 정리 단위다. 삭제·정합 항목이 같은 파일(`RedisKeyGenerator`, `PremiumCacheReader`, `PremiumCacheOperations`, `TickerCacheService`, runbook)에 겹쳐서 나누면 같은 wave의 병렬 PR끼리 충돌한다. #210이 이 범위를 W2-4 하나로 묶었다.

**티어 강등 사유**: AC11 — 손 변환 교체와 주석은 관찰 가능한 동작 변화가 없는 구조 변경이다. 동작 보존은 기존 adapter 테스트와 AC10 이 덮고, 변경 자체는 grep 과 리뷰로 확인한다.

## 회귀 방어선

| # | 지켜야 할 동작 | 검증 명령 |
|---|---|---|
| R1 | 모듈 경계·import 규칙(`org.redisson` 금지 포함) | `./gradlew architectureTest --offline --no-daemon` (AC10 에 포함) |
| R2 | ktlint·detekt | `.github/workflows/quality-gate.yml` 의 ktlint·detekt 명령 |
| R3 | premium·ticker 집계 E2E(새 포맷 seed)와 premium current·aggregation cache→DB fallback | `:apps:batch:integrationTest`·`:apps:api:integrationTest` (AC10 에 포함) |
| R4 | 정본 문서 검사 | `bash docs/check-documentation.sh` |
| R5 | `ProductionRedisSettingsValidator`(prd Redis host·password 검증)와 `redis.yml` 프로필 | `./gradlew :modules:redis:test --tests '*RedisRuntimePropertiesTest' --offline --no-daemon` |

## 증거 로그

> 구현 중 append only. 지우거나 고쳐 쓰지 말 것.

### 2026-12-16 AC9 runbook ↔ 코드 표 대조 (a44118f3 기준)

| runbook 행 | 코드 정의 | 일치 |
|---|---|---|
| `ticker:{exchange}:{symbol}` 5초 | `RedisKeyGenerator.tickerKey`, `RedisTtl.TICKER`=5s | O |
| `fx:{base}:{quote}` 40분 | `fxKey`, `RedisTtl.FX`=40m | O |
| `premium:{korea}:{foreign}:{symbol}` 15초 | `premiumV2Key`, `RedisTtl.PREMIUM`=15s | O |
| `ticker:seconds:{exchange}:{symbol}:{quote}` 5분 `{epochMs}:{price}` | `tickerTimeSeriesKey`, `TickerAggregationTimeUnit.SECONDS.ttl`=`SECONDS_DATA` 5m, `parseTickerSeconds` 2 segment | O |
| `ticker:minutes:…:{quote}` 25시간 / `ticker:hours:…:{quote}` 31일 | `MINUTES_DATA` 25h / `HOURS_DATA` 31d | O |
| `premium:{korea}:{foreign}:{symbol}:seconds` 5분 5 segment | `premiumV2SecondsKey`, `SECONDS_DATA`, `PremiumSecondsCacheOperationsImpl` 5 segment 만 | O |
| premium `:minutes` 25시간 / `:hours` 31일 / `:days` 366일 | `premiumV2AggregationKey`, `AggregationTimeUnit` ttl, `DAYS_DATA`=366d | O |
| summary `1m` 10초 / `10m` 30초 / `1h` 1분 / `1d` 5분 | `premiumV2SummaryKey`, `RedisTtl.Summary` | O |
| legacy `premium:{symbol}`, `premium:{minutes,hours,days}:{symbol}`, `summary:{interval}:{symbol}` | `premiumKey`, `premiumLegacyAggregationKey`(reader `toTimeUnit` 은 1m·1h·1d 만 — seconds legacy 읽기 없음), `summaryKey` | O |
| `batch:last_run:{job}` 5분 | `batchLastRunKey`, `RedisTtl.BATCH_HEALTH`=5m | O |

부재 문자열(`Redisson`, `REDIS_POOL_SIZE`, `lock:fx`, `lock:premium`, `batch:health`, `premium:seconds:{symbol}`, `4 segment`): `PremiumRedisContractTest` 5/5 통과(`./gradlew :infrastructure:batch:test --tests '*PremiumRedisContractTest' --offline --no-daemon` exit 0). `bash docs/check-documentation.sh` → `documentation check passed (20 files, 15 required paths)`.

### 2026-12-16 R2 ktlint·detekt (quality-gate.yml 명령 그대로)

- 첫 실행: ktlint 1건(`PremiumCacheReader.kt:86` blank-line-between-when-conditions), detekt 1건(`parseTickerSeconds` ReturnCount 7>4) → 9515a8e1 에서 수정.
- 재실행: ktlint exit 0, detekt exit 0(code smells 0).

### 2026-12-16 AC10 전체 스위트 (9515a8e1 + 미커밋 문서만)

- 명령: `./gradlew test architectureTest :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest :apps:api:integrationTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon`
- 결과: exit 0, `BUILD SUCCESSFUL in 2m 38s`. `:modules:redis:test` 만 UP-TO-DATE(같은 입력으로 직전 통과), 나머지 task 실행.
- `build/test-results/*/*.xml` 합계: **2625 tests, failures 0, errors 0, skipped 0**.
  - apps/api integrationTest 154 · test 177 / apps/batch integrationTest 152 · test 516 / architectureTest 36 / domain test 888
  - infrastructure/api test 37 / infrastructure/batch test 314 / infrastructure/common integrationTest 220 · test 64
  - modules/jpa 7 / modules/redis 18 / supports/email 12 · logging 9 · monitoring 21

### 2026-12-16 AC별 실측

| AC | 확인 | 결과 |
|---|---|---|
| AC1 | `:apps:api`·`:apps:batch` `runtimeClasspath` dependencies 에서 `redisson` | 0건·0건. `RedisFoundationAutoConfigurationTest` 4/0 |
| AC2 | apps/api·apps/batch integrationTest XML system-out/err 에서 `redisson` | 0건 |
| AC3 | `RedisCleanupContractTest` / main src 에서 제거 심볼 grep | 5/0 / 0건 |
| AC4 | `PremiumCacheOperationsBranchTest` · `PremiumSecondsCacheIntegrationTest` | 20/0 · 3/0 |
| AC5 | `TickerCacheServiceBranchTest` | 13/0 |
| AC6 | `PremiumCacheCutoverTest` · `PremiumAggregationCacheReaderTest` | 11/0 · 6/0 |
| AC7 | `TickerAggregationE2ETest` aggregateMinute · aggregateHour · aggregateDay | 5/0 · 2/0 · 1/0 |
| AC8 | `TimeSeriesCacheSupportIntegrationTest` | 5/0 |
| AC9 | `PremiumRedisContractTest` + 표 대조(위) | 5/0 |
| AC11a | 세 adapter 의 snapshot 생성자 grep | cache hit 분기는 모두 `cached.toDomain()`(Premium:44, Ticker:40, ExchangeRate:22). 남은 `TickerSnapshot(`(Ticker:48·72)은 집계·ticker 테이블 fallback 분기 |
| AC11b | `JpaPremiumRepositoryAdapter` 주석 | :80 coverage 판정 불가 · :82 DB 정본 · :83 범위 상한 |
| AC11c | `MySQLContainer(` 직접 생성 grep | 출력 없음 |

### 2026-12-16 리뷰

- codex 표준(review-mxprelr6-pzifal): "No actionable regressions."
- codex 집중(review-mxprhjps-0omly8): 1건(retention cutoff 를 app Clock 으로 계산) → REBUT(dev 도 `clock.instant()` 후 별도 왕복, retention ≥ 5분, `[from,to)` 조회, 고정 Clock 결정성) → codex ACCEPTED, approve.
- Claude 새 컨텍스트 리뷰: Critical 0 · Major 0 · Minor 2(정본 문서 Redisson 언급 잔존, design 예시 usdt) → 둘 다 수정.

### Gate 2 판정: **PASS** — AC1~AC11 전부 실측 충족, R2·R4 통과, R3 은 AC10 에 포함.

### 2026-12-16 PR #236 · dev 병합 · CI

- PR https://github.com/geonyeop123/premium-spread/pull/236 생성 직후 dev(#232·#233·#234 머지분)와 `modules/redis/gradle.lockfile` 충돌 → `--theirs` 뒤 `./gradlew :modules:redis:dependencies --write-locks --offline` 로 재생성(redisson 계열 제거 + #222 의 testcontainers 테스트 의존 제거를 함께 반영). 병합 커밋 85398237.
- 병합 후 로컬: `./gradlew test architectureTest compileIntegrationTestKotlin --parallel --continue --offline --no-daemon` → unit 2066/0, integrationTest 컴파일 성공. architectureTest 1건 실패는 `PrivateAccountReadOnlyArchitectureTest` 가 `infrastructure/api` 디렉터리를 순회하는 동안 병렬 테스트 JVM 의 임시 `.attach_pid*` 파일이 사라진 경합(`NoSuchFileException`). 단독 재실행 `./gradlew architectureTest --offline --no-daemon` → 46/0.
- CI(run 49765884995, 85398237): Compile+architecture · Unit+coverage · API integration · Batch integration · Common integration · ktlint+detekt · Dependency+security scan · Docker image(api·batch·web) 전부 pass.
