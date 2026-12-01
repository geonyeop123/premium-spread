---
feature: 헤지 풀림·60일 보유 기한 알림 — 재기동에도 유지되는 상태 (2-D)
slug: issue-163-hedge-box-timeout-alert
status: FROZEN
frozen_at: 2026-12-01 (계약 승인 — cubing 세션 위임 회신)
verdict_commit:
source: https://github.com/geonyeop123/premium-spread/issues/163 · kimp-box-alarm/design.md D12·D14·D15·D17·D20
---

## 범위

**포함**

- 도메인: `PositionGuardState`·`PositionGuardPolicy`(HEDGE_BROKEN·BOX_TIMEOUT 판정), `AccountAlert` 두 종류, 문구(`PositionGuardContent`), `OwnerAlertKind` 행 2개 추가, `AccountOpenEpisodeReadPort`, `AccountAlertSettings.maxHoldDays`
- infrastructure:common: V33 migration(`account_pnl_monitor_state` 5열), `JdbcAccountPnlAlertStore` 상태 왕복, `JdbcAccountPositionHistoryStore` 열린 에피소드 읽기
- apps:batch: `AccountPnlMonitorJob` 포트 읽기·정책 연결, 설정 배선(`owner-alert.market.box.max-hold-days`, routes 2종), `batch-schema.sql` fixture
- 문서: runbook `account-pnl-alert.md`, 문구 정본 `docs/work/alert-message-template/message-spec.md`, `.ai/PROJECT_STATUS.md` Flyway 표

**제외** *(scope creep 차단선)*

- 박스 신호(2-B)·극단/요약(2-C)·`OwnerMarketSignalJob`
- 기존 `OwnerAlertKind` 행의 경로 변경(1-A 소유)
- 수동 모드(MANUAL_ENV)에서의 헤지·기한 판정
- 에피소드 이력 기록 방식(`record`) 변경

## 기존 gate 조사

| 찾아본 것 | 있었나 | 쓸 수 있나 |
|---|---|---|
| architecture test | 있음 — root `architectureTest`(`:architecture-tests`) 모듈 의존·import·bytecode 경계 | 예 — 회귀 방어선 R1 (앱 main 에 JDBC 타입 유입 금지) |
| lint 규칙 | 있음 — ktlint/detekt(`check` 태스크), CI `quality-gate.yml` | 예 — R2 |
| custom gradle task | 있음 — `:infrastructure:common:verifyMigrations`(번호 유일성·destructive SQL gate), `harnessCheck`, `check-documentation.sh` | 예 — R3·R4 |
| CI job | 있음 — `.github/workflows/quality-gate.yml` | PR 에서 동일 gate 재실행 |

## 수용기준

