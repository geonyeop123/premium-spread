---
feature: 박스권 시간당 알람 — 매 정시 김프 박스 위치·기준선 거리·직전 1시간·손익
slug: issue-185-box-hourly-alert
status: FROZEN
frozen_at: 2026-12-03 (승인: 사용자 계약 승인 회신 "이대로 승인" — 00시 회차 '박스 없음' 확정)
verdict_commit: 70327db
source: https://github.com/geonyeop123/premium-spread/issues/185 · 이 디렉터리 design.md D1~D12
---

## 범위

**포함**

- domain: `OwnerAlertKind.BOX_HOURLY`(MARKET·SILENT), `MarketKeys.boxHourly`, 순수 정책 `BoxHourlyPolicy`(due·ready·직전 1시간 OHLC·decide), `MarketNotice.BoxHourly`와 eventKey·본문(`OwnerMarketAlertContent`)
- apps:batch: `OwnerMarketSignalJob` 시간당 판정(박스 기능이 켜졌을 때만), `application.yml` `owner-alert.routes.box-hourly.*`
- 문서: `docs/runbooks/owner-market-alert.md`(알림 표·라우팅·노출 범위·한계), `docs/runbooks/account-pnl-alert.md` override 종류 목록, `.ai/PROJECT_STATUS.md`

**제외** *(명시적으로 하지 않는 것)*

- Flyway migration — 상태는 기존 `owner_market_alert_state.last_notified_at`을 재사용한다(design D3)
- 이메일·모바일 푸시 기본 활성, 야간 생략, 발송 시간대 설정
- 일일 요약과의 병합·생략(D12), 기존 박스 신호·극단·요약·PNL 정시 보고 동작 변경
- 00시 회차의 전날 박스 대체(D7 — 다른 날짜 박스로 보정하지 않는다)
- 웹 화면

## 기존 gate 조사

| 찾아본 것 | 있었나 | 쓸 수 있나 |
|---|---|---|
| architecture test | 있음 — root `architectureTest`(모듈 의존·import·bytecode 경계) | 예 — Job·domain 경계 회귀 |
| lint 규칙 | 있음 — ktlint·detekt(CI `quality-gate.yml`) | 회귀로만 |
| custom gradle task | 있음 — `verifyMigrations`, `verifyTestIsolationPolicy`, `harnessCheck` | migration·하네스를 건드리지 않아 대상 아님 |
| CI job | 있음 — `.github/workflows/quality-gate.yml` | 회귀로 사용 |
| 기존 계약 테스트 | 있음 — `OwnerAlertYamlContractTest`(yml `routes` key 집합 = `OwnerAlertKind`, 종류별 env 연결) | 예 — 라우팅 env 누락을 회귀로 잡는다(R2) |
| 기존 테스트 클래스 | 있음 — `OwnerMarketAlertContentTest`, `OwnerAlertRoutingTest`, `OwnerMarketSignalJobTest`(fake), `OwnerMarketBoxSignalIntegrationTest`(실제 MySQL·outbox base) | 앞의 셋은 메서드 추가, 통합은 같은 base로 새 클래스 |

## 수용기준

공통 표본: zone `Asia/Seoul`, pair `btc-bithumb-binance`, 박스 low 0.0·P30 1.0·P50 1.5·P80 2.0·high 3.0.

