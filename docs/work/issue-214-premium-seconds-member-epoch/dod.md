---
feature: premium seconds member에 관측 epoch 추가 · premium history ZSet 제거
slug: issue-214-premium-seconds-member-epoch
status: FROZEN
frozen_at: 2026-12-16 (Orca 코디네이터 승인 msg_da338e567ae1 — 조건: runbook DEL 대상은 실제 key 이름, minutes 포맷·집계 Job 불변)
verdict_commit:
source: https://github.com/geonyeop123/premium-spread/issues/214
---

## 범위

**포함**

- premium seconds ZSet member에 관측 epoch ms 추가(`{epochMs}:rate:koreaPrice:foreignPrice:fxRate`)
- reader가 옛 형식(4 segment)과 새 형식(5 segment)을 모두 읽음, 옛 형식 분기 삭제 시점 주석·runbook 기록
- premium history ZSet 쓰기·읽기 제거(Job 호출, port, service, writer, reader, key·TTL 정의, 테스트)
- `docs/runbooks/redis-contract.md` seconds·history 항목 갱신

**제외** *(명시적으로 하지 않는 것 — scope creep 차단선)*

- minutes·hours·days 포맷과 집계 Job(W1-e) 변경
- 그 밖의 미사용 Redis key·reader 메서드·Redisson(W2-4), `PremiumWritePort`(W2-1)
- ticker seconds 변경, `TimeSeriesCacheSupport` 동작 변경
- 운영 Redis에 남은 history key 수동 삭제

## 기존 gate 조사

| 찾아본 것 | 있었나 | 쓸 수 있나 |
|---|---|---|
| architecture test | 있음 — root `architectureTest` (모듈 의존·import·bytecode 경계) | 회귀 방어선(R1)으로 쓴다. 이번 기준 자체를 재지는 않는다 |
| lint 규칙 | 있음 — ktlint·detekt (`.github/workflows/quality-gate.yml`, `ci/bootstrap-quality-tools.sh`) | 회귀 방어선(R2) |
| custom gradle/npm task | 있음 — `:apps:batch:integrationTest`(Redis·MySQL Testcontainers, `BatchIntegrationTestBase`), `:infrastructure:common:integrationTest`, `harnessCheck`, `docs/check-documentation.sh` | integrationTest 를 AC1~AC3·AC5 수단으로 쓴다. runbook↔코드 일치 검사는 `PremiumCacheTtlContractTest`(premium current TTL 한 줄)뿐이라 seconds·history 는 새 테스트가 필요하다 |
| CI job | 있음 — `quality-gate.yml`(test·architectureTest·integrationTest·harness·문서 검사) | PR 에서 같은 gate 가 다시 돈다 |

## 수용기준