| # | 수용기준 (관찰 가능) | 근거 | 출처 | 티어 | 검증 수단 | 검증 명령 | 통과 조건 |
|---|---|---|---|---|---|---|---|
| AC1 | 실계정(EXCHANGE_API) 회차에서 열린 포지션이 미헤지(한쪽 레그만)일 때 `PositionGuardPolicy` 가 1회차 0건, 2회차 HEDGE_BROKEN 1건, 3회차 이상 0건을 내고, hedged 회복 뒤 다시 2회차 미헤지면 1건을 더 내며, 닫힘 회차는 상태를 INITIAL 로 만들고, 실패(null)·수동(MANUAL_ENV) 회차는 상태를 입력과 같게 두고 0건을 낸다. 바이낸스 롱은 flat 으로 본다. 첫 회차 `episode=null`→다음 회차 id 는 회차 수를 유지한다 | D14, 이슈 수용기준 1·2, 이슈 결정 "수동·실패 미판정" | `요구` | T1 | `신규테스트` `io.premiumspread.domain.accountpnl.PositionGuardHedgeBrokenTest` | `./gradlew :domain:test --tests io.premiumspread.domain.accountpnl.PositionGuardHedgeBrokenTest --offline` | exit 0 |
| AC2 | 열린 에피소드 `openedAt` 기준 `observedAt = openedAt + 60일 − 1ms` 이면 0건, `= openedAt + 60일` 이면 BOX_TIMEOUT 1건, 같은 에피소드 다음 회차 0건, 다른 에피소드 id 가 오면 다시 판정해 기한 경과 시 1건을 낸다. `episode == null` 회차는 BOX_TIMEOUT 을 내지 않고 발송 여부를 바꾸지 않는다. 닫힘 회차(관측 시각 T) 뒤 `openedAt < T` 인 에피소드가 오면 기한 시작은 T 다(`T + 60일 − 1ms` 0건, `T + 60일` 1건) | D15, 이슈 수용기준 3, 설계 L12(codex 리뷰) | `요구`·`리뷰` | T1 | `신규테스트` `io.premiumspread.domain.accountpnl.PositionGuardBoxTimeoutTest` | `./gradlew :domain:test --tests io.premiumspread.domain.accountpnl.PositionGuardBoxTimeoutTest --offline` | exit 0 |
| AC3 | 실 MySQL·실 store·실 이력 store 위에서 (a) 미헤지 1회차 저장 뒤 새 Job 인스턴스로 다음 회차를 돌리면 HEDGE_BROKEN outbox 행이 1건 생기고, (b) 발송 회차 직후 새 Job 인스턴스로 같은 미헤지 상태를 2회 더 돌려도 HEDGE_BROKEN 행 수가 그대로이며, (c) 기한 경과 회차에 BOX_TIMEOUT 행 1건, 새 Job 다음 회차에 추가 0건이고, (d) BOX_TIMEOUT 을 이미 보낸 에피소드의 닫힘 회차에 이력 기록이 실패하고 다음 회차에 재진입하면 그 회차 BOX_TIMEOUT 행 수가 그대로다 | D20, 이슈 수용기준 4·5, 설계 L12(d 는 codex 리뷰) | `요구`·`리뷰` | T1 | `신규테스트` `io.premiumspread.application.job.PositionGuardAlertIntegrationTest` | `./gradlew :apps:batch:integrationTest --tests io.premiumspread.application.job.PositionGuardAlertIntegrationTest --offline` | exit 0 |
| AC4 | `JdbcAccountPnlAlertStore.save` 가 guard 5필드를 저장·`load` 로 같은 값을 돌려주고, 저장된 version 과 다른 expectedVersion 으로 guard 를 바꾼 상태 + outbox 행을 넘기면 false 를 내며 상태 열과 outbox 행 수가 호출 전과 같다 | D20, 이슈 수용기준 6 | `요구` | T1 | `신규테스트` `io.premiumspread.infrastructure.common.persistence.jdbc.accountpnl.JdbcAccountPnlAlertStorePositionGuardIntegrationTest` | `./gradlew :infrastructure:common:integrationTest --tests io.premiumspread.infrastructure.common.persistence.jdbc.accountpnl.JdbcAccountPnlAlertStorePositionGuardIntegrationTest --offline` | exit 0 |
| AC5 | V32 상태 행이 있는 DB 에 V33 을 적용하면 그 행의 `guard_episode_id`·`guard_closed_observed_at` NULL·`unhedged_rounds` 0·두 발송 여부 0 이 되고, `unhedged_rounds = -1` UPDATE 는 CHECK 위반으로 거부된다 | D20 "새 append-only migration", 설계 L1 | `상위` | T1 | `신규테스트` `io.premiumspread.infrastructure.common.migration.V33PositionGuardStateMigrationIntegrationTest` | `./gradlew :infrastructure:common:integrationTest --tests io.premiumspread.infrastructure.common.migration.V33PositionGuardStateMigrationIntegrationTest --offline` | exit 0 |
| AC6 | `JdbcAccountPositionHistoryStore.findOpenEpisode()` 가 OPEN 건이 있으면 그 id·opened_at 을, 닫힌 건만 있거나 없으면 null 을 낸다 | D15 "읽기 포트 추가", S14 | `상위` | T1 | `신규테스트` `io.premiumspread.infrastructure.common.persistence.jdbc.accountpnl.JdbcAccountOpenEpisodeReadIntegrationTest` | `./gradlew :infrastructure:common:integrationTest --tests io.premiumspread.infrastructure.common.persistence.jdbc.accountpnl.JdbcAccountOpenEpisodeReadIntegrationTest --offline` | exit 0 |
| AC7 | `OwnerAlertKind.fromKey("hedge-broken")` 의 기본 경로가 email=false·Discord PNL·HERE, `fromKey("box-timeout")` 가 email=false·Discord PNL·SOUND 다 | D12 | `상위` | T1 | `신규테스트` `io.premiumspread.domain.owneralert.PositionGuardRoutingTest` | `./gradlew :domain:test --tests io.premiumspread.domain.owneralert.PositionGuardRoutingTest --offline` | exit 0 |
| AC8 | 문구: 빗썸만 남은 HEDGE_BROKEN 제목에 `빗썸 현물 즉시 매도 필요`, 바이낸스만 남은 경우 `바이낸스 선물 정리 필요` 가 있고 `빗썸 현물 즉시 매도` 는 없으며, eventKey 가 `account-pnl-hedge-broken-{observedAt ms}`·`account-pnl-box-timeout-{episodeId}-{기한 시작 ms}` 이고, BOX_TIMEOUT 본문의 보유 일수가 `openedAt→observedAt` 의 내림 일수다 | 이슈 문구 "빗썸 현물 즉시 매도 필요", 설계 L9·L10(바이낸스만 남은 분기는 추론) | `추론` | T1 | `신규테스트` `io.premiumspread.domain.accountpnl.PositionGuardContentTest` | `./gradlew :domain:test --tests io.premiumspread.domain.accountpnl.PositionGuardContentTest --offline` | exit 0 |
| AC9 | `AccountPnlMonitorJob` 이 성공 회차에 `AccountOpenEpisodeReadPort` 를 읽어 정책에 넘기고, 포트가 예외를 던진 회차에도 HEDGE_BROKEN 은 판정하되 BOX_TIMEOUT 행은 만들지 않으며 Job 결과는 Success 다 | 설계 L6 | `추론` | T1 | `신규테스트` `io.premiumspread.application.job.accountpnl.AccountPnlMonitorJobPositionGuardTest` | `./gradlew :apps:batch:test --tests io.premiumspread.application.job.accountpnl.AccountPnlMonitorJobPositionGuardTest --offline` | exit 0 |
| AC10 | 설정 배선: `owner-alert.market.box.max-hold-days` 미설정이면 `AccountAlertSettings.maxHoldDays` = 60일, 45 면 45일, 0 이면 컨텍스트 기동 실패이고, Job 에 열린 에피소드 포트 bean 이 주입되며, `account-pnl-monitor.position-history.enabled=false` 면 주입되지 않는다 | D17 키, 설계 L7·L13 | `상위` | T1 | `신규테스트` `io.premiumspread.config.AccountPnlMonitorPositionGuardWiringTest` | `./gradlew :apps:batch:test --tests io.premiumspread.config.AccountPnlMonitorPositionGuardWiringTest --offline` | exit 0 |