| # | 수용기준 (관찰 가능) | 근거 | 출처 | 티어 | 검증 수단 | 검증 명령 | 통과 조건 |
|---|---|---|---|---|---|---|---|
| AC1 | `BoxHourlyPolicy`가 — **due**: lastNotifiedAt null → 참, 13:00:30에 보냈고 now 13:59:59 → 거짓, now 14:00:00 → 참, 10:00:30에 보냈고 now 14:00:30 → 참. **ready**: now 14:00:10에 13:59 분봉이 없으면 거짓·있으면 참, 13:59 분봉 없이 14:04:59 → 거짓·14:05:00 → 참. **직전 1시간**: `[13:00,14:00)` 분봉 60개면 시가 = 13:00 봉 open·고가 = 최대 high·저가 = 최소 low·종가 = 13:59 봉 close이고 12:59·14:00 봉은 포함하지 않는다. 48개면 값이 있고 47개면 null이다. **decide**: 10:00:30 이후 처음 14:00:30에 부르면 notice 1건(hour = 14:00 KST)과 lastNotifiedAt = now 상태 1건을 낸다 | D3·D5·D6, 이슈 "정시 1회·늦게 깨도 1건" | `요구` | T1 | `신규테스트` `io.premiumspread.domain.ownermarket.BoxHourlyPolicyTest` | `./gradlew :domain:test --tests io.premiumspread.domain.ownermarket.BoxHourlyPolicyTest --offline` | exit 0 |
| AC2 | `BoxHourly` 본문(Discord·메일): 제목 `📦 박스 정시 보고 14:00`, footer `매시 정각 발송 · 대상 13:00 ~ 14:00 KST`, eventKey `owner-market.btc-bithumb-binance.box-hourly.{14:00 KST epochSecond}`. 현재 김프 1.25면 위치 `약 P40 (+1.25%)`, 거리 P30 `+0.25%p`·P50 `-0.25%p`·P80 `-0.75%p`·30일 최고 `-1.75%p`·30일 최저 `+1.25%p`. 직전 1시간 시·고·저·종이 나온다. 보유 중이면 순수익률·순손익·보유 기간(`N일 (MM/dd 진입)`)이 나온다. 결측 표기: 박스 null → `박스 없음`, 현재 김프 null → 위치·거리 `확인 불가`, 직전 1시간 null → `직전 1시간 집계 부족`, 손익 Unavailable → `없음`, NoPosition → `포지션 없음`이고 보유 기간 줄이 없다 | D4·D8·D9·D11, 이슈 본문 4블록 | `요구` | T1 | `신규테스트` `io.premiumspread.domain.ownermarket.OwnerMarketAlertContentTest` (기존 클래스에 메서드 추가) | `./gradlew :domain:test --tests io.premiumspread.domain.ownermarket.OwnerMarketAlertContentTest --offline` | exit 0 |
| AC3 | `OwnerMarketSignalJob`(fake 저장소, 박스 기능 켬)을 14:00:30에 돌리면(13:59 분봉·박스·현재 김프·손익·열린 에피소드 있음) `BOX_HOURLY` notice 1건이 박스·현재 김프·직전 1시간·손익·opened_at을 담고 `box-hourly` 상태가 저장된다. 14:01:00에 다시 돌리면 `BOX_HOURLY` 0건이다. 박스·손익·열린 에피소드 읽기 중 하나라도 예외면 그 회차 `BOX_HOURLY` 0건·`box-hourly` 상태 미기록이고, 다음 회차(읽기 정상)에 1건이다. 박스 기능이 꺼져 있으면(`boxSignal` null) `BOX_HOURLY` 0건이고 `box-hourly` key를 읽지 않는다 | D2·D10, 이슈 AC "박스 읽기 예외 시 보류", "박스 기능 꺼짐" | `요구` | T1 | `신규테스트` `io.premiumspread.application.job.ownermarket.OwnerMarketSignalJobTest` (기존 클래스에 메서드 추가) | `./gradlew :apps:batch:test --tests io.premiumspread.application.job.ownermarket.OwnerMarketSignalJobTest --offline` | exit 0 |
| AC4 | 실제 MySQL 통합 회차(기본 라우팅, Discord 켬)에서 14:00:30 회차 뒤 `BOX_HOURLY` outbox 행이 DISCORD·MARKET·SILENT로 1개이고 EMAIL 행은 0개다. 14:30:00 회차 뒤에도 1개, 15:00:30 회차 뒤에는 2개다 | D1·D3·D4, 이슈 AC "같은 시간 재실행 0건·다음 시간 1건" | `요구` | T1 | `신규테스트` `io.premiumspread.application.job.OwnerMarketBoxHourlyIntegrationTest` | `./gradlew :apps:batch:integrationTest --tests io.premiumspread.application.job.OwnerMarketBoxHourlyIntegrationTest --offline` | exit 0 |
| AC5 | `OwnerAlertKind.BOX_HOURLY` 기본 경로가 email=false·MARKET·SILENT이고 `fromKey("box-hourly")`가 그 종류를 돌려준다 | D1, 이슈 AC "라우팅 기본값" | `요구` | T1 | `신규테스트` `io.premiumspread.domain.owneralert.OwnerAlertRoutingTest` (기존 클래스에 메서드 추가) | `./gradlew :domain:test --tests io.premiumspread.domain.owneralert.OwnerAlertRoutingTest --offline` | exit 0 |

