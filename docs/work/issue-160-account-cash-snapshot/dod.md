---
feature: 계좌 최신 상태에 보유 현금·빗썸 USDT 가격 기록 (2-E)
slug: issue-160-account-cash-snapshot
status: FROZEN
frozen_at: 2026-12-01 (사용자 계약 승인)
verdict_commit: f576d49
source: https://github.com/geonyeop123/premium-spread/issues/160 (상위 설계 kimp-box-alarm D18)
---

## 범위

**포함**

- domain `AccountCash` 값 객체, `AccountPnlLatest.cash`, 저장 포트 계약
- `JdbcAccountPnlLatestStore` 세 열 upsert·조회, `calculated_at` 기준 조건부 upsert
- migration `V31__add_account_pnl_latest_cash.sql`(nullable 열 3개), batch 통합 테스트 fixture `batch-schema.sql`
- `AccountPnlMonitorJob` 기록 지점(포지션 없음·있음 회차)

**제외**

- 2-B 시장 알림의 잔고 사용·표시
- 어댑터 조회·실패 처리 변경
- Binance 증거금(margin) 잔고 기록

## 기존 gate 조사

| 찾아본 것 | 있었나 | 쓸 수 있나 |
|---|---|---|
| architecture test | 예 — root `architectureTest` (모듈 의존·import·bytecode 경계) | 예 — domain 에 framework 의존을 더하지 않는지 회귀 방어선 |
| lint 규칙 | 예 — CI `quality-gate.yml` 5단계 ktlint·detekt(`.ci-tools/*.jar`, `config/detekt/`). gradle task 아님 | 로컬에 `.ci-tools` 가 있으면 실행, 없으면 CI 결과를 증거로 쓴다 |
| custom gradle task | 예 — `:infrastructure:common:verifyMigrations`(버전 중복·파괴적 SQL), `:infrastructure:common:integrationTest`(Flyway latest 스키마 + MySQL Testcontainers), `:apps:batch:integrationTest`(`batch-schema.sql` fixture) | 예 |
| CI job | 예 — `.github/workflows/quality-gate.yml` | 최종 증거(커밋 SHA) |

## 수용기준

| # | 수용기준 (관찰 가능) | 근거 | 출처 | 티어 | 검증 수단 | 검증 명령 | 통과 조건 |
|---|---|---|---|---|---|---|---|
| AC1 | 포지션 없음 회차일 때 모니터가 `AccountPnlLatestStore` 에 기록하는 값의 `cash` 가 그 회차 스냅샷의 빗썸 원화 잔고·Binance 사용 가능 USDT·빗썸 USDT 가격과 같다(position=false, calculatedAt=관측 시각) | 이슈 수용 기준 1 | `요구` | T1 | `신규테스트` `io.premiumspread.application.job.accountpnl.AccountPnlMonitorLatestRecordTest` | `./gradlew :apps:batch:test --tests io.premiumspread.application.job.accountpnl.AccountPnlMonitorLatestRecordTest --offline` | exit 0 |
| AC2 | 포지션 있음(Computed) 회차일 때도 같은 세 값이 기록되고 position·netPercent·netKrw 는 기존 값과 같다 | D18 "포지션 유무와 무관" + 이슈 수용 기준 4 | `상위` | T1 | `신규테스트` 같은 클래스 | AC1 과 같음 | exit 0 |
| AC3 | Binance 포지션 출처가 MANUAL_ENV 이면 `AccountCash.of` 의 binanceAvailableUsdt 가 null 이고 빗썸 원화 잔고·가격은 스냅샷 값이다 | 이슈 수용 기준 2 | `요구` | T1 | `신규테스트` `io.premiumspread.domain.accountpnl.AccountCashTest` | `./gradlew :domain:test --tests io.premiumspread.domain.accountpnl.AccountCashTest --offline` | exit 0 |
| AC4 | 스냅샷의 한 값(빗썸 원화 잔고, Binance 잔고, USDT 가격 각각)이 null 이면 그 값만 null 이고 나머지 두 값은 스냅샷 값이다 | 이슈 수용 기준 3 (어댑터가 조회 실패를 null 로 흡수) | `요구` | T1 | `신규테스트` `io.premiumspread.domain.accountpnl.AccountCashTest` | AC3 과 같음 | exit 0 |
| AC5 | JDBC store 에 세 값을 기록하면 `find()` 가 같은 값(compareTo 동일)을 돌려주고, 이어서 null 이 섞인 cash 로 기록하면 이전 값이 아니라 null 을 돌려준다 | design E4·E7 — 덮어쓰기가 깨지면 2-B 가 오래된 잔고를 신선하다고 읽는다 | `추론` | T1 | `신규테스트` `io.premiumspread.infrastructure.common.persistence.jdbc.accountpnl.JdbcAccountPnlLatestStoreIntegrationTest` | `./gradlew :infrastructure:common:integrationTest --tests io.premiumspread.infrastructure.common.persistence.jdbc.accountpnl.JdbcAccountPnlLatestStoreIntegrationTest --offline` | exit 0 |
| AC7 | 기존 행보다 `calculated_at` 이 이른 기록이 오면 JDBC store 가 행의 어떤 열도 바꾸지 않고(`find()` 결과 동일), 같거나 늦은 기록은 모든 열을 갱신한다 | design E8 — 늦게 도착한 회차가 최신 잔고를 덮는 것을 막는다 | `리뷰` | T1 | `신규테스트` `io.premiumspread.infrastructure.common.persistence.jdbc.accountpnl.JdbcAccountPnlLatestStoreIntegrationTest` | AC5 와 같음 | exit 0 |
| AC8 | 상태 저장 뒤 스레드가 인터럽트 상태이면 모니터가 `AccountPnlLatestStore.record` 를 호출하지 않는다 | design E9 — 잔고 나이 상한(실행 timeout)을 쓰기 지점에서 강제 | `리뷰` | T1 | `신규테스트` `io.premiumspread.application.job.accountpnl.AccountPnlMonitorLatestRecordTest` | AC1 과 같음 | exit 0 |
| AC6 | `AccountCash`·`AccountPnlLatest` 의 `toString` 결과에 잔고·가격 숫자가 나오지 않는다 | 이슈 "금액은 toString·로그에 넣지 않는다" | `요구` | T1 | `신규테스트` `io.premiumspread.domain.accountpnl.AccountCashTest` | AC3 과 같음 | exit 0 |

