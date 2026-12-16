# 개발자 이해문서 — fix: premium seconds member에 관측 epoch ms 추가 (#214)

- PR/MR: (생성 전) · 이슈 #214
- 브랜치: fix/issue-214-premium-seconds-member-epoch ← dev
- 작성: 2026-12-16 · 문맥: warm

## 1. TL;DR

- 초 단위 김프 ZSet(`premium:{korea}:{foreign}:{symbol}:seconds`)의 member 앞에 관측 시각 epoch ms를 붙였다. 5분 안에 같은 값이 다시 관측돼도 이제 별도 표본으로 남는다.
- reader는 옛 형식(4 segment)과 새 형식(5 segment)을 모두 읽는다. 새 형식은 epoch가 score와 정확히 같아야 하고, 어긋나면 corrupt로 본다.
- 운영에서 아무도 읽지 않던 premium history ZSet은 쓰기·읽기·key·TTL을 모두 지웠다. minutes 형식과 집계 Job은 그대로다.

## 2. 왜

**문제.** seconds member가 `rate:koreaPrice:foreignPrice:fxRate`라서 관측 시각이 member에 들어 있지 않았다. Redis ZSet은 member가 같으면 새 항목을 만들지 않고 기존 member의 score만 옮긴다. 그래서 X→Y→X 순서로 값이 오면 ZSet에는 Y와 X 두 건만 남았다.

**영향.** 분봉 집계(`aggregateSecondsData`)의 open이 Y가 되고 count는 2가 된다. avg도 틀어진 채 `premium_minute`(DB)과 Redis minutes에 영구 저장됐다. 김프는 소수 4자리라 같은 값이 다시 나오는 일이 흔하다.

**목표.** 관측 하나가 seconds 1건으로 남게 한다.

**제약.**
- minutes 형식은 바꾸지 않는다. #195 자동 백필이 minutes 형식에 의존한다.
- 집계 Job은 W1-e 소관이라 손대지 않는다.
- Redis key·payload를 바꾸면 `modules:redis`와 `docs/runbooks/redis-contract.md`를 같은 PR에서 고쳐야 한다.
- 배포 직후 5분(`SECONDS_DATA` TTL) 동안은 옛 형식 member가 섞여 있으므로 reader가 두 형식을 다 읽어야 한다.

## 3. 무엇을 바꿨나

| 영역 | 파일 | 변경 |
|---|---|---|
| 쓰기 | `infrastructure/batch/.../cache/PremiumCacheOperations.kt` | `saveToSeconds`가 `{observedAt epoch ms}:rate:korea:foreign:fx`를 쓴다. score도 같은 `observedAt`이다 |
| 읽기 | 같은 파일 `parseSeconds` | segment 수로 형식을 가른다(4 = 옛 형식, 5 = 새 형식). 새 형식은 epoch(정수)를 `Double`로 바꾼 값이 원래 score와 같아야 한다. 숫자가 아니거나, segment 수가 다르거나, score가 없어도 corrupt다. corrupt가 하나라도 있으면 범위 전체를 버리고 CORRUPT metric을 남긴다 |
| history 제거 | `PremiumPorts.kt`(`saveHistory`), `PremiumRealtimeJob.kt`(호출), `PremiumCacheService.kt`, `PremiumCacheWriter.kt`(`saveHistory*`, 쓰이지 않게 된 `TimeSeriesCacheSupport` 의존), `PremiumCacheReader.kt`(`findAllArchived`·`getBtcHistory` 등 history 읽기 전부), `RedisKeyGenerator.kt`(history key 2개), `RedisTtl.kt`(`PREMIUM_HISTORY`) | 삭제 |
| 계약 문서 | `docs/runbooks/redis-contract.md` | seconds member 형식을 갱신하고 history 행을 지웠다. `### Premium seconds member (#214)` 절을 추가해 같은 score의 처리, corrupt 조건, 옛 분기 삭제 시점, 롤백 절차를 적었다 |
| 정본 문서 | `.ai/rules/batch.md`, `.ai/architecture/ARCHITECTURE_DESIGN.md` | history 서술을 지웠다 |
| 테스트 | `PremiumSecondsCacheIntegrationTest`(신규, 실제 Redis), `PremiumRedisContractTest`(신규), `PremiumCacheOperationsBranchTest`, `PremiumSchedulerE2ETest` 외 | 아래 6절 |

## 4. 설계

같은 값이 다시 관측될 때 어떻게 달라지는지:

```mermaid
sequenceDiagram
  participant J as PremiumRealtimeJob
  participant Z as seconds ZSet
  Note over J,Z: 전 (member = rate:...)
  J->>Z: t0 "1.25:..."  → {1.25@t0}
  J->>Z: t1 "1.30:..."  → {1.25@t0, 1.30@t1}
  J->>Z: t2 "1.25:..."  → 같은 member라 score만 이동 → {1.30@t1, 1.25@t2}
  Note over J,Z: 후 (member = epochMs:rate:...)
  J->>Z: t0 "t0:1.25:..." → 1건
  J->>Z: t1 "t1:1.30:..." → 2건
  J->>Z: t2 "t2:1.25:..." → 3건, open=1.25 count=3
```

reader의 형식 판정:

```mermaid
flowchart TD
  A[member, score] --> B{segment 수}
  B -- 4 --> C[옛 형식: rate·korea·foreign·fx]
  B -- 5 --> D{"parts[0] 정수이고 parts[0] == score?"}
  D -- 예 --> E[새 형식: 나머지 4개]
  D -- 아니오 --> X[corrupt → 범위 전체 버림]
  B -- 그 밖 --> X
  C --> F{4개 모두 숫자?}
  E --> F
  F -- 예 --> G[SecondsEntry: 시각은 score]
  F -- 아니오 --> X
```