**기준 개수**: 5개

**분할하지 않는 이유**: 해당 없음(8개 이하)

**티어 강등 사유**: 없음 (전부 T1)

## 회귀 방어선

| # | 지켜야 할 동작 | 검증 명령 |
|---|---|---|
| R1 | 이슈 AC의 전체 gate(기존 시장 신호·박스 신호·극단·요약 포함) | `./gradlew test architectureTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon` |
| R2 | yml `owner-alert.routes` key 집합 = `OwnerAlertKind`, 종류별 env(`OWNER_ALERT_BOX_HOURLY_*`) 연결 — 이슈 AC "env override" | `./gradlew :apps:batch:test --tests io.premiumspread.config.OwnerAlertYamlContractTest --offline` |
| R3 | 정본 문서 검사(runbook 변경) | `bash docs/check-documentation.sh` |

## 증거 로그

> 구현 중 append only. 지우거나 고쳐 쓰지 말 것.

### 기준선 (Gate 1 작성 시점, 구현 전)

```
[BASELINE] 2026-12-03 b1fd78f
$ ./gradlew :domain:test --tests io.premiumspread.domain.ownermarket.OwnerMarketAlertContentTest --tests io.premiumspread.domain.owneralert.OwnerAlertRoutingTest --offline -q
exit 0
$ ./gradlew :apps:batch:test --tests io.premiumspread.application.job.ownermarket.OwnerMarketSignalJobTest --tests io.premiumspread.config.OwnerAlertYamlContractTest --offline -q
exit 0
(BoxHourlyPolicyTest·OwnerMarketBoxHourlyIntegrationTest 는 아직 없다 — RED 는 테스트 작성 직후 기록)
```

> RED 방식 메모: Task 2-3(AC1·AC2)과 Task 1(AC5)은 테스트를 먼저 썼지만 첫 실패가 컴파일 실패(심볼 없음)여서 RED 로 인정하지 않는다.
> 대신 구현 완료 뒤 **프로덕션 코드를 한 곳 변형**해 기대한 단언으로 실패하는지 확인하고 원복했다(변형 RED). AC4 의 Task 5 보고서에 있던
> "테스트 기대값 변형"은 구현 결함 검출을 보이지 못하므로 프로덕션 변형으로 다시 받았다.

### AC1

```
[RED·변형] 2026-12-03 70327db + BoxHourlyPolicy.due 의 `<` 를 `<=` 로 변형
$ ./gradlew :domain:test --tests io.premiumspread.domain.ownermarket.BoxHourlyPolicyTest --offline
BoxHourlyPolicyTest > due 는 같은 시간 안이면 거짓이고 정시가 되면 참이다() FAILED
    org.opentest4j.AssertionFailedError at BoxHourlyPolicyTest.kt:42   (13:00:30 발송·now 13:59:59 → 기대 false, 실제 true)
9 tests completed, 1 failed — BUILD FAILED (변형 원복)

[GREEN] 2026-12-03 70327db
$ ./gradlew test architectureTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon   (R1 에 포함)
BUILD SUCCESSFUL in 2m 10s — BoxHourlyPolicyTest 9/9
```

### AC2