**기준 개수**: 10개

**분할하지 않는 이유**: 상위 설계가 2-D 를 한 이슈로 배정했고(design §6), 10개 중 AC4~AC6·AC10 은 저장·읽기·배선 경계마다 하나씩이라 따로 떼면 각 PR 이 혼자서는 동작하는 기능을 내지 못한다(상태 열만 있고 판정이 없거나, 판정만 있고 저장이 없음). AC1·AC2 를 나눈 것은 판정 대상(헤지/기한)이 독립이라서다.

**티어 강등 사유**: 없음 (전부 T1)

## 회귀 방어선

| # | 지켜야 할 동작 | 검증 명령 |
|---|---|---|
| R1 | 모듈 경계·기존 단위 테스트 | `./gradlew test architectureTest --parallel --offline` |
| R2 | migration 번호 유일성·destructive SQL gate | `./gradlew :infrastructure:common:verifyMigrations --offline` |
| R3 | 기존 계좌 알림·이력·Flyway 소유 통합 테스트 | `./gradlew :infrastructure:common:integrationTest :apps:batch:integrationTest --offline` |
| R4 | 정본 문서 검사 | `bash docs/check-documentation.sh` |

## 증거 로그

> 구현 중 append only.

### AC1
- 2026-12-01 · base commit a82c6ce · `./gradlew :domain:test --tests io.premiumspread.domain.accountpnl.PositionGuardHedgeBrokenTest --offline`
- RED(정책 stub = 상태 그대로·알림 0건): `PositionGuardHedgeBrokenTest > 미헤지 1회차는 알림이 없고 2회차에 HEDGE_BROKEN 1건 ... FAILED` 외 7건, AssertionFailedError (10개 중 8 실패; 실패 회차·수동 불변·toString 은 stub 으로도 통과)
- GREEN: `PositionGuardPolicy.decide` 구현 후 10개 전부 통과, exit 0