| # | 수용기준 (관찰 가능) | 근거 | 출처 | 티어 | 검증 수단 | 검증 명령 | 통과 조건 |
|---|---|---|---|---|---|---|---|
| AC1 | 실제 Redis에서 같은 pair로 관측 X(t0), Y(t1), X(t2)를 `PremiumCacheService.saveSecond`로 저장하면 seconds ZSet에 3건이 남고, `aggregateSecondsData(pair, t0, t2+1s)`가 open=X, close=X, count=3, avg=(2X+Y)/3(scale 4, HALF_UP)을 낸다 | 이슈 완료 기준 1·2 | `요구` | T1 | `신규테스트` `io.premiumspread.cache.PremiumSecondsCacheIntegrationTest` (같은 값 재관측 테스트) | `./gradlew :apps:batch:integrationTest --tests 'io.premiumspread.cache.PremiumSecondsCacheIntegrationTest' --offline --no-daemon` | exit 0 |
| AC2 | 실제 Redis seconds key `premium:bithumb:binance:btc:seconds`에 옛 형식 member(`rate:korea:foreign:fx`)와 새 형식 member가 섞여 있으면 `getSecondsDataFull`이 둘 다 score 순서로 rate·fxRate를 복원해 반환하고 corrupt를 기록하지 않는다 | 이슈 완료 기준 3, 롤링 구간 | `요구` | T1 | `신규테스트` 같은 클래스 (옛·새 형식 혼재 테스트) | AC1 과 같음 | exit 0 |
| AC3 | 실제 Redis에서 같은 `observedAt`으로 rate가 다른 snapshot A, B를 차례로 저장하면 seconds는 1건이고 그 rate는 B이며, 그 구간 `aggregateSecondsData`가 open=close=B, count=1을 낸다 | 관측 시각당 1표본·마지막 쓰기 우선(D2). 갱신 없는 ticker로 Job이 다시 돌 때 count가 부풀면 분봉이 틀린다 | `리뷰` | T1 | `신규테스트` 같은 클래스 (같은 관측 시각 재저장 테스트) | AC1 과 같음 | exit 0 |
| AC4 | 범위 안에 다음 중 하나라도 있으면 `getSecondsDataFull`이 빈 목록을 내고 `premium_seconds` CORRUPT를 기록하며 HIT를 기록하지 않는다: (a) 5 segment인데 첫 segment가 정수가 아님, (b) 5 segment인데 epoch가 score와 다름, (c) 5 segment인데 rate·koreaPrice·foreignPrice·fxRate 중 하나가 숫자가 아님, (d) segment 수가 4·5가 아님, (e) score 없음 | runbook "corrupt row가 하나라도 있으면 부분 결과를 반환하지 않는다"를 새 형식에도 적용(D3) | `리뷰` | T1 | `신규테스트` `io.premiumspread.infrastructure.batch.cache.PremiumCacheOperationsBranchTest` (새 형식 corrupt 테스트) | `./gradlew :infrastructure:batch:test --tests 'io.premiumspread.infrastructure.batch.cache.PremiumCacheOperationsBranchTest' --offline --no-daemon` | exit 0 |
| AC5 | `PremiumRealtimeJob`을 실제 Redis로 한 번 돌리면 seconds member가 5 segment이고 첫 segment가 그 member의 score(epoch ms)와 같으며, `premium:bithumb:binance:btc:history` key가 존재하지 않는다 | 이슈 "정해진 것" — 새 member 형식, history 쓰기 제거 | `요구` | T1 | `신규테스트` `io.premiumspread.interfaces.scheduling.PremiumSchedulerE2ETest` (seconds·history 테스트 갱신) | `./gradlew :apps:batch:integrationTest --tests 'io.premiumspread.interfaces.scheduling.PremiumSchedulerE2ETest' --offline --no-daemon` | exit 0 |
| AC6 | history 정의가 코드에서 사라진다: `RedisKeyGenerator`에 이름에 `History`가 든 메서드가 없고, `RedisTtl`에 `PREMIUM_HISTORY`가 없고, `PremiumRealtimeWritePort`·`PremiumCacheWriter`에 `saveHistory`로 시작하는 메서드가 없고, `PremiumCacheReader`에 `findAllArchived`·`getBtcHistory`가 없다 | 이슈 "정해진 것" — history 쓰기 제거와 reader·key·TTL 삭제 | `요구` | T1 | `신규테스트` `io.premiumspread.infrastructure.batch.cache.PremiumRedisContractTest` | `./gradlew :infrastructure:batch:test --tests 'io.premiumspread.infrastructure.batch.cache.PremiumRedisContractTest' --offline --no-daemon` | exit 0 |
| AC7 | `docs/runbooks/redis-contract.md`의 seconds 행 member가 `{epochMs}:rate:koreaPrice:foreignPrice:fxRate`이고, `:history`를 담은 key 줄이 없으며, 옛 형식 분기 삭제 시점 문장과 롤백 절차 문장(실제 key `premium:bithumb:binance:btc:seconds` `DEL` 후 옛 batch 기동)이 있다. 같은 테스트가 `saveToSeconds`가 쓴 member를 문서 형식의 segment 수(5)와 대조한다 | 이슈 완료 기준 "runbook의 seconds payload 표와 history 항목이 코드와 일치" | `요구` | T1 | `신규테스트` `PremiumRedisContractTest` (runbook 대조 테스트) | AC6 과 같음 | exit 0 |
| AC8 | 이슈 검증 명령이 통과한다 | 이슈 완료 기준 | `요구` | T1 | `기존` gradle task 조합(단일 Gradle 호출) | `./gradlew test architectureTest :infrastructure:common:integrationTest :apps:batch:integrationTest --offline --no-daemon` | exit 0 |

