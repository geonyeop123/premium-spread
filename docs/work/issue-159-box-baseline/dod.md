---
feature: 30일 김프 박스 기준선 매일 계산·저장과 계산 불가 알림 (2-A)
slug: issue-159-box-baseline
status: FROZEN
frozen_at: 2026-12-01
verdict_commit: ae16ba7
source: https://github.com/geonyeop123/premium-spread/issues/159 · 상위 설계 docs/work/kimp-box-alarm/design.md D7·D12·D17
---

## 범위

**포함**

- domain: `PremiumBox` 모델, 백분위·근거·선행조건 순수 계산(`PremiumBoxCalculator`), 저장 포트 `PremiumBoxStore`, 알림 본문 `PremiumBoxAlertContent`, `OwnerAlertKind.BOX_UNAVAILABLE` 행 추가
- infrastructure:common: `V32__create_premium_box_baseline.sql`, `JdbcPremiumBoxStore`
- apps:batch: `PremiumBoxBaselineJob`, `PremiumBoxBaselineScheduler`, `owner-alert.market.box.*` 설정, `JobId.PREMIUM_BOX_BASELINE` lock 설정, `batch-schema.sql`
- `docs/runbooks/owner-market-alert.md` 박스 기준선 절

**제외** *(명시적으로 하지 않는 것)*