### AC2
- 2026-12-01 · base commit a82c6ce · `./gradlew :domain:test --tests io.premiumspread.domain.accountpnl.PositionGuardBoxTimeoutTest --offline`
- RED: `기한 1ms 전은 0건이고 정각은 BOX_TIMEOUT 1건이다() FAILED` 등 5건 AssertionFailedError (8개 중 5 실패; 0건 기대 3개는 stub 으로도 통과)
- GREEN: 8개 전부 통과, exit 0

### AC7
- 2026-12-01 · base commit a82c6ce · `./gradlew :domain:test --tests io.premiumspread.domain.owneralert.PositionGuardRoutingTest --offline`
- RED(행을 placeholder 경로 PNL 없음 으로 둠): `hedge-broken 기본 경로는 메일 없이 PNL here 다() FAILED`, `box-timeout ... FAILED` AssertionFailedError
- GREEN: HEDGE_BROKEN(PNL·HERE)·BOX_TIMEOUT(PNL·SOUND) 로 고친 뒤 2개 통과. 종류 목록을 세는 기존 `OwnerAlertRoutingTest` 는 두 종류를 더해 갱신

### AC8
- 2026-12-01 · base commit a82c6ce · `./gradlew :domain:test --tests io.premiumspread.domain.accountpnl.PositionGuardContentTest --offline`
- RED(문구 stub = 빈 문자열): 5개 전부 AssertionFailedError (PositionGuardContentTest.kt:32·46·60·69 …)
- GREEN: `PositionGuardContent` 구현 후 5개 통과. 전체 `./gradlew :domain:test --offline` 762개 통과·실패 0, `./gradlew architectureTest --offline` 성공

### AC4
- 2026-12-02 · base commit d81a5f7 · `./gradlew :infrastructure:common:integrationTest --tests '*JdbcAccountPnlAlertStorePositionGuardIntegrationTest' --offline --no-daemon`
- RED(store 가 guard 열을 안 읽고 안 씀): `guard 5필드를 저장하고 같은 값으로 읽는다() FAILED` AssertionFailedError (:45), `version 이 다르면 guard 열도 outbox 행도 호출 전과 같다() FAILED` (:64) — 2개 실패
- GREEN: store load/insert/update 에 5열 추가 후 2개 통과. `:infrastructure:common:integrationTest :infrastructure:common:verifyMigrations` 전체 BUILD SUCCESSFUL

### AC5
- 2026-12-02 · base commit d81a5f7 · `./gradlew :infrastructure:common:integrationTest --tests '*V33PositionGuardStateMigrationIntegrationTest' --offline --no-daemon`
- RED(V33 없음): `V32 상태의 기존 행에 latest 를 적용하면 guard 열은 기본값이고 ... FAILED`(:33, applied versions 에 33 없음), `unhedged_rounds 에 음수를 넣으면 CHECK 위반으로 거부된다() FAILED`(:55)
- GREEN: `V33__add_position_guard_state.sql` 추가 후 2개 통과

### AC6
- 2026-12-02 · base commit d81a5f7 · `./gradlew :infrastructure:common:integrationTest --tests '*JdbcAccountOpenEpisodeReadIntegrationTest' --offline --no-daemon`
- RED(findOpenEpisode stub = null): `OPEN 건이 있으면 그 id 와 opened_at 을 낸다() FAILED` AssertionFailedError (:42). 닫힌 건만·건 없음 2개는 stub 으로도 통과(3개 중 1 실패)
- GREEN: `SELECT id, opened_at ... WHERE status='OPEN'` 구현 후 3개 통과