## 5. 주요 결정과 버린 대안

- **관측 시각 하나당 표본 1개, 마지막 쓰기가 남는다.** 쓰기는 기존 `TimeSeriesCacheSupport.add`(같은 score 삭제 후 ZADD)를 그대로 쓴다.
  - 이유: ticker가 갱신되지 않은 채 Job이 다시 돌면 같은 `observedAt`이 또 저장된다. 이때 한 건으로 남아야 count가 부풀지 않는다.
  - 버린 대안: score를 샘플링 시각으로 바꾸는 안. 사용자가 결정한 "관측 epoch"와 어긋나고 분봉 경계의 의미도 바뀐다.
- **epoch는 score와 정확히 같아야 하고, 아니면 corrupt다.** member와 score가 서로 다른 관측을 가리키는 손상으로 본다.
  - 처음에는 `score.toLong()`(소수점 아래를 버린 값)과 비교했다. 그러면 score가 `…000.5`여도 통과했다(codex 집중 리뷰 지적).
  - 지금은 원래 score와 `Double`로 비교한다.
- **dual-write 없이 forward 호환만 둔다.** 새 reader는 두 형식을 다 읽지만, 옛 reader는 새 형식을 corrupt로 본다.
  - 롤백 절차는 runbook에 실제 key 이름으로 적었다: 새 batch 정지 → `DEL premium:bithumb:binance:btc:seconds` → 옛 batch 기동. 빠진 분봉은 #195 백필로 메운다.
  - dual-write는 key·TTL·reader 계약을 늘려 범위를 넘으므로 코디네이터 승인을 받아 제외했다.
- **history ZSet은 고치지 않고 없앴다.** 운영에서 읽는 곳이 없는데 tick마다 Redis를 왕복했다. API `/history`는 DB를 읽는다(`PremiumController.findAllArchived` → `premiumFacade.findByPeriod`).
  - Redis에 이미 있는 history key는 지우지 않는다. TTL 1시간이 지나면 사라진다.

## 6. 동작 확인 방법

```bash
# AC1~AC3: 실제 Redis(Testcontainers)에서 X·Y·X 3건 보존과 open=X·count=3, 옛·새 형식 혼재 읽기, 같은 관측 시각은 마지막 값 1건
./gradlew :apps:batch:integrationTest --tests 'io.premiumspread.cache.PremiumSecondsCacheIntegrationTest' --offline --no-daemon
# AC4: 새 형식 corrupt 9종(소수 score 포함)이면 빈 결과, CORRUPT 기록, HIT 미기록
./gradlew :infrastructure:batch:test --tests 'io.premiumspread.infrastructure.batch.cache.PremiumCacheOperationsBranchTest' --offline --no-daemon
# AC5: Job 실행 뒤 member 5 segment·첫 segment == score, history key 없음
./gradlew :apps:batch:integrationTest --tests 'io.premiumspread.interfaces.scheduling.PremiumSchedulerE2ETest' --offline --no-daemon
# AC6·AC7: history 정의 부재, runbook seconds 형식이 writer 출력과 일치, 롤백 문장 존재
./gradlew :infrastructure:batch:test --tests 'io.premiumspread.infrastructure.batch.cache.PremiumRedisContractTest' --offline --no-daemon
# AC8: 이슈 검증 명령
./gradlew test architectureTest :infrastructure:common:integrationTest :apps:batch:integrationTest --offline --no-daemon
```

`PremiumAggregationE2ETest`는 여전히 옛 형식으로 seed한다. 옛 형식 읽기의 회귀 방어선(R3)이다.

## 7. 후속·리스크·함정

- **옛 형식 분기 삭제.** 배포 뒤 `SECONDS_DATA`(5분)가 지나면 4 segment 분기를 지워도 된다(코드 주석·runbook에 적음). 지울 때 `PremiumAggregationE2ETest`의 seed도 새 형식으로 바꿔야 한다. symbol-only legacy key 읽기도 같은 `parseSeconds`를 쓰므로 함께 정리한다(#221 범위).
- **같은 score 쓰기는 원자적이지 않다(보류).** `TimeSeriesCacheSupport.add`는 ZREMRANGEBYSCORE와 ZADD를 따로 보낸다.
  - `lock:premium` lease(5초)가 만료돼 Job 두 개가 겹치면 같은 score에 member 2개가 남을 수 있다.
  - 이번 변경 전부터 있던 문제이고, 이번 변경으로 커지지 않는다. `modules:redis` 공용 코드라 동결된 DoD 범위 밖이다.
  - codex가 반박 뒤에도 이 지적을 유지했고, 코디네이터 결정으로 #221에 남겼다: https://github.com/geonyeop123/premium-spread/issues/221#issuecomment-7760210526
- **롤백 함정.** 새 batch를 옛 batch로 되돌리기 전에 seconds key를 DEL하지 않으면, 옛 reader가 5분 동안 그 구간 전체를 corrupt로 버린다. 그동안 분봉과 summary 1m·10m가 빈다.
- **집계 가중치가 한 번 치우친다.** 배포 전 분봉은 충돌 때문에 count가 작았고 배포 뒤에는 약 60이다. 배포 시점이 걸친 한 시간·하루 버킷에서는 count 가중 avg가 잠깐 치우친다. 버그 수정의 의도된 결과이고 한 번만 생긴다.