- 박스 신호 판정·판정 보류 구현(2-B #161), 극단·일일 요약(2-C), leverage·approach-margin 등 나머지 box 설정 키
- 기존 `OwnerAlertKind` 행 수정(#157 소유)
- 운영 DB `premium_minute` 연속성 점검

## 기존 gate 조사

| 찾아본 것 | 있었나 | 쓸 수 있나 |
|---|---|---|
| architecture test | 있음 — root `architectureTest`(모듈 의존·import·bytecode 경계) | 예 — 새 Job 이 infrastructure 타입을 import 하지 않는지 회귀로 사용 |
| lint 규칙 | 있음 — ktlint·detekt 는 CI `quality-gate.yml` 5단계에서만 실행(`.ci-tools/*.jar`, Gradle task 아님) | 회귀로만 사용. 로컬 jar 가 있으면 실행, 없으면 CI 결과가 증거 |
| custom gradle task | 있음 — `:infrastructure:common:verifyMigrations`(버전 유일성·파괴적 SQL), `verifyTestIsolationPolicy`, `harnessCheck` | `verifyMigrations` 를 V32 검증에 사용. 하네스는 건드리지 않음 |
| CI job | 있음 — `.github/workflows/quality-gate.yml` (test·integrationTest·문서 검사) | 회귀로 사용. coverage 는 CI artifact 가 증거 |

## 수용기준

| # | 수용기준 (관찰 가능) | 근거 | 출처 | 티어 | 검증 수단 | 검증 명령 | 통과 조건 |
|---|---|---|---|---|---|---|---|
| AC1 | 고정 표본(n=1, 홀수, 짝수, 비정렬 입력)과 p∈{0, 0.3, 0.5, 0.8, 1} 에서 `PremiumBoxCalculator.percentile` 이 numpy `percentile(..., method="linear")` 손계산·사전 계산 값과 scale 6 에서 같은 값을 낸다 | 분석 결과와 대조 가능해야 함 | `요구` | T1 | `신규테스트` `io.premiumspread.domain.ownermarket.PremiumBoxCalculatorTest` | `./gradlew :domain:test --tests io.premiumspread.domain.ownermarket.PremiumBoxCalculatorTest --offline` | exit 0 |
| AC2 | 기대 표본 43,200(30일×1440) 에 대해 34,559(79.99%) 이면 `InsufficientEvidence`, 34,560(80%) 이면 `Computed` 를 낸다. 마지막 분(D 00:00−1분) 행이 없으면 표본 수와 무관하게 `LastMinuteMissing` 을 낸다 | D7 근거·선행조건 | `요구` | T1 | `신규테스트` `io.premiumspread.domain.ownermarket.PremiumBoxCalculatorTest` (AC1 과 같은 클래스, 다른 메서드) | AC1 과 같은 명령 | exit 0 |
| AC3 | 23:59 분봉 없이 KST 00:05 회차를 돌리면 `premium_box_baseline` 행이 0개이고, 그 분봉을 넣은 뒤 00:06 회차를 돌리면 행이 1개가 된다. 01:00 이후(01:10) 회차에 23:59 분봉이 생겨도 그 회차에 행이 1개가 된다(마감 뒤 재시도, 설계 Q1) | 자정 경합 재현 | `요구` | T1 | `신규테스트` `io.premiumspread.application.job.PremiumBoxBaselineIntegrationTest` | `./gradlew :apps:batch:integrationTest --tests io.premiumspread.application.job.PremiumBoxBaselineIntegrationTest --offline` | exit 0 |
| AC4 | 저장된 행의 window_from = (D−30일) 00:00 KST, window_to = D 00:00 KST 이고, 같은 날 다시 돌리면 행 수 1·computed_at·값이 그대로다 | D7 입력 구간·멱등 | `요구` | T1 | `신규테스트` `io.premiumspread.application.job.PremiumBoxBaselineIntegrationTest` | AC3 과 같은 명령 | exit 0 |
| AC5 | 그날 행 없이 01:00 이후 회차를 2번 돌리면 outbox 에 `box-unavailable.{pair}.{D}` 알림이 켜진 채널당 정확히 1행이고, 00:59 회차에서는 0행이다. 표본 79% 인 경우도 같은 결과다 | D7 마감 알림 | `요구` | T1 | `신규테스트` `io.premiumspread.application.job.PremiumBoxBaselineIntegrationTest` | AC3 과 같은 명령 | exit 0 |
| AC6 | `OwnerAlertKind.BOX_UNAVAILABLE.defaultRoute` 가 email=false · Discord OPS · SOUND 이고 `fromKey("box-unavailable")` 가 그 종류를 돌려준다 | D12 기본 경로. Discord 불가 시 메일 대체 규칙은 #157 소유(codex 스펙 #1) | `상위` | T1 | `신규테스트` `io.premiumspread.domain.owneralert.OwnerAlertRoutingTest` (기존 클래스에 메서드 추가) | `./gradlew :domain:test --tests io.premiumspread.domain.owneralert.OwnerAlertRoutingTest --offline` | exit 0 |
| AC7 | `JdbcPremiumBoxStore.saveIfAbsent` 를 같은 (pair, date) 로 두 번 부르면 두 번째가 false 이고 행 값이 첫 번째 그대로다. 두 스레드가 동시에 부르면 true 1개·false 1개·행 1개다. 다른 MarketPair 로 `find` 하면 null 이다. low > entry_value 인 행과 entry_percentile ≥ mid_percentile 인 행은 DB CHECK 로 거부된다 | 다중 인스턴스 동시 저장·MarketPair 보존·DB 불변식 | `리뷰` | T1 | `신규테스트` `io.premiumspread.infrastructure.common.persistence.jdbc.ownermarket.JdbcPremiumBoxStoreIntegrationTest` | `./gradlew :infrastructure:common:integrationTest --tests io.premiumspread.infrastructure.common.persistence.jdbc.ownermarket.JdbcPremiumBoxStoreIntegrationTest --offline` | exit 0 |
| AC8 | `owner-alert.market.box` 에 entry ≥ mid, min-evidence = 0 또는 > 1, compute-deadline ≤ compute-at 중 하나라도 있으면 batch context 기동이 실패하고, 값이 없으면 D17 기본값으로 바인딩된다 | 잘못된 설정이 조용히 매일 BOX_UNAVAILABLE 을 내는 것을 막음 | `추론` | T1 | `신규테스트` `io.premiumspread.config.OwnerMarketBoxPropertiesTest` | `./gradlew :apps:batch:test --tests io.premiumspread.config.OwnerMarketBoxPropertiesTest --offline` | exit 0 |
| AC9 | V32 가 빈 DB 와 이전 버전 DB 에 적용되고 버전 유일성·파괴적 SQL gate 를 통과한다 | append-only migration | `상위` | T1 | `기존` `:infrastructure:common:verifyMigrations` | `./gradlew :infrastructure:common:verifyMigrations --offline` | exit 0 |

**기준 개수**: 9개

**분할하지 않는 이유**: AC1·AC2 는 같은 계산기, AC3~AC5 는 같은 Job 의 서로 다른 시각 분기라 나누면 같은 클래스를 두 MR 이 동시에 만진다. AC6~AC9 는 각각 저장·라우팅·설정·migration 경계의 독립 단정이고 하나라도 빠지면 Job 이 그 경계에서 조용히 틀린다. 이슈 자체가 이미 상위 설계에서 7개 child 로 분할된 결과물이다.

**티어 강등 사유**: 없음 (전부 T1)

## 회귀 방어선

| # | 지켜야 할 동작 | 검증 명령 |
|---|---|---|
| R1 | 이슈 수용 기준의 전체 gate | `./gradlew test architectureTest :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon` |
| R2 | 정본 문서 검사(runbook 변경) | `bash docs/check-documentation.sh` |

## 증거 로그

> 구현 중 append only. 지우거나 고쳐 쓰지 말 것. 신규 테스트 클래스는 아직 없으므로 RED 는 각 태스크의 테스트 작성 직후 기록한다.

### Task 1 (2026-12-01, 구현 커밋 03bccb7)

| AC | 단계 | 명령 | 결과 발췌 |
|---|---|---|---|
| AC6 | RED (테스트만, 구현 없음) | `./gradlew :domain:test --offline` | `:domain:compileTestKotlin FAILED` — `OwnerAlertRoutingTest.kt:8:58 Unresolved reference 'BOX_UNAVAILABLE'` (종류 부재) |
| AC1 | RED (시그니처 stub: percentile=0, compute=LastMinuteMissing) | `./gradlew :domain:test --offline --continue` | `PremiumBoxCalculatorTest > percentile matches numpy linear for fixed samples() FAILED` — `Expecting actual: ["0", "0", "0", "0", "0"] to contain exactly ["2.123400", …]`; `unsorted minutes give numpy linear box values() FAILED` — `LastMinuteMissing cannot be cast to Computed` |
| AC2 | RED (같은 stub) | 같은 명령 | `insufficient at 34559 of 43200 and computed at 34560() FAILED` — `expected: InsufficientEvidence(actual=34559, expected=43200) but was: LastMinuteMissing`. 합계 `725 tests completed, 15 failed` |
| AC1·AC2 | GREEN | `./gradlew :domain:test --offline` | `BUILD SUCCESSFUL` — `PremiumBoxCalculatorTest tests="8" failures="0" errors="0"` (numpy 사전 계산 리터럴, 생성 명령은 테스트 주석) |
| AC6 | GREEN | `./gradlew :domain:test --offline` | `BUILD SUCCESSFUL` — `OwnerAlertRoutingTest tests="12" failures="0"` (`box unavailable default route is ops sound without email`) |
| 회귀 | GREEN | `./gradlew :domain:test architectureTest :apps:batch:test --tests io.premiumspread.config.OwnerAlertYamlContractTest --offline --continue` · `./gradlew :infrastructure:batch:test :infrastructure:common:test :apps:batch:test --offline --continue` | 둘 다 `BUILD SUCCESSFUL` |

### Task 2 (2026-12-01)

| AC | 단계 | 명령 | 결과 발췌 |
|---|---|---|---|
| AC7 | RED (V32 + 껍데기 store: find=null, saveIfAbsent=false) | `./gradlew :infrastructure:common:integrationTest --tests '*JdbcPremiumBoxStoreIntegrationTest' --offline --no-daemon` | `6 tests completed, 4 failed` — `round trips all columns` · `second save of same pair and date returns false and keeps first row` · `concurrent saves leave exactly one row` · `find with another market pair returns null` 모두 단정 실패. CHECK 거부 2건은 V32 스키마를 검증하므로 껍데기와 무관하게 통과 |
| AC7 | GREEN | 같은 명령 | `BUILD SUCCESSFUL` — 6 tests 통과. CHECK 위반은 Spring 이 `UncategorizedSQLException`(MySQL error 3819, 제약명 포함)으로 옮기므로 그 형태로 단정 |
| AC9 | 기존 gate GREEN | `./gradlew :infrastructure:common:verifyMigrations --offline --no-daemon` | V32 추가 후 `BUILD SUCCESSFUL` |
| 회귀 | GREEN | `./gradlew :infrastructure:common:test architectureTest --offline --no-daemon` | `BUILD SUCCESSFUL` |

### Task 3 (2026-12-01)

| AC | 단계 | 명령 | 결과 발췌 |
|---|---|---|---|
| AC3·AC4·AC5 (unit) | RED (Job 껍데기: run() = executor 안에서 Success) | `./gradlew :apps:batch:test --tests '*PremiumBoxBaselineJobTest' --offline` | `11 tests completed, 10 failed` — `skips before compute at` `expected: Skipped(reason=before-compute-at) but was: Success`, `does not read full window when last minute missing` `expected: Skipped(reason=box-not-ready) but was: Success`, `saves computed box with window of previous 30 days` `Expecting actual: [] to contain exactly [(2026-11-30T14:59:00Z, 2026-11-30T15:00:00Z), (2026-10-31T15:00:00Z, 2026-11-30T15:00:00Z)]`, `cancellation restores interrupt and is rethrown` `Expected java.lang.RuntimeException to be thrown, but nothing was thrown` |
| AC3·AC4·AC5 (unit) | GREEN | 같은 명령 | `BUILD SUCCESSFUL` — `PremiumBoxBaselineJobTest tests="11" failures="0"` |
| AC8 | RED (properties 껍데기: 검증 없음·toSettings()=기본값, cron 검증 없음, yml 키 없음) | `./gradlew :apps:batch:test --tests '*OwnerMarketBoxPropertiesTest' --offline` | `7 tests completed, 4 failed` — `invalid values fail startup` `[owner-alert.market.box.entry-percentile=0.5] Expecting: <Started application ...> to have failed`, `all keys bind` `expected: PremiumBoxSettings(windowDays=20, ...) but was: PremiumBoxSettings(windowDays=30, ...)`, `yml defaults match design` `NoSuchElementException: No value bound`, `invalid premium box cron fails startup` `to have failed but context started successfully` |
| AC8 | GREEN | 같은 명령 | `BUILD SUCCESSFUL` — `OwnerMarketBoxPropertiesTest tests="7" failures="0"` (entry ≥ mid · min-evidence 0/1.1 · deadline ≤ compute-at · window-days 0 각각 기동 실패, 기본값 = `PremiumBoxSettings()`) |
| AC3·AC4·AC5 | RED (구현된 Job 에 `if (true) return@execute JobResult.Success` 를 임시로 넣어 평가를 건너뜀 — 측정 뒤 원복) | `./gradlew :apps:batch:integrationTest --tests '*PremiumBoxBaselineIntegrationTest' --offline` | `5 tests completed, 5 failed` — `midnight race ...`·`late last minute ...`·`unavailable alert ...`·`insufficient evidence ...` `expected: Skipped(reason=box-not-ready) but was: Success`, `saved row keeps window ...` `EmptyResultDataAccessException: Incorrect result size: expected 1, actual 0` |
| AC3·AC4·AC5 | GREEN | 같은 명령 | `BUILD SUCCESSFUL` — `tests="5" failures="0"` (00:05 행 0 → 23:59 삽입 후 00:06 행 1, 01:10 늦은 분봉 저장, window_from `2026-10-15 15:00:00`·window_to `2026-11-14 15:00:00` UTC, 재실행 `already-computed`·행 불변, 00:59 outbox 0 → 01:00·01:01 뒤 `DISCORD` 1행, 79% 동일) |
| 회귀 | GREEN | `./gradlew :apps:batch:test :apps:batch:integrationTest architectureTest --offline --continue` | `BUILD SUCCESSFUL` — batch unit 58 suites 440 tests 0 fail, batch integration 46 suites 131 tests 0 fail, architectureTest 통과 |
| 회귀 | GREEN | `./gradlew :domain:test :infrastructure:batch:test --offline` | `BUILD SUCCESSFUL` (JobId 추가 영향 — `OwnerOpsSignalJob.MONITORED_JOBS` 는 `JobId.entries` 기반이라 자동 감시) |

### 최종 리뷰 수정 (2026-12-01)

당일 행이 있는 회차 `Skipped("already-computed")` → `Success`(연속 실패 기록 해소), 박스 zone 을 `aggregation.zone` 대신 KST 고정, 미준비 로그 마감 전 DEBUG·뒤 INFO.

| AC | 단계 | 명령 | 결과 발췌 |
|---|---|---|---|
| AC3 | GREEN (수정 뒤) | `./gradlew :apps:batch:integrationTest --tests '*PremiumBoxBaselineIntegrationTest' --offline` | `BUILD SUCCESSFUL` — `midnight race ...`·`late last minute after deadline still saves` 통과 (5 tests 0 fail) |
| AC4 | GREEN (수정 뒤) | 같은 명령 · `./gradlew :apps:batch:test --offline` | `saved row keeps window and is not changed by rerun` 재실행 단정이 `JobResult.Success`·행 불변으로 통과. unit `succeeds without reading or saving when today's box exists` 통과(`PremiumBoxBaselineJobTest tests="11" failures="0"`) |
| AC5 | GREEN (수정 뒤) | 같은 명령 | `unavailable alert is one row per channel after deadline`·`insufficient evidence takes the same path` 통과 |
| AC8 | RED (zone 회귀: Configuration 이 `ZoneId.of("UTC")` 를 넘기도록 임시 변경, 측정 뒤 원복) | `./gradlew :apps:batch:test --tests '*OwnerMarketBoxPropertiesTest' --offline` | `8 tests completed, 1 failed` — `box job uses KST boundaries even when aggregation zone is UTC` `expected: 2026-11-30T15:00:00Z but was: 2026-12-01T00:00:00Z` |
| AC8 | GREEN (수정 뒤) | `./gradlew :apps:batch:test --offline` | `BUILD SUCCESSFUL` — batch unit 58 suites 441 tests 0 fail, `OwnerMarketBoxPropertiesTest tests="8" failures="0"` (aggregation.zone=UTC context 에서도 window_to = D 00:00 KST) |
| 문서 | GREEN | `bash docs/check-documentation.sh` | `documentation check passed (20 files, 15 required paths)` |

### R1 (최종 gate)

```
[GREEN] 2026-12-01 70560d4
$ ./gradlew test architectureTest :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon
BUILD SUCCESSFUL in 3m 11s
74 actionable tasks: 34 executed, 40 up-to-date
$ bash docs/check-documentation.sh
documentation check passed (20 files, 15 required paths)
```

### R1 재실행 (dev rebase 뒤 — #157·#158 머지 반영)

```
[GREEN] 2026-12-01 ae16ba7
$ ./gradlew test architectureTest :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon
BUILD SUCCESSFUL in 8m 7s
74 actionable tasks: 50 executed, 24 up-to-date
$ bash docs/check-documentation.sh
documentation check passed (20 files, 15 required paths)
AC6 추가 단정: emailOnly 채널 + override 없음 → OwnerAlertRoute(false, null), email=true override → OwnerAlertRoute(true, null) (OwnerAlertRoutingTest)
```

## 사람 확인 (T4)

없음.

## 변경 요청

| 대상 | 변경 전 | 변경 후 | 사유 | 승인 |
|---|---|---|---|---|

## 최종 판정

```
DoD VERDICT: issue-159-box-baseline @ ae16ba7
  수용기준 표:     9개  (T1 9 · T2 0 · T3 0 · T4 0)
  T1/T2 자동:      9개 중 9개 PASS
  T3 기록 제출:    0개 중 0건
  T4 사람 확인:    0개 중 0건 완료, 0건 대기
  변경 요청:       0건
  => VERIFIED
```