### AC9
- 2026-12-02 · base commit 10dd18c · `./gradlew :apps:batch:test --tests '*AccountPnlMonitorJobPositionGuardTest' --offline --no-daemon`
- RED(Job 이 포트를 읽어 정책에 넘기는 줄을 null 로 둠): `성공 회차에 열린 에피소드를 읽어 ... BOX_TIMEOUT 행이 생긴다() FAILED`, `포트가 예외를 던져도 HEDGE_BROKEN 은 판정하고 ... FAILED`, `포트 취소 예외는 interrupt 로 되돌리고 ... FAILED` (6개 중 3 실패, 나머지는 포트를 안 읽어도 통과하는 경로)
- GREEN: `readOpenEpisode` 연결(성공 회차만·취소는 interrupt·그 밖 예외는 WARN 후 null) 뒤 6개 통과

### AC10
- 2026-12-02 · base commit 10dd18c · `./gradlew :apps:batch:test --tests '*AccountPnlMonitorPositionGuardWiringTest' --offline --no-daemon`
- RED(설정 미반영·Job 에 포트 null): `설정한 보유 기한이 반영된다() FAILED`, `보유 기한이 0 이면 기동 실패다() FAILED`, `이력 기능이 켜져 있으면 Job 이 열린 에피소드 port 를 받는다() FAILED` (5개 중 3 실패)
- GREEN: `owner-alert.market.box.max-hold-days` → `AccountAlertSettings.maxHoldDays`, 이력 켜짐일 때만 `openEpisodes` 주입, 꺼짐이면 WARN 후 null. `./gradlew :apps:batch:test` 전체 BUILD SUCCESSFUL

### AC3
- 2026-12-02 · base commit 10dd18c · `./gradlew :apps:batch:integrationTest --tests '*PositionGuardAlertIntegrationTest' --offline --no-daemon`
- RED(Job 이 열린 에피소드를 정책에 넘기지 않음): `기한이 지난 회차에 BOX_TIMEOUT 한 건이 나가고 ... FAILED`(PositionGuardAlertIntegrationTest.kt:123), `BOX_TIMEOUT 을 보낸 에피소드의 닫힘 회차 이력 기록이 실패해도 ... FAILED`(:135) — 3개 중 2 실패. HEDGE_BROKEN 시나리오(a)(b)는 포트 없이 판정되어 통과
- GREEN: 연결 후 3개 통과. (d) 는 한 번만 예외를 던지는 이력 store 래퍼로 닫힘 회차 기록을 실패시키고(OPEN 건 유지·guard_closed_observed_at 기록 확인) 재진입 회차에도 BOX_TIMEOUT 행 수가 1 로 유지됨을 확인

## 사람 확인 (T4)

| # | 확인 사항 | 확인자 | 날짜 | 앵커 |
|---|---|---|---|---|

## 변경 요청

| 대상 | 변경 전 | 변경 후 | 사유 | 승인 |
|---|---|---|---|---|

## 최종 판정

```
DoD VERDICT: issue-163-hedge-box-timeout-alert @ <commit SHA>
  수용기준 표:     10개  (T1 10 · T2 0 · T3 0 · T4 0)
  T1/T2 자동:      10개 중 <p>개 PASS
  T3 기록 제출:    0개 중 0건
  T4 사람 확인:    0개 중 0건 완료, 0건 대기
  변경 요청:       0건
  =>
```

### AC3 (리뷰 반영 — (d) 판별력 보강)

```
[리뷰] 2026-12-02 Claude 코드 리뷰 #1: (d) 가 outbox ON DUPLICATE 에 가려 L12 없이도 통과
[보강] 재진입 뒤 box_timeout_sent = 0, 닫힘 관측 시각 + 60일에 BOX_TIMEOUT 행 2건(다른 eventKey) 단정 추가
[RED — 변이] 2026-12-02 deadlineStart 를 항상 episode.openedAt 으로 바꾼 뒤
$ ./gradlew :apps:batch:integrationTest --tests io.premiumspread.application.job.PositionGuardAlertIntegrationTest --offline --no-daemon
PositionGuardAlertIntegrationTest > BOX_TIMEOUT 을 보낸 에피소드의 닫힘 회차 이력 기록이 실패해도 재진입 회차에 BOX_TIMEOUT 이 늘지 않는다() FAILED
BUILD FAILED in 32s
[GREEN] 원복 뒤 같은 명령 + AccountPnlMonitorJobPositionGuardTest·AccountPnlMonitorPositionGuardWiringTest
BUILD SUCCESSFUL in 2m 45s — tests 3/6/5, failures 0
```