**기준 개수**: 8개

**분할하지 않는 이유**: (8개 이하 — 해당 없음)

**티어 강등 사유**: 없음 (전부 T1)

## 회귀 방어선

| # | 지켜야 할 동작 | 검증 명령 |
|---|---|---|
| R1 | 모듈 경계·import 규칙 | `./gradlew architectureTest --offline --no-daemon` (AC8 에 포함) |
| R2 | ktlint·detekt | `.github/workflows/quality-gate.yml` 의 ktlint·detekt 명령 |
| R3 | 기존 seconds 집계 E2E(옛 형식으로 seed)가 그대로 통과 — 옛 형식 읽기 회귀 방어 | `./gradlew :apps:batch:integrationTest --tests 'io.premiumspread.scheduler.PremiumAggregationE2ETest' --offline --no-daemon` (AC8 에 포함) |
| R4 | `PremiumRealtimeJob` 단위 테스트(current·second 저장, 임계치 평가 순서) | `./gradlew :apps:batch:test --tests '*PremiumRealtimeJobTest' --offline --no-daemon` |

## 증거 로그

> 구현 중 append only. 지우거나 고쳐 쓰지 말 것.

### T1 — seconds member epoch (2026-12-16)

- RED `./gradlew :apps:batch:integrationTest --tests 'io.premiumspread.cache.PremiumSecondsCacheIntegrationTest'` → 3건 중 2건 실패.
  - AC1 `same rate observed again at a later time ...`: `Expecting actual: [00:00:01Z, 00:00:02Z] to contain exactly [00:00:00Z, 00:00:01Z, 00:00:02Z]` — X 재관측이 t0 member를 t2로 옮겨 t0가 사라짐(버그 재현).
  - AC2 `legacy and epoch members mixed ...`: `Expecting actual: []` — 옛 reader가 5 segment member를 corrupt로 보고 범위 전체를 버림.
  - AC3 `second snapshot with the same observed time replaces the first`: 기준선 PASS. 현재 동작(같은 score 삭제 후 ZADD)을 보존하는 기준이라 구현 전에도 통과한다. 구현 뒤에도 통과해야 한다.
- RED `./gradlew :infrastructure:batch:test --tests '*PremiumCacheOperationsBranchTest'` → 18건 중 2건 실패.
  - `seconds save writes pair aware key payload timestamp and ttl`: 기대 member `1784073600000:1.25:100:90:1400`, 실제는 epoch 없는 4 segment.
  - `seconds epoch member is parsed with score timestamp and records hit`: `Expecting actual: []`.
  - AC4 `seconds corrupt epoch members are rejected atomically and never record hit`: 구현 전 PASS(옛 reader는 5 segment를 전부 corrupt로 봄). 대신 구현 뒤 변이 검사로 이 테스트가 결함을 잡는지 확인했다: epoch==score 검사를 `toLongOrNull() != null`로 약화 → `[epoch differs from score] Expecting empty but was: [SecondsEntry(...)...]`로 실패, 원복.
- GREEN `PremiumSecondsCacheIntegrationTest` 3/3 PASS (exit 0), `PremiumCacheOperationsBranchTest` 18/18 PASS (exit 0).
- E2E `./gradlew :apps:batch:integrationTest --tests 'io.premiumspread.interfaces.scheduling.PremiumSchedulerE2ETest'` exit 0 (seconds member 5 segment·`parts[0]==score` 단언으로 갱신 후).
- 모듈 `./gradlew :infrastructure:batch:test` exit 0 — 300건, 실패 0.

### T2 — premium history 제거 (2026-12-16)