**기준 개수**: 8개

**분할하지 않는 이유**: 해당 없음(8개 이하)

**티어 강등 사유**: 없음

## 검사 산출물

해당 없음(신규스크립트 없음).

## 회귀 방어선

| # | 지켜야 할 동작 | 검증 명령 |
|---|---|---|
| R1 | 전 모듈 unit 테스트(일일 요약·기존 최신 기록·포지션 이력) | `./gradlew test --offline` |
| R2 | 모듈 경계 | `./gradlew architectureTest --offline` |
| R3 | migration 버전 유일성·파괴적 SQL 금지(V31) | `./gradlew :infrastructure:common:verifyMigrations --offline` |
| R4 | common 통합(Flyway latest 스키마에서 store·일일 요약 조회) | `./gradlew :infrastructure:common:integrationTest --offline` |
| R5 | batch 통합(`batch-schema.sql` 과 adapter SQL 정합, 시장 알림 경로) | `./gradlew :apps:batch:integrationTest --offline` |

## 증거 로그

> 구현 중 append only. 원본 출력은 각 태스크 구현 보고서에서 옮겼다.

### AC3 · AC4 · AC6 (domain `AccountCashTest`), AC2 domain 측 (`AccountPnlLatestTest`)

```
[RED] 2026-12-01 (Task 1, 커밋 2bbcc4c 이전, 컴파일되는 스텁: of 가 NONE 반환·toString 기본)
$ ./gradlew :domain:test --tests ...AccountCashTest --tests ...AccountPnlLatestTest --offline
13 tests completed, 5 failed  (AccountCashTest 4건 + computed cash 1건, 모두 단정 실패)

[GREEN] 2026-12-01 2bbcc4c
$ ./gradlew :domain:test --offline --no-daemon
BUILD SUCCESSFUL
```

### AC5 · AC7 (`JdbcAccountPnlLatestStoreIntegrationTest`)

```
[RED] 2026-12-01 (Task 2, 구현 전)
$ ./gradlew :infrastructure:common:integrationTest --tests 'io.premiumspread.infrastructure.common.persistence.jdbc.accountpnl.JdbcAccountPnlLatestStoreIntegrationTest' --offline
5 tests completed, 4 failed
  - 더 이른 기록: Expecting value to be true but was false (stale 기록이 덮어씀)
  - cash 3건: Expecting actual not to be null (cash 미저장)

[GREEN] 2026-12-01 1f6f70f → 4b28626(VALUES(col) 형식 교체 후 재확인)
$ 같은 명령
BUILD SUCCESSFUL, tests=5 failures=0 errors=0
```

### AC1 · AC2 · AC3 · AC8 (`AccountPnlMonitorLatestRecordTest`)

```
[RED] 2026-12-01 (Task 3, 구현 전)
$ ./gradlew :apps:batch:test --tests io.premiumspread.application.job.accountpnl.AccountPnlMonitorLatestRecordTest --offline
13 tests, 2 failed (NoPosition 회차 cash 가 NONE / 저장 뒤 인터럽트 상태에서 record 호출)
  AC2·AC3 의 job 경로 테스트는 Task 1 구현 덕에 처음부터 통과 — 두 기준의 RED 는 domain 측(위 Task 1 RED)에 있다

[GREEN] 2026-12-01 5215dcb → 4b28626 재확인
$ 같은 명령
BUILD SUCCESSFUL
```

### 회귀 방어선 R1~R5

```
[GREEN] 2026-12-01 f576d49
$ ./gradlew test architectureTest :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon
BUILD SUCCESSFUL in 3m 30s (exit 0)
  domain test 714/0 · infrastructure:common test 61/0 · integrationTest 171/0 (V31 경로 테스트 포함)
  apps:batch test 426/0 · integrationTest 126/0 · architectureTest 통과
```

ktlint·detekt: 로컬 도구 bootstrap 은 CI 전용(네트워크 차단)이라 실행하지 못했다. CI `quality-gate.yml` 5단계 결과를 증거로 쓴다.

## 사람 확인 (T4)

해당 없음.

## 변경 요청

| 대상 | 변경 전 | 변경 후 | 사유 | 승인 |
|---|---|---|---|---|

## 최종 판정

```
DoD VERDICT: issue-160-account-cash-snapshot @ f576d49
  수용기준 표:     8개  (T1 8 · T2 0 · T3 0 · T4 0)
  T1/T2 자동:      8개 중 8개 PASS
  T3 기록 제출:    0개 중 0건
  T4 사람 확인:    0개 중 0건 완료, 0건 대기
  변경 요청:       0건
  => VERIFIED
```
