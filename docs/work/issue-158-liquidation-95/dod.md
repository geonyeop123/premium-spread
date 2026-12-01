---
feature: 강제청산 근접 95% 단계 — 예약 손절 지점 알림 (1-B)
slug: issue-158-liquidation-95
status: FROZEN · VERIFIED
frozen_at: 2026-12-01 (사용자 계약 승인 — 95 재무장은 폭 10 그대로, 85 밑)
verdict_commit: fc13537
source: https://github.com/geonyeop123/premium-spread/issues/158
---

## 범위

**포함**

- `LiquidationProximityPolicy.BOUNDARIES` 에 95 추가, 95 경계 재무장 규칙(폭 10 → 85 밑) 고정 (design E1~E3)
- 95 알림 문구(제목·메일 안내 줄)와 공통 footer 갱신 (E6·E7)
- migration V30 — CHECK 허용 값에 95 (E4), batch fixture 동기화 (E5)
- 문구 정본 `message-spec.md`, runbook `account-pnl-alert.md`, `ARCHITECTURE_DESIGN.md`·`PROJECT_STATUS.md` 경계 서술 (E8)

**제외** *(명시적으로 하지 않는 것 — scope creep 차단선)*

- `OwnerAlertKind` 라우팅·푸시 변경 (#157 소유)
- 예약 손절 주문 자동 실행, 배율별 손절가 계산(박스 진입 알림의 예약 손절 안내는 2-B)
- 진행률 계산식·재무장 폭 자체의 변경

## 기존 gate 조사

| 찾아본 것 | 있었나 | 쓸 수 있나 |
|---|---|---|
| architecture test | 있음 — root `architectureTest` | 예. 회귀 방어선 |
| 정책 단위 테스트 | 있음 — `LiquidationProximityPolicyTest`, `LiquidationProximityContentTest` | 예. AC1~AC3 메서드를 추가, 경계 목록이 바뀌어 기존 `45 55 65 95` 기대값을 갱신 |
| migration gate | 있음 — `:infrastructure:common:verifyMigrations`(버전 유일성·파괴적 SQL 금지. `DROP CHECK` 는 금지 목록에 없음) | 예. AC5 |
| 저장소 통합 테스트 | 있음 — `JdbcAccountPnlAlertStoreIntegrationTest`(Testcontainers MySQL, `LatestSchemaFixture` 로 최신 migration 적용) | 예. AC4 테스트를 같은 클래스에 추가 |
| batch fixture 스키마 테스트 | 있음 — `AccountPnlFixtureSchemaIntegrationTest`(열 목록만, CHECK 는 비교하지 않음) | 회귀 방어선(R3) |
| lint | 있음 — CI `quality-gate.yml` ktlint·detekt | CI 확인 |
| 문서 검사 | 있음 — `docs/check-documentation.sh` | 예. 회귀 방어선(R2) |

## 수용기준

| # | 수용기준 (관찰 가능) | 근거 | 출처 | 티어 | 검증 수단 | 검증 명령 | 통과 조건 |
|---|---|---|---|---|---|---|---|
| AC1 | 상태 level 80 에서 진행률 85→92→96 회차를 넣으면 근접 알림이 90·95 순서로 정확히 2건이다 | E1 | `요구` | T1 | `신규테스트` `LiquidationProximityPolicyTest."85 92 96 은 90 과 95 에서 각 1건이다"` | `./gradlew :domain:test --tests "io.premiumspread.domain.accountpnl.LiquidationProximityPolicyTest.85 92 96 은 90 과 95 에서 각 1건이다" --offline` | exit 0 |
| AC2 | 95 를 알린 뒤 진행률 86↔96 을 번갈아 넣으면 추가 알림 0건이고, 84.9 로 내려가면 완화 1건(직전 95·재무장 90), 그 뒤 96 이면 95 근접 1건이다 | E2 | `요구` | T1 | `신규테스트` `LiquidationProximityPolicyTest."95 는 85 밑으로 내려가야 재무장한다"` | `./gradlew :domain:test --tests "io.premiumspread.domain.accountpnl.LiquidationProximityPolicyTest.95 는 85 밑으로 내려가야 재무장한다" --offline` | exit 0 |
| AC3 | 95 근접 알림의 Discord 제목·메일 제목이 `청산 근접 95% · 예약 손절 곧 발동 — 빗썸 매도 준비` 를 담고 메일 본문에 `빗썸 매도를 준비하세요` 가 있으며, 90 알림 제목은 `청산 근접 90%` 그대로다 | E6 | `요구` | T1 | `신규테스트` `LiquidationProximityContentTest."95 는 예약 손절 문구를 담는다"` | `./gradlew :domain:test --tests "io.premiumspread.domain.accountpnl.LiquidationProximityContentTest.95 는 예약 손절 문구를 담는다" --offline` | exit 0 |
| AC4 | 최신 migration 스키마에서 level 95 상태를 저장하면 새 store 인스턴스가 side·진입가·level 95 를 그대로 읽고, `liquidation_level = 96` 직접 UPDATE 는 `ck_account_pnl_monitor_state_liquidation` 위반이다 | E4, 재기동 복원 | `요구` | T1 | `신규테스트` `JdbcAccountPnlAlertStoreIntegrationTest."청산 근접 95 단계를 저장하고 새 인스턴스가 복원하며 96 은 거부한다"` | `./gradlew :infrastructure:common:integrationTest --tests "io.premiumspread.infrastructure.common.persistence.jdbc.accountpnl.JdbcAccountPnlAlertStoreIntegrationTest" --offline` | exit 0 |
| AC5 | `test`·`architectureTest`·`verifyMigrations` 가 모두 통과한다 | 이슈 수용 기준 | `요구` | T1 | `기존` gradle task | `./gradlew test architectureTest :infrastructure:common:verifyMigrations --parallel --continue --offline --no-daemon` | exit 0 |

**기준 개수**: 5개

**분할하지 않는 이유**: 해당 없음(8개 이하)

**티어 강등 사유**: 없음

## 회귀 방어선

| # | 지켜야 할 동작 | 검증 명령 |
|---|---|---|
| R1 | 기존 50~90 경계 판정·재무장·완화·진입가 변경 동작(기존 테스트 전부) | `./gradlew :domain:test --tests "io.premiumspread.domain.accountpnl.*" --offline` |
| R2 | 정본 문서 검사 | `bash docs/check-documentation.sh` |
| R3 | batch fixture 열 목록·batch 통합 테스트 | `./gradlew :apps:batch:integrationTest --offline --no-daemon` |
| R4 | common 통합 테스트 전체(기존 청산 근접 제약 위반 메시지 포함) | `./gradlew :infrastructure:common:integrationTest --offline --no-daemon` |

## 증거 로그

> 구현 중 append only. 지우거나 고쳐 쓰지 말 것.

### AC1·AC2·AC3

```
[RED] 2026-12-01 e891c38 (+테스트만 추가)
$ ./gradlew :domain:test --tests "io.premiumspread.domain.accountpnl.LiquidationProximity*" --offline
85 92 96 은 90 과 95 에서 각 1건이다() :: AssertionError: Expected size: 2 but was: 1 in: [LiquidationProximity(level=90, ...)]
95 는 85 밑으로 내려가야 재무장한다() :: IllegalArgumentException: level must be 0 or a liquidation boundary.
95 는 예약 손절 문구를 담는다() :: IllegalArgumentException: level must be a liquidation boundary.
메일과 Discord 양쪽에 ...() :: expected footer "... 경계 50·60·70·80·90·95% ..." but was "... 50%부터 10% 단위 ..."
22 tests completed, 4 failed

[GREEN] 2026-12-01 (구현 후, 커밋 전 working tree)
$ ./gradlew :domain:test --tests "io.premiumspread.domain.accountpnl.LiquidationProximityPolicyTest.85 92 96 은 90 과 95 에서 각 1건이다" --offline   -> exit=0
$ ./gradlew :domain:test --tests "io.premiumspread.domain.accountpnl.LiquidationProximityPolicyTest.95 는 85 밑으로 내려가야 재무장한다" --offline   -> exit=0
$ ./gradlew :domain:test --tests "io.premiumspread.domain.accountpnl.LiquidationProximityContentTest.95 는 예약 손절 문구를 담는다" --offline   -> exit=0
$ ./gradlew :domain:test --tests "io.premiumspread.domain.accountpnl.*" --offline   -> BUILD SUCCESSFUL (R1)
기존 테스트 2곳은 경계 목록 변경의 직접 결과라 입력을 95 → 93 으로 바꿔 원래 의도(90 경계)를 유지했다:
`45 55 65 93 은 50 60 90 세 건이다`, `알린 경계가 재무장되면 완화 알림 1건이다` 의 다중 재무장 입력.
```

### AC4

```
[RED] 2026-12-01 (테스트만 추가, V30 없음)
$ ./gradlew :infrastructure:common:integrationTest --tests "...JdbcAccountPnlAlertStoreIntegrationTest" --offline
청산 근접 95 단계를 저장하고 새 인스턴스가 복원하며 96 은 거부한다() FAILED
  UncategorizedSQLException ... Check constraint 'ck_account_pnl_monitor_state_liquidation' is violated.
33 tests completed, 1 failed

[GREEN] 2026-12-01 (V30 추가 후)
$ ./gradlew :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest --tests "...JdbcAccountPnlAlertStoreIntegrationTest" --offline
BUILD SUCCESSFUL, tests="33"
MySQL 8 이 한 ALTER 문 안의 같은 이름 DROP CHECK + ADD CONSTRAINT 를 받아들였다(design E4 그대로).
```

### AC5 · R2~R4

```
[GREEN] 2026-12-01
$ ./gradlew test architectureTest :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest :apps:batch:integrationTest --parallel --continue --no-daemon
BUILD SUCCESSFUL (exit 0). architectureTest 36 · common integrationTest 167 · batch integrationTest 126, 실패 0.
--offline 첫 실행은 architecture-tests 의 junit 5.11.4 가 로컬 캐시에 없어 의존성 해석 실패(환경) — 온라인으로 받은 뒤 같은 명령 통과.
$ bash docs/check-documentation.sh   -> documentation check passed (20 files, 15 required paths)
```

### 최종 게이트 (fc13537, 리뷰 반영 후)

```
[GREEN] 2026-12-01 fc13537
$ ./gradlew test architectureTest :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon
BUILD SUCCESSFUL in 4m 15s (exit 0) — domain test 710 · architectureTest 36 · common integrationTest 167(AC4 포함) · batch integrationTest 126, 실패 0
$ AC1·AC2·AC3 개별 --tests 명령 -> 각각 exit=0
$ bash docs/check-documentation.sh -> documentation check passed (20 files, 15 required paths)
```

## 사람 확인 (T4)

없음.

## 변경 요청

| 대상 | 변경 전 | 변경 후 | 사유 | 승인 |
|---|---|---|---|---|

## 최종 판정

```
DoD VERDICT: issue-158-liquidation-95 @ fc13537
  수용기준 표:     5개  (T1 5 · T2 0 · T3 0 · T4 0)
  T1/T2 자동:      5개 중 5개 PASS
  T3 기록 제출:    0개 중 0건
  T4 사람 확인:    0개 중 0건 완료, 0건 대기
  변경 요청:       0건
  => VERIFIED
```

fc13537 이후 커밋은 문서(dod·run.json)만 바꾼다 — gate 결과에 영향 없음.