- RED `./gradlew :infrastructure:batch:test --tests '*PremiumRedisContractTest'` → 2건 중 2건 실패.
  - `history key and ttl definitions are gone`: `RedisKeyGenerator` 메서드 목록에 `premiumHistoryKey`·`premiumV2HistoryKey`가 있어 실패.
  - `history write and read methods are gone`: `Expecting no elements of [saveHistory, saveCurrent, saveSecond] ... "saveHistory"`.
- RED `./gradlew :apps:batch:integrationTest --tests 'io.premiumspread.interfaces.scheduling.PremiumSchedulerE2ETest'` → 4건 중 1건 실패.
  - `실행 후 premium 히스토리 ZSet은 만들어지지 않는다`: `Expecting value to be false but was true` — Job이 아직 `premium:bithumb:binance:btc:history`를 씀.
- 구현: `PremiumRealtimeWritePort.saveHistory`·Job 호출·`PremiumCacheService.saveHistory`·`PremiumCacheWriter.saveHistory*`(쓰이지 않게 된 `TimeSeriesCacheSupport` 의존 포함)·`PremiumCacheReader` history 읽기 전부·`RedisKeyGenerator` history key 2개·`RedisTtl.PREMIUM_HISTORY` 삭제. history 전용 기존 테스트(`PremiumRealtimeJobTest` history 실패 격리, `PremiumCacheCutoverTest` history 2건, `RedisKeyGeneratorTest` history 단언)는 대상 코드와 함께 삭제.
- GREEN `PremiumRedisContractTest` 2/2 PASS, `PremiumSchedulerE2ETest` 4/4 PASS, `PremiumCacheTransactionIntegrationTest` 2/2 PASS (exit 0).
- 모듈 `./gradlew :domain:test :modules:redis:test :infrastructure:common:test :infrastructure:batch:test :apps:batch:test --parallel --continue` exit 0 — domain 884·redis 18·common 62·infra batch 302·apps batch 507건, 실패 0.

### T3 — runbook 갱신 (2026-12-16)

- RED `./gradlew :infrastructure:batch:test --tests '*PremiumRedisContractTest'` → 3건 중 1건 실패.
  - `runbook documents the seconds member written by the code and drops history`: `expected: "{epochMs}:rate:koreaPrice:foreignPrice:fxRate" but was: "rate:koreaPrice:foreignPrice:fxRate"`.
- 구현: `docs/runbooks/redis-contract.md` seconds 행 member를 새 형식으로, history 행과 legacy `premium:{symbol}:history` 줄 삭제, `### Premium seconds member (#214)` 절 추가(같은 score 마지막 값, 두 형식 읽기·corrupt 조건, 옛 분기 삭제 시점, 롤백 절차 `DEL premium:bithumb:binance:btc:seconds` 후 옛 batch 기동, history 제거 사유).
- GREEN 같은 명령 3/3 PASS (exit 0). `bash docs/check-documentation.sh` exit 0 — `documentation check passed (20 files, 15 required paths)`.

### 리뷰 수정 (2026-12-16)

- codex 표준 리뷰 0건.
- codex 집중 리뷰 2건:
  - [medium] 소수 score 통과 → ACCEPT.
    - RED: `PremiumCacheOperationsBranchTest`에 `fractional score` 케이스를 추가하고 실행 → `[fractional score] Expecting empty but was: [SecondsEntry(...)]`.
    - 수정: `parseSeconds`가 epoch를 잘린 timestamp가 아니라 원래 `entry.score`와 비교한다. 이 케이스는 AC4 (b) "epoch가 score와 다름"에 속하므로 기준 변경은 없다.
    - GREEN: `:infrastructure:batch:test` 303건, 실패 0. 2라운드에서 codex가 VERIFIED로 확인했다.
  - [high] `TimeSeriesCacheSupport.add`의 ZREMRANGEBYSCORE→ZADD 비원자성 → REBUT 뒤에도 codex가 MAINTAINED. 보류했다.
    - 근거: 이번 변경 전부터 있던 경쟁이고 이번 변경으로 커지지 않는다. `modules:redis` 공용 코드라 범위에서 제외했다.
    - 코디네이터가 보류를 승인했고, #221에 댓글로 남겼다: https://github.com/geonyeop123/premium-spread/issues/221#issuecomment-7760210526
