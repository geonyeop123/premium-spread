---
feature: 실계정 열린 포지션 실시간 조회 API — 거래소별 손익·비용 분해 저장
slug: issue-198-account-live-position
status: FROZEN
frozen_at: 2026-12-15 (사용자 승인 — 코디네이터 msg_3239aa66340a "이대로 승인", 열린 결정 2개 권장안)
verdict_commit:
source: https://github.com/geonyeop123/premium-spread/issues/198
---

## 범위

**포함**

- V34 `account_pnl_observation_breakdown` — HOLDING 관측과 같은 트랜잭션에 leg별 손익(수수료 전)·수량·평단·진입/예상 정리 수수료·펀딩 저장 (design D3)
- 보존 Job 이 breakdown 행을 관측과 함께 지움
- `GET /api/v1/account-pnl/live` — 보유 중 상세 / 보유 없음 요약 (design D7)
- `GET /api/v1/account-pnl/live/series` — 열린 건 관측 시계열, `[from,to)`, 최대 1440점 (design D2)
- owner 판정(401/404/200)과 공개 목록 제외 (design D1)
- 세 막대 합 = 순손익(D4), 강제청산 진행률·다음 알림 단계·헤지 상태(D5)
- `http/api/account-pnl.http` 샘플, `.ai/PROJECT_STATUS.md`(#198 줄·Flyway V34 행), Flyway 표

**제외**

- web 화면(#201), 기존 `/episodes`·`/summary` 동작, 알림 판정·문구, 금액 계산 공식
- 닫힌 건의 시계열, 보유 한도 D-n·다음 기준점 표시
- `ApplicationException.kt`·`GlobalExceptionHandler.kt` 변경, 새 오류 코드

## 기존 gate 조사

| 찾아본 것 | 있었나 | 쓸 수 있나 |
|---|---|---|
| architecture test | 있음 `./gradlew architectureTest` (모듈 의존·Domain 금지 패키지·Controller 단일 Facade) | 회귀 방어선 R2 |
| lint 규칙 | ktlint/detekt (`check`, CI quality-gate) | 회귀 방어선 범위 밖(CI) |
| custom gradle task | `:infrastructure:common:verifyMigrations`(버전 유일·파괴 SQL 금지), `*:integrationTest`(Testcontainers), `:infrastructure:api:test`(`AccountPnlEndpointNotPublicTest`), `docs/check-documentation.sh`(정본 문서) | AC4·AC2 검증 수단, R3 |
| CI job | `.github/workflows/quality-gate.yml` | PR 에서 같은 task |
| http 샘플 ↔ endpoint 검사 | 없음 (architecture test 에도 없음) | AC12 는 T2 |

## 수용기준

| # | 수용기준 (관찰 가능) | 근거 | 출처 | 티어 | 검증 수단 | 검증 명령 | 통과 조건 |
|---|---|---|---|---|---|---|---|
| AC1 | `/live`·`/live/series` 에 토큰 없이 요청하면 401, 허가 목록 밖 회원은 404 `ACCOUNT_PNL_NOT_FOUND`(본문에 금액 없음), 허가 목록이 비면 owner 이메일도 404, owner 는 200 이다 | 이슈 완료 기준 1 | `요구` | T1 | `신규테스트` `io.premiumspread.interfaces.api.accountpnl.AccountLivePositionAuthContractTest` | `./gradlew :apps:api:integrationTest --tests io.premiumspread.interfaces.api.accountpnl.AccountLivePositionAuthContractTest --offline` | exit 0 |
| AC2 | `PublicEndpointPolicy.isPublic(GET, "/api/v1/account-pnl/live")` 와 `.../live/series` 가 false 다 | 이슈 완료 기준 1 | `요구` | T1 | `기존` `io.premiumspread.infrastructure.api.security.AccountPnlEndpointNotPublicTest` (메서드 추가) | `./gradlew :infrastructure:api:test --tests io.premiumspread.infrastructure.api.security.AccountPnlEndpointNotPublicTest --offline` | exit 0 |
| AC3 | 빈 DB 에 최신까지 적용하면 `account_pnl_observation_breakdown` 이 D3 의 열·PK·FK 로 생기고, V33 상태에 HOLDING 관측 행을 넣은 뒤 최신을 적용하면 그 행이 그대로이고 breakdown 은 0행이다 | 이슈 완료 기준 2 (빈 DB·이전 버전→최신) | `요구` | T1 | `신규테스트` `io.premiumspread.infrastructure.common.migration.V34AccountPnlObservationBreakdownMigrationIntegrationTest` | `./gradlew :infrastructure:common:integrationTest --tests io.premiumspread.infrastructure.common.migration.V34AccountPnlObservationBreakdownMigrationIntegrationTest --offline` | exit 0 |
| AC4 | `verifyMigrations` 가 V34 를 포함해 통과한다 | 이슈 완료 기준 2 | `요구` | T1 | `기존` `:infrastructure:common:verifyMigrations` | `./gradlew :infrastructure:common:verifyMigrations --offline` | exit 0 |
| AC5 | 실측형 입력의 `AccountNetPnl` 로 만든 `PositionObservationBreakdown` 에서 `koreaPnlKrw + foreignPnlUsdt×fx − (koreaEntryFee?:0) − (foreignEntryFeeUsdt?:0)×fx − koreaExitFeeKrw − foreignExitFeeUsdt×fx + (fundingUsdt?:0)×fx` 가 `pnl.netKrw` 와 compareTo 0 이고, 미확보 수수료·펀딩은 null 로 남는다 | design D3 (분해 값 = 순손익 입력) | `요구` | T1 | `신규테스트` `io.premiumspread.domain.accountpnl.PositionObservationBreakdownTest` | `./gradlew :domain:test --tests io.premiumspread.domain.accountpnl.PositionObservationBreakdownTest --offline` | exit 0 |
| AC6 | `AccountLivePosition` 이 (a) `koreaPnlKrw + foreignPnlKrw + costKrw == netKrw` (정수), (b) 숏·청산가>진입가면 진행률 = `LiquidationProximityPolicy.progress` 값, 아니면 null, (c) 저장 level 0→다음 50, 90→95, 95→null, (d) guard 가 열린 건이면 미헤지 0회 HEDGED·발송 BROKEN·그 밖 UNHEDGED, 다른 건이면 최신 event `hedged` 를 따른다, (e) 관측 나이 180초 초과면 stale 이다 | design D4·D5 | `요구` | T1 | `신규테스트` `io.premiumspread.domain.accountpnl.AccountLivePositionTest` | `./gradlew :domain:test --tests io.premiumspread.domain.accountpnl.AccountLivePositionTest --offline` | exit 0 |
| AC7 | `JdbcAccountPositionHistoryStore.record` 가 HOLDING 회차에 같은 `(episode_id, observed_at)` breakdown 1행(값 = AC5 분해)을 쓰고, FLAT 회차·pnl 없는 회차는 0행, 같은 회차 재호출은 행을 늘리지 않으며, 저장값이 도메인값을 열 scale 로 HALF_UP 반올림한 값과 같고, breakdown INSERT 가 실패하면 그 회차의 관측·사건이 롤백된다 | design D3 | `요구` | T1 | `신규테스트` `io.premiumspread.infrastructure.common.persistence.jdbc.accountpnl.JdbcAccountPositionHistoryBreakdownIntegrationTest` | `./gradlew :infrastructure:common:integrationTest --tests io.premiumspread.infrastructure.common.persistence.jdbc.accountpnl.JdbcAccountPositionHistoryBreakdownIntegrationTest --offline` | exit 0 |
| AC8 | 보존 기간이 지난 관측에 breakdown 행이 붙어 있어도 `deleteObservedBefore` 가 breakdown 행과 관측을 함께 지운다(FK 오류 없음) | design D3 보존 | `추론` | T1 | `기존` `io.premiumspread.infrastructure.common.persistence.jdbc.accountpnl.JdbcAccountObservationRetentionStoreIntegrationTest` (메서드 추가) | `./gradlew :infrastructure:common:integrationTest --tests io.premiumspread.infrastructure.common.persistence.jdbc.accountpnl.JdbcAccountObservationRetentionStoreIntegrationTest --offline` | exit 0 |
| AC9 | `JdbcAccountLivePositionReader.live()` 가 열린 건의 최신 HOLDING 관측과 같은 키의 breakdown·바이낸스 레그·event 목록·monitor state·latest 현금을 한 스냅샷으로 돌려주고, breakdown 이 없는 관측은 breakdown null, 열린 건이 없으면 최신 FLAT 관측과 마지막 CLOSED 건(`closed_at DESC, id DESC`, 장부 열)을 같은 트랜잭션에서 준다. `series` 는 `[from,to)` 안의 HOLDING 관측만, 버킷마다 마지막 한 점을 준다 | design D2·D6 | `요구` | T1 | `신규테스트` `io.premiumspread.infrastructure.common.persistence.jdbc.accountpnl.JdbcAccountLivePositionReaderIntegrationTest` | `./gradlew :infrastructure:common:integrationTest --tests io.premiumspread.infrastructure.common.persistence.jdbc.accountpnl.JdbcAccountLivePositionReaderIntegrationTest --offline` | exit 0 |
| AC10 | owner 의 `/live` 응답이 보유 중이면 design D7 의 모든 필드 경로를 갖고 세 막대 합이 `netKrw` 이며, 보유 없음이면 `flat.lastClosed`(장부 값 막대)와 `reentryPremium` 을 갖는다. `/live/series` 는 owner 의 `to <= from` 에 400 `INVALID_ARGUMENT`, 비 owner 의 같은 요청에 404 를 낸다 | 이슈 "화면이 필요로 하는 값" 목록, design D1·D7 | `요구` | T1 | `신규테스트` `io.premiumspread.interfaces.api.accountpnl.AccountLivePositionContractTest` | `./gradlew :apps:api:integrationTest --tests io.premiumspread.interfaces.api.accountpnl.AccountLivePositionContractTest --offline` | exit 0 |
| AC11 | 실 MySQL·실 store 로 `AccountPnlMonitorJob` 이 보유 중 회차를 돌리면 관측·breakdown 이 1행씩 생기고 `account_pnl_latest` 의 net 이 관측 net 과 같다 | 이슈 완료 기준 3 (관측 저장이 기존 동작을 바꾸지 않음, batch 통합) | `요구` | T1 | `신규테스트` `io.premiumspread.application.job.AccountObservationBreakdownIntegrationTest` | `./gradlew :apps:batch:integrationTest --tests io.premiumspread.application.job.AccountObservationBreakdownIntegrationTest --offline` | exit 0 |
| AC12 | `http/api/account-pnl.http` 에 `/live`·`/live/series` 요청 샘플이 있고, `.ai/PROJECT_STATUS.md` Flyway 표에 V34 행이 있고, `docs/runbooks/account-pnl-alert.md` 에 V34 배포 순서(API 먼저) 절이 있다 | 이슈 완료 기준 4, runbook 은 codex 스펙 리뷰 ISSUE-3 | `요구`·`리뷰` | T2 | 재현 명령 | `grep -c "account-pnl/live" http/api/account-pnl.http`, `grep -c "^| V34 |" .ai/PROJECT_STATUS.md`, `grep -c "V34" docs/runbooks/account-pnl-alert.md` | 차례로 2 이상, 1, 1 이상 |

**기준 개수**: 12개

**분할하지 않는 이유**: 저장(V34)·조회 port·API 계약이 한 계약으로 맞물린다 — 저장만 먼저 내면 소비자가 없고, API 만 내면 비용 분해 값이 없다. 이 API 형태가 #201 을 결정하므로 한 PR 에서 함께 승인·검증한다. 이슈가 이미 wave 단위로 나뉜 하위 이슈다.

**티어 강등 사유**

- AC12 → T2: 문서 내용 확인이며 http 샘플↔endpoint 검사 gate 가 저장소에 없다. 문서 한 줄 확인을 위해 검사기를 새로 만드는 것은 범위를 넘는다. (Gate 1 에서 함께 승인 요청)

## 회귀 방어선

| # | 지켜야 할 동작 | 검증 명령 |
|---|---|---|
| R1 | 전체 단위·아키텍처·마이그레이션·통합 테스트 (기존 알림·장부·batch 통합 포함) | `./gradlew test architectureTest :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest :apps:api:integrationTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon` |
| R2 | 모듈 경계 (앱에 기술 adapter 없음, Controller 단일 Facade, Domain 금지 의존) | `./gradlew architectureTest --offline` |
| R3 | 정본 문서 검사 | `bash docs/check-documentation.sh` |

## 증거 로그

> 구현 중 append only. 지우거나 고쳐 쓰지 말 것.


### AC5

```
[RED] 2026-12-15 (골격 구현, 모든 값 0)
$ ./gradlew :domain:test --tests '*PositionObservationBreakdownTest' --offline
4 tests completed, 4 failed
BUILD FAILED

[GREEN] 2026-12-15
$ ./gradlew :domain:test --tests '*PositionObservationBreakdownTest' --offline
exit 0 (4 tests)
```

### AC3

```
[RED] 2026-12-15 (V34 파일을 잠시 치운 상태)
$ ./gradlew :infrastructure:common:integrationTest --tests io.premiumspread.infrastructure.common.migration.V34AccountPnlObservationBreakdownMigrationIntegrationTest --offline
2 tests completed, 2 failed   # 적용 버전 목록에 34 없음 · 테이블 없음 단언
[GREEN] 2026-12-15  exit 0
```

### AC4

```
$ ./gradlew :infrastructure:common:verifyMigrations --offline
exit 0 (V34 포함)
```

### AC7

```
[RED] 2026-12-15 (store 에 insertBreakdown 이 없는 상태)
$ ./gradlew :infrastructure:common:integrationTest --tests io.premiumspread.infrastructure.common.persistence.jdbc.accountpnl.JdbcAccountPositionHistoryBreakdownIntegrationTest --offline
5 tests completed, 5 failed   # expected size 1 but was 0 / Expecting code to raise a throwable (롤백) 등
[GREEN] 2026-12-15  exit 0 (5 tests)
```

### AC8

```
[RED] 2026-12-15 (보존 store 원본 — breakdown DELETE 없음)
$ ./gradlew :infrastructure:common:integrationTest --tests io.premiumspread.infrastructure.common.persistence.jdbc.accountpnl.JdbcAccountObservationRetentionStoreIntegrationTest --offline
7 tests completed, 1 failed   # DataIntegrityViolationException: fk_account_pnl_observation_breakdown_round
[GREEN] 2026-12-15  exit 0 (7 tests)
```

### AC11

```
[RED] 2026-12-15 (store 의 insertBreakdown 호출을 잠시 주석 처리)
$ ./gradlew :apps:batch:integrationTest --tests io.premiumspread.application.job.AccountObservationBreakdownIntegrationTest --offline
2 tests completed, 2 failed   # expected: 1 but was: 0 (breakdown 행 수)
[GREEN] 2026-12-15  exit 0 (2 tests)
```

### AC6

```
[RED] 2026-12-15 (round0 을 0 으로, nextAlertLevel 을 null 로 바꾼 변이)
$ ./gradlew :domain:test --tests '*AccountLivePositionTest' --offline
16 tests completed, 5 failed
[GREEN] 2026-12-15  exit 0 (16 tests)
```

### AC9

```
[RED] 2026-12-15 (최신 HOLDING 정렬 ASC · lastClosed 정렬 ASC · breakdown 항상 null 변이)
$ ./gradlew :infrastructure:common:integrationTest --tests io.premiumspread.infrastructure.common.persistence.jdbc.accountpnl.JdbcAccountLivePositionReaderIntegrationTest --offline
6 tests completed, 3 failed   # 보유 중 스냅샷 · 마지막 CLOSED 건 · 시계열 버킷 단언
[GREEN] 2026-12-15  exit 0 (6 tests)
```

### AC1 · AC10

```
[RED] 2026-12-15 (AccountLivePositionController 를 잠시 치운 상태)
$ ./gradlew :apps:api:integrationTest --tests '*AccountLivePosition*' --offline
9 tests completed, 8 failed   # owner expected: 200 but was: 404 / expected: "ACCOUNT_PNL_NOT_FOUND" (경로 없음 404 는 코드가 다름) / expected: 400 but was: 404
  (401 단언 1건은 Security 필터가 경로 존재와 무관하게 내므로 RED 에서도 통과)
[GREEN] 2026-12-15  exit 0 (Auth 3 + EmptyAllowList 1 + Contract 5)
```

### AC2

```
$ ./gradlew :infrastructure:api:test --tests io.premiumspread.infrastructure.api.security.AccountPnlEndpointNotPublicTest --offline
exit 0 (4 tests) — 경로가 처음부터 공개 목록에 없어 RED 가 날 수 없다(회귀 고정용 단언). RED 면제 사유로 기록.
```

### 리뷰 반영 후 추가 증거 (2026-12-15)

```
[AC6 추가 RED] 저장 단계 대조를 무조건 같음으로, 미래 to 자르기를 뺀 변이
$ ./gradlew :domain:test --tests '*AccountLivePositionTest' --offline
18 tests completed, 2 failed
[GREEN] exit 0 (19 tests)

[AC9 추가 RED] live() 의 읽기 트랜잭션을 뺀 변이
$ ./gradlew :infrastructure:common:integrationTest --tests io.premiumspread.infrastructure.common.persistence.jdbc.accountpnl.JdbcAccountLivePositionReaderIntegrationTest --offline
7 tests completed, 1 failed   # expected: ...00:01:00Z but was: ...00:02:00Z (다른 커넥션 커밋이 섞임)
[GREEN] exit 0 (7 tests)
```

### AC12 (T2)

```
$ grep -c "account-pnl/live" http/api/account-pnl.http      → 2
$ grep -c "^| V34 |" .ai/PROJECT_STATUS.md                 → 1
$ grep -c "V34" docs/runbooks/account-pnl-alert.md          → 6
```

### 회귀 방어선 R1·R2·R3 (origin/dev rebase 뒤 @ ba4bc98e)

```
$ ./gradlew test architectureTest :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest :apps:api:integrationTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon
BUILD SUCCESSFUL in 5m 22s · exit=0
JUnit XML 합계: tests 2585 · failures 0 · errors 0 · skipped 0   (AC1~AC11 테스트 클래스 포함)
$ bash docs/check-documentation.sh
documentation check passed (20 files, 15 required paths)
```

## 사람 확인 (T4)

없음.

## 변경 요청

| 대상 | 변경 전 | 변경 후 | 사유 | 승인 |
|---|---|---|---|---|

## 최종 판정

```
DoD VERDICT: issue-198-account-live-position @ ba4bc98e
  수용기준 표:     12개  (T1 11 · T2 1 · T3 0 · T4 0)
  T1/T2 자동:      12개 중 12개 PASS
  T3 기록 제출:    0개 중 0건
  T4 사람 확인:    0개 중 0건 완료, 0건 대기
  변경 요청:       0건
  => VERIFIED
```