```
[RED·변형] 2026-12-03 70327db + 본문 core "박스 정시 보고" → "박스 보고" 변형
$ ./gradlew :domain:test --tests io.premiumspread.domain.ownermarket.OwnerMarketAlertContentTest --offline
OwnerMarketAlertContentTest > 박스 정시 보고 golden() FAILED
    expected: "[시장] 박스 정시 보고 14:00 (BTC)"  but was: "[시장] 박스 보고 14:00 (BTC)"
21 tests completed, 1 failed — BUILD FAILED (변형 원복)

[GREEN] 2026-12-03 70327db — R1 전체 gate BUILD SUCCESSFUL
```

### AC3

```
[RED] 2026-12-03 2478868 (Task 4, 구현 전 테스트 선작성)
$ ./gradlew :apps:batch:test --tests io.premiumspread.application.job.ownermarket.OwnerMarketSignalJobTest --offline
새 테스트 4건 FAILED — AssertionError: 시간당 행 0건 / 재시도 뒤 1건 아님. (boxSignal null 테스트는 원래 통과 — 동작 부재 확인용)
[RED·변형] 2026-12-03 5a576f2 — Job 의 `ready` 조건 제거 시 ready 가드 테스트 1건 FAILED (50 tests, 1 failed), 원복

[GREEN] 2026-12-03 70327db — R1 전체 gate BUILD SUCCESSFUL (OwnerMarketSignalJobTest 50/50)
```

### AC4

```
[RED·변형] 2026-12-03 70327db + OwnerAlertKind.BOX_HOURLY 기본 push SILENT → SOUND 변형
$ ./gradlew :apps:batch:integrationTest --tests io.premiumspread.application.job.OwnerMarketBoxHourlyIntegrationTest --offline
OwnerMarketBoxHourlyIntegrationTest > AC4 ... FAILED
    expected: "SILENT"  but was: "SOUND"   (실제 MySQL outbox 행 discord_push)
BUILD FAILED (변형 원복)

[GREEN] 2026-12-03 70327db — R1 전체 gate(:apps:batch:integrationTest 포함) BUILD SUCCESSFUL
```

### AC5

```
[RED·변형] 2026-12-03 70327db + 같은 변형(SILENT → SOUND)
$ ./gradlew :domain:test --tests io.premiumspread.domain.owneralert.OwnerAlertRoutingTest --offline
OwnerAlertRoutingTest > BOX_HOURLY 기본 경로는 메일 없이 market 무음이고 box-hourly key 로 되돌아온다() FAILED
OwnerAlertRoutingTest > 종류 목록과 기본 경로는 설계 표와 같다() FAILED
17 tests completed, 2 failed — BUILD FAILED (변형 원복)

[GREEN] 2026-12-03 70327db — R1 전체 gate BUILD SUCCESSFUL
```

### 회귀 방어선

```
[R1] 2026-12-03 70327db
$ ./gradlew test architectureTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon
BUILD SUCCESSFUL in 2m 10s · 71 actionable tasks · exit 0 · 결과 XML 합계 tests=2205 failures=0 errors=0 skipped=0
[R2] OwnerAlertYamlContractTest — R1 의 :apps:batch:test 에 포함, 통과
[R3] 2026-12-03 70327db
$ bash docs/check-documentation.sh
documentation check passed (20 files, 15 required paths) · exit 0
```

## 사람 확인 (T4)

| # | 확인 사항 | 확인자 | 날짜 | 앵커 |
|---|---|---|---|---|

## 변경 요청

| 대상 | 변경 전 | 변경 후 | 사유 | 승인 |
|---|---|---|---|---|

## 최종 판정

```
DoD VERDICT: issue-185-box-hourly-alert @ 70327db
  수용기준 표:     5개  (T1 5 · T2 0 · T3 0 · T4 0)
  T1/T2 자동:      5개 중 5개 PASS
  T3 기록 제출:    0개 중 0건
  T4 사람 확인:    0개 중 0건 완료, 0건 대기
  변경 요청:       0건
  => VERIFIED
```

**사람 확인이 필요한 항목**

- 없음. (운영 배포 후 market 채널에 정시 보고가 실제로 오는지는 DoD 밖의 배포 확인이다.)