- Claude 새 컨텍스트 리뷰 6건:
  - 정본 문서 2줄(`.ai/rules/batch.md:51`, `ARCHITECTURE_DESIGN.md:82`): 코디네이터 승인을 받아 수정했다.
  - 소수 score: codex 지적과 같아 함께 수정했다.
  - `PremiumSchedulerE2ETest` 줄 끝: dev의 CRLF로 되돌려 diff를 실제 변경분(+9/−14)만 남겼다.
  - 보류 2건: `PremiumAggregationE2ETest` seed를 새 형식으로 바꾸는 것과 옛 분기 삭제를 추적하는 것. 둘 다 옛 분기를 지우는 후속 작업(#221 범위)에서 한다.
- ktlint(`java -jar .ci-tools/ktlint.jar '**/src/**/*.kt' '!**/build/**'`) exit 0. detekt(quality-gate.yml 명령 그대로) exit 0.

### 최종 전체 실행 (2026-12-16, origin/dev 78bb967f 위로 rebase 뒤)

- `./gradlew test architectureTest :infrastructure:common:integrationTest :apps:batch:integrationTest --offline --no-daemon` → `BUILD SUCCESSFUL in 7m 17s`, exit 0. 실행한 코드 트리는 `f713110b`이고, 그 뒤 커밋은 `.md` 파일만 바꿨다.
  - test: apps/api 177, apps/batch 516, domain 888, infrastructure/api 37, infrastructure/batch 303, infrastructure/common 62, modules/jpa 7, modules/redis 18, supports 42건. 실패 0.
  - architectureTest 36건, 실패 0.
  - integrationTest: infrastructure/common 217건, apps/batch 151건. 실패 0.
- 기준별 결과:
  - AC1~AC3 `PremiumSecondsCacheIntegrationTest` 3/3:
    - `same rate observed again at a later time keeps every second and minute bar counts it`
    - `legacy and epoch members mixed in one key are both read in score order`
    - `second snapshot with the same observed time replaces the first`
  - AC4 `PremiumCacheOperationsBranchTest` 18/18 (`seconds corrupt epoch members are rejected atomically and never record hit` 포함)
  - AC5 `PremiumSchedulerE2ETest$CalculatePremium` 4/4 (`실행 후 프리미엄 초당 ZSet에 데이터가 저장된다`, `실행 후 premium 히스토리 ZSet은 만들어지지 않는다` 포함)
  - AC6·AC7 `PremiumRedisContractTest` 3/3
  - R1 architectureTest 36/36, R3 `PremiumAggregationE2ETest` 9/9, R4 `PremiumRealtimeJobTest` 3/3
  - R2 ktlint·detekt exit 0

## 사람 확인 (T4)

해당 없음 (T4 기준 없음).

## 변경 요청

| 대상 | 변경 전 | 변경 후 | 사유 | 승인 |
|---|---|---|---|---|
| AC5 검증 수단·명령의 FQN | `io.premiumspread.scheduler.PremiumSchedulerE2ETest` | `io.premiumspread.interfaces.scheduling.PremiumSchedulerE2ETest` | 파일은 `scheduler/` 디렉터리에 있지만 package 선언이 `io.premiumspread.interfaces.scheduling`이다. 옛 FQN으로는 `--tests` 필터가 테스트를 찾지 못한다. 기준 문장·통과 조건은 그대로다 | 식별자 정정(의미 불변) — 코디네이터에 task-update로 통보 |

## 최종 판정

```
DoD VERDICT: issue-214-premium-seconds-member-epoch @ f713110b (코드 트리; 이후 커밋은 .md 만 변경)
  수용기준 표:     8개  (T1 8 · T2 0 · T3 0 · T4 0)
  T1/T2 자동:      8개 중 8개 PASS
  T3 기록 제출:    0개 중 0건
  T4 사람 확인:    0개 중 0건 완료, 0건 대기
  변경 요청:       1건
  => VERIFIED
```
