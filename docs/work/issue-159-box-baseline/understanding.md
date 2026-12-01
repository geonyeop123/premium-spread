# #159 30일 김프 박스 기준선 매일 계산·저장 — 이해문서

- 이슈: #159 (상위 #156, 선행 #157) · 브랜치 `feat/issue-159-box-baseline` · 베이스 `dev`
- 관련 문서: [design.md](design.md) · [dod.md](dod.md) · [plan.md](plan.md)

## 1. TL;DR

- 매일 KST 00:05 이후 직전 30일 분봉 김프 close로 박스 기준선(P30·P50·P80, 최고·최저, 표본 수, 입력 구간)을 계산해 `premium_box_baseline`(V32)에 날짜·쌍마다 1행 저장한다.
- 23:59 분봉이 없거나 표본이 80% 미만이면 저장하지 않고 1분 뒤에 다시 시도한다. 01:00까지 못 만들면 BOX_UNAVAILABLE을 1건(채널당 1행) 보내고, 그날 끝까지 재시도를 계속한다.
- 이번 PR은 저장까지만 한다. 박스를 읽어 진입·정리 신호를 판정하는 작업은 2-B(#161)다.

## 2. 왜

- **배경:** 운영자 알람을 "수동 BTC 30일 박스 3배" 전략 기준으로 재구성한다(#156). 진입 기준(P30)과 정리 기준(P80)이 매일 바뀌므로, 그날 쓸 기준선을 한 번 계산해 DB에 정본으로 남겨야 2-B·2-C가 같은 값을 읽는다.
- **문제 1 — 자정 경합:** 분 집계 cron이 `0 * * * * *`라 00:00에 바로 계산하면 23:59 분봉 없이 저장될 수 있다. 같은 날 멱등이면 그 결함이 하루 내내 복구되지 않는다.
- **문제 2 — 사후 대조:** 분석(numpy)과 운영 값을 대조할 수 있어야 한다. 그래서 입력 구간과 백분위 정의를 행에 남긴다.
- **제약:**
  - MarketPair 정체성을 보존한다.
  - migration은 append-only다(번호 V32 예약).
  - 앱 main은 infrastructure를 import하지 않는다.
  - 기존 `OwnerAlertKind` 행은 #157이 소유하므로 이번에는 새 행만 추가한다.

## 3. 무엇을 바꿨나

| 모듈 | 파일 | 내용 |
|---|---|---|
| domain | `ownermarket/PremiumBox*.kt` | `PremiumBox`·`BoxLevel` 모델(불변식), `PremiumBoxSettings`(검증), `PremiumBoxCalculator`(window·percentile·compute → `BoxOutcome`), 포트 `PremiumBoxStore`, 알림 본문 `PremiumBoxAlertContent` |
| domain | `owneralert/OwnerAlertRouting.kt` | `BOX_UNAVAILABLE(email=false, OPS·SOUND)` 행 추가 |
| domain | `job/JobPorts.kt` | `JobId.PREMIUM_BOX_BASELINE` |
| infrastructure:common | `V32__create_premium_box_baseline.sql`, `JdbcPremiumBoxStore.kt` | 테이블(유일키 pair+date, CHECK 4종)과 adapter(`INSERT` → 유일키 위반만 false) |
| apps:batch | `PremiumBoxBaselineJob.kt`, `PremiumBoxBaselineScheduler.kt`, `OwnerMarketBox{Properties,Configuration}.kt`, `BatchJobProperties`·`JobConfig`·`BatchSchedulingProperties`, `application.yml` | 매분 30초 cron, 시각 게이트, 설정 `owner-alert.market.box.*` |
| 테스트 | `PremiumBoxCalculatorTest` 등 domain unit, `JdbcPremiumBoxStoreIntegrationTest`, `PremiumBoxBaselineJobTest`, `OwnerMarketBoxPropertiesTest`, `PremiumBoxBaselineIntegrationTest`, `batch-schema.sql` | DoD AC1~AC9 |
| 문서 | `docs/runbooks/owner-market-alert.md`, `account-pnl-alert.md`, `.ai/PROJECT_STATUS.md`, `.ai/architecture/ARCHITECTURE_DESIGN.md` | 운영 절차, 키·env, V32 배포 |

## 4. 설계

```mermaid
flowchart TD
    T[매분 30초 tick] --> A{now < D 00:05 KST?}
    A -- 예 --> S1[Skipped before-compute-at]
    A -- 아니오 --> B{그날 행 있음?}
    B -- 예 --> OK[Success]
    B -- 아니오 --> C{23:59 분봉 1행 존재?}
    C -- 아니오 --> NR[LastMinuteMissing]
    C -- 예 --> R[30일 분봉 전체 조회 후 compute]
    R --> E{표본 ≥ ceil 기대×0.8?}
    E -- 아니오 --> NR2[InsufficientEvidence]
    E -- 예 --> SV[saveIfAbsent → Success]
    NR --> DL{now ≥ D 01:00?}
    NR2 --> DL
    DL -- 예 --> AL[BOX_UNAVAILABLE enqueue<br/>eventKey box-unavailable.pair.D]
    DL -- 아니오 --> SK[Skipped box-not-ready]
    AL --> SK
```

- 입력 구간은 `[D−30일 00:00, D 00:00)` KST이다. 백분위는 numpy `linear` 방식(`h=(n−1)p` 보간)이고 scale 6 HALF_UP으로 반올림한다.
- BOX_UNAVAILABLE이 1건으로 유지되는 것은 outbox의 `(event_key, channel)` 유일키 덕분이다. 같은 키를 매분 넣어도 무시된다. 신호 상태 행은 쓰지 않는다.

## 5. 결정과 버린 대안

| 결정 | 버린 대안 | 이유 |
|---|---|---|
| 매분 cron + Job 안에서 Clock으로 시각 게이트 | 00:05 단발 cron | 1분 재시도와 마감 판단을 테스트에서 Clock으로 재현할 수 있다 |
| 마감 뒤에도 그날 끝까지 재시도(사용자 결정 Q1) | 01:00에 그날 시도 종료 | 23:59 분봉이 늦게 들어와도 그날 판정을 살린다. 표본 부족일 때 매분 30일을 다시 조회하는 비용은 감수한다 |
| 23:59 1행을 먼저 조회한 뒤 전체 조회 | 매번 30일 전체 조회 | 자정 대기 중에는 조회 비용이 1행뿐이다 |
| 저장 컬럼을 `entry/mid/exit_percentile`과 `_value` 짝으로 둠 | `p30/p50/p80` 컬럼 | 설정을 바꿔도 컬럼 이름이 거짓이 되지 않는다 |
| 평범한 `INSERT` + `DuplicateKeyException` → false | `INSERT IGNORE` | IGNORE는 CHECK 위반까지 경고로 삼킨다 |
| 근거 비율을 설정값으로 정확 계산(`actual ≥ ceil(expected×ratio)`) | `MarketEvidence.sufficient`(0.8 고정) 재사용 | D17이 min-evidence를 설정 키로 정했다 |
| 그날 행이 있으면 `Success` | `Skipped("already-computed")` | Skipped는 연속 실패 카운트를 지우지 않는다. 하루 1회 성공 뒤 드문 일시 실패가 쌓이면 JOB_CONSECUTIVE_FAILURES가 잘못 울린다(최종 리뷰) |
| 박스 zone을 `Asia/Seoul`로 고정 | `aggregation.zone` 주입 | KST 업무일 구간은 업무 규칙이다. 설정이 UTC면 기준선 날짜가 밀린다(codex 리뷰) |
| 미준비는 `Skipped`, 예외만 `Failure` | 미준비도 Failure | 자정 대기는 정상 상태라 연속 실패 알림 대상이 아니다 |

## 6. 동작 확인 방법

```bash
./gradlew :domain:test --tests io.premiumspread.domain.ownermarket.PremiumBoxCalculatorTest --offline   # AC1·AC2
./gradlew :infrastructure:common:integrationTest --tests '*JdbcPremiumBoxStoreIntegrationTest' --offline  # AC7
./gradlew :apps:batch:integrationTest --tests '*PremiumBoxBaselineIntegrationTest' --offline              # AC3~AC5
./gradlew :apps:batch:test --tests '*OwnerMarketBoxPropertiesTest' --offline                              # AC8
./gradlew test architectureTest :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon
```

운영에서 확인하는 SQL은 runbook `owner-market-alert.md`의 "30일 김프 박스 기준선" 절에 있다.

## 7. 후속·리스크·함정

- **메일 대체 규칙:** 구현 중에는 #157 전이라 Discord 불가 시 메일로 대체되는 공통 규칙이 남아 있어 codex 지적을 보류했다. #157(#165)이 dev 에 먼저 머지돼 rebase 했고, 이제 BOX_UNAVAILABLE 은 명시적 `email=true` override 가 없으면 메일로 가지 않는다(`OwnerAlertRoutingTest` 에 단정 추가). `OwnerAlertRouting.kt` 충돌은 행 추가만 남겨 해소했다.
- **표본 부족이 계속되는 경우:** 매분 30일 조회(약 4.3만 행)를 반복한다. Job 실행 제한 40s를 넘기면 Failure가 쌓여 JOB_CONSECUTIVE_FAILURES가 울릴 수 있다. 근거 기준(0.8)을 낮추지 말고 데이터가 쌓이기를 기다린다(runbook에 기재).
- **운영 `premium_minute` 30일 연속성은 확인하지 않았다.** 부족하면 배포 직후 BOX_UNAVAILABLE이 매일 울린다.
- **병렬 브랜치 충돌 예상:**
  - `batch-schema.sql`: #158, #160과 겹친다.
  - runbook과 `.ai/PROJECT_STATUS.md`의 Flyway 표(V30·V31과 V32 행): #157, #158, #160과 겹친다.
  - 머지 순서: #158·#157 은 이미 dev 에 머지됨. #160(V31) → #159(V32).
- **lint:** ktlint·detekt는 로컬 jar가 없어 CI 결과로만 확인한다.
