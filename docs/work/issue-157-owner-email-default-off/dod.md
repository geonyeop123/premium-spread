---
feature: 운영자 알림 이메일 기본값 끄기와 기존 알림 경로 재조정 (1-A)
slug: issue-157-owner-email-default-off
status: FROZEN
frozen_at: 2026-12-01 (사용자 계약 승인)
verdict_commit: 69550a3
source: https://github.com/geonyeop123/premium-spread/issues/157 (설계 정본 docs/work/kimp-box-alarm/design.md D1·D3·D4, 이 디렉터리 design.md E1~E8)
---

## 범위

**포함**

- `OwnerAlertKind` 기본 경로 표(email 전부 false, 끈 3종 discord null, 푸시 4종) — E1·E5·E6
- `OwnerAlertRouting.resolve` 메일 대체 규칙(명시적 email=true override 일 때만) — E2, `EMAIL_ONLY` 재정의 — E4
- `owner-alert.email.enabled` 미설정·빈 값 = 꺼짐: infra `OwnerAlertChannelRequirements`, app `OwnerAlertReadiness`·`AccountPnlMonitorEnabledCondition`, `application.yml` — E3
- 계좌 모니터 "채널 없음" WARN 문구 — E7
- runbook 기본값·판정식 서술과 "Discord 설정 필수" 명시 — E8

**제외**

- 회원 구독 메일(`notification.email.*`), 새 알림 종류, 메일 코드·설정 키 삭제, Flyway migration

## 기존 gate 조사

| 찾아본 것 | 있었나 | 쓸 수 있나 |
|---|---|---|
| architecture test | 있음 — root `architectureTest` | 회귀 방어선 R1 |
| lint 규칙 | 있음 — ktlint(`check` 에 연결) | 회귀 방어선 R1(`test` 와 별개, CI quality-gate) |
| custom gradle task | `unitTest`·`architectureTest`·`harnessCheck`·`verifyTestIsolationPolicy` 등 (`build.gradle.kts:130-304`) | R1. 하네스 파일은 바꾸지 않으므로 harnessCheck 는 대상 아님 |
| 기존 테스트 | `OwnerAlertRoutingTest`(기본 경로 표·resolve), `OwnerAlertChannelRequirementsTest`(메일 판정 표), `OwnerAlertDeliveryWiringTest`(readiness 행렬), `AccountPnlMonitorWiringTest`(모니터 기동 조건·WARN), `OwnerMarketSignalJobTest`(b·d), `AccountPnlMonitorJobAccountAlertTest`(급변), `OwnerAlertYamlContractTest`(yml env 연결) | AC1~AC6 의 검증 수단으로 수정·확장 |
| CI job | `.github/workflows/quality-gate.yml` (test·architectureTest·integration·문서 검사) | PR 뒤 R2 |
| 문서 검사 | `docs/check-documentation.sh` | R3 |

## 수용기준

| # | 수용기준 (관찰 가능) | 근거 | 출처 | 티어 | 검증 수단 | 검증 명령 | 통과 조건 |
|---|---|---|---|---|---|---|---|
| AC1 | `OwnerAlertKind.entries` 전수 순회에서 모든 종류의 `defaultRoute.email` 이 false 이고, 종류별 기본 경로가 표(design E1·E5·E6)와 정확히 같다 — PROFIT·POSITION_CHANGED `PNL/SILENT`, REFERENCE_STEP `PNL/SILENT`, LIQUIDATION_PROXIMITY `PNL/HERE`, PREMIUM_SWING·PREMIUM_NEW_EXTREME·NET_PERCENT_SWING discord null, 나머지 11종은 현행 discord 그대로. 메일+Discord 채널에서 override 없이 `resolve(kind) == defaultRoute` 가 전 종류에 성립한다 | D1·D3·D4 | `요구` | T1 | `기존` `io.premiumspread.domain.owneralert.OwnerAlertRoutingTest` (기본 경로 표 테스트 수정 + 전수 email=false 테스트 추가) | `./gradlew :domain:test --tests io.premiumspread.domain.owneralert.* --offline --no-daemon` | exit 0 |
| AC2 | 메일 채널만 있고(Discord 불가) override 가 없으면 모든 종류의 `resolve(kind).email` 이 false 이고, 같은 채널에서 그 종류 override 만 `email=true` 로 바꾸면 true 다. 메일+Discord 채널에서도 override `email=true` 면 email true. `EMAIL_ONLY` 는 모든 종류가 `(true, null)` | D1 대체 규칙, E2·E4 | `요구` (E4 는 `추론`) | T1 | `기존` `io.premiumspread.domain.owneralert.OwnerAlertRoutingTest` (`Discord 가 없으면 … 메일로 간다` 테스트를 반대 단정으로 교체 + override 대조 테스트 추가) | AC1 과 같은 명령 | exit 0 |
| AC3 | 메일+Discord 채널·override 없음에서 PREMIUM_SWING·PREMIUM_NEW_EXTREME 판정 회차(`OwnerMarketSignalJob`)와 NET_PERCENT_SWING 판정 회차(`AccountPnlMonitorJob`)는 그 종류 outbox 행 0개이면서 판정 상태는 저장되고(쿨다운 유지), 같은 시나리오에서 그 종류 override `discordTarget` 만 주면 Discord 행 1개가 생긴다 | D3 | `요구` | T1 | `기존` `io.premiumspread.application.job.ownermarket.OwnerMarketSignalJobTest` (b)(d) 수정·추가, `io.premiumspread.application.job.accountpnl.AccountPnlMonitorJobAccountAlertTest` 급변 테스트 수정·추가 | `./gradlew :apps:batch:test --tests io.premiumspread.application.job.ownermarket.OwnerMarketSignalJobTest --tests io.premiumspread.application.job.accountpnl.AccountPnlMonitorJobAccountAlertTest --offline --no-daemon` | exit 0 |
| AC4 | `owner-alert.email.enabled` 가 미설정·빈 값·공백·`false`·그 밖 값이면 infra `OwnerAlertChannelRequirements.emailEffective` 가 SMTP 켜짐에서도 false 이고 `OwnerAlertProperties.Email.resolvedEnabled()` 도 false 다(`true`·` TRUE ` 만 true). 그때 메일 채널 bean 이 없고 라우팅 `channels.email` 도 false 다 | D1 (S3), E3 | `요구` (`resolvedEnabled` 포함은 `리뷰`) | T1 | `기존` `io.premiumspread.infrastructure.batch.owneralert.OwnerAlertChannelRequirementsTest`·`OwnerAlertChannelConfigurationTest`·`OwnerAlertPropertiesTest` 수정·추가 | `./gradlew :infrastructure:batch:test --tests io.premiumspread.infrastructure.batch.owneralert.* --offline --no-daemon` | exit 0 |
| AC5 | app 쪽 같은 규칙: `owner-alert.email.enabled` 미설정·빈 값이면 (a) `OwnerAlertDeliveryWiringTest` 행렬의 기대값이 `emailRequest == "true"` 기준으로 계산돼 통과하고(SMTP·수신 주소만 있고 Discord 없으면 전달 Job 0개), (b) 계좌 모니터는 SMTP·수신 주소가 있어도 Discord 가 없으면 Job 0개이며 WARN `account-pnl-monitor enabled but no owner alert channel ready; monitor not started` 를 남기고, `owner-alert.email.enabled=true` 를 주면 Job 1개다. (c) `application.yml` 의 `owner-alert.email.enabled` 기본값이 `false` 다 | D1, E3·E7 | `요구` (E7 문구는 `추론`) | T1 | `기존` `io.premiumspread.config.OwnerAlertDeliveryWiringTest`·`io.premiumspread.config.AccountPnlMonitorWiringTest`·`io.premiumspread.config.OwnerAlertYamlContractTest` 수정·추가 | `./gradlew :apps:batch:test --tests io.premiumspread.config.* --offline --no-daemon` | exit 0 |
| AC6 | runbook 에 E8 의 사실 (1)~(5) 가 적힌다. 재현 명령 7개가 통과 조건대로 나온다 | 이슈 범위, E8 | `요구` (`owner-ops-alert.md` 포함은 `추론`, 메일-only 한정·SOUND 서술은 `리뷰`) | T2 | 재현 명령 (아래 표) | 아래 표 G1~G7 | 아래 표 |

**AC6 재현 명령** (각각 단독 실행)

| # | 명령 | 통과 조건 |
|---|---|---|
| G1 | `grep -rn "비었거나" docs/runbooks/owner-market-alert.md docs/runbooks/account-pnl-alert.md docs/runbooks/configuration-profiles.md docs/runbooks/owner-ops-alert.md` | 0행 (옛 "비었거나 true" 판정식 제거) |
| G2 | `grep -n "기본 구성에서는 Discord 설정이 필수" docs/runbooks/account-pnl-alert.md docs/runbooks/owner-market-alert.md` | 두 파일 각 1행 이상 |
| G3 | `grep -n "OWNER_ALERT_EMAIL_ENABLED" docs/runbooks/account-pnl-alert.md` | env 표 행에 ``기본 `false` `` 와 "`true` 일 때만" 이 함께 있다 |
| G4 | `grep -n "_EMAIL=true" docs/runbooks/account-pnl-alert.md docs/runbooks/owner-market-alert.md` | 두 파일 각 1행 이상이고, 그 행(또는 바로 앞 문장)이 메일-only 에 필요한 `OWNER_ALERT_EMAIL_ENABLED=true`·`NOTIFICATION_EMAIL_ENABLED=true`·`ACCOUNT_PNL_ALERT_RECIPIENT` 를 함께 든다 |
| G5 | `grep -n "주지 않으면 SOUND" docs/runbooks/owner-market-alert.md docs/runbooks/account-pnl-alert.md` | 두 파일 각 1행 이상 (끈 3종 재활성화 push) |
| G6 | `grep -n "owner-alert.email.enabled" docs/runbooks/configuration-profiles.md` | 1행 이상, 기본 false 서술 |
| G7 | `grep -n "emailRequested" docs/runbooks/owner-ops-alert.md` | 판정식 행이 "`true` 일 때만 true"(미설정·빈 값 false) |

**기준 개수**: 6개

**분할하지 않는 이유**: (8개 이하)

**티어 강등 사유**

- AC6 → T2: 문서 문구는 실행 가능한 산출물이 없다. `check-documentation.sh` 는 링크·형식만 검사해 서술 내용을 재지 못한다. codex 스펙 리뷰 #3 은 문서 검사 스크립트 신설을 권했으나, 일회성 문구 검사를 저장소 gate 로 고정하면 이후 문구 수정마다 스크립트를 함께 고쳐야 해 유지 비용이 이득보다 크다고 판단했다. 대신 사실별 재현 명령 G1~G7 로 판별력을 높이고 사람이 복붙해 확인한다.

## 회귀 방어선

| # | 지켜야 할 동작 | 검증 명령 |
|---|---|---|
| R1 | 전체 unit·architecture test (이슈 수용기준 `./gradlew test architectureTest`) | `./gradlew test architectureTest --parallel --offline --no-daemon` |
| R2 | batch 통합 테스트(Discord 레이아웃 등 owner 알림 경로) | `./gradlew :apps:batch:integrationTest --offline --no-daemon` |
| R3 | 정본 문서 검사 | `bash docs/check-documentation.sh` |

## 증거 로그

> 구현 중 append only.

### 작성 시점 실행 (2026-12-01, base `e891c38`, 테스트 수정 전)

```
[기준선] AC1·AC2 명령 exit 0 / AC4 명령 exit 0 / AC3 명령 exit 0 / AC5 명령 exit 0
  — 명령이 실제로 대상 테스트를 실행함을 확인. 처음 offline 실행은 Gradle 캐시에 lock 된 테스트 의존성
    (spring-boot-testcontainers 3.5.16, kotlin-test-junit5 2.0.20, mockito-core 5.14.0)이 없어 BUILD FAILED → 한 번
    온라인으로 받은 뒤 offline 재실행 exit 0. 테스트 수정 뒤의 RED 는 구현 단계에서 붙인다.

[RED] AC6
$ grep -rn "비었거나" docs/runbooks/owner-market-alert.md docs/runbooks/account-pnl-alert.md docs/runbooks/configuration-profiles.md docs/runbooks/owner-ops-alert.md
docs/runbooks/account-pnl-alert.md:32 / :79 / :87, docs/runbooks/owner-ops-alert.md:68  (4행, exit 0 — 기대는 0행)
$ grep -rn "Discord 설정" docs/runbooks/account-pnl-alert.md docs/runbooks/owner-market-alert.md
(0행, exit 1 — 기대는 두 파일 각 1행 이상)
```

```
[RED] AC6 G1~G7 (codex 스펙 리뷰 반영 뒤, 같은 base)
G1 4행(기대 0) · G2 0행(기대 파일당 1+) · G3 env 표 행이 "기본 `true`"(기대 false) · G4 1행·한 파일만(기대 두 파일)
G5 0행 · G6 0행 · G7 판정식 행이 "비었거나 없으면 true"(기대 true 일 때만)
```

### 구현 중 RED (구현자 보고서 `.superpowers/sdd/plan/task-*-report.md` 에서 옮김)

```
[RED] AC1·AC2 (Task 1, 테스트 수정 뒤 main 수정 전)
$ ./gradlew :domain:test --tests 'io.premiumspread.domain.owneralert.*' --offline --no-daemon
54 tests, 13 failed — 기본 경로 표·전수 email=false·Discord 없음 메일 0·override 대조 단정이 옛 값으로 실패

[RED] AC4 (Task 2)
$ ./gradlew :infrastructure:batch:test --tests 'io.premiumspread.infrastructure.batch.owneralert.*' --offline --no-daemon
21 tests, 5 failed — 메일 판정 표·ready·emailRequested·Email.resolvedEnabled·채널 구성(미설정 = 꺼짐 단정)

[RED] AC5 (Task 3, 테스트 수정 뒤 main 수정 전)
$ ./gradlew :apps:batch:test --tests 'io.premiumspread.config.*' --offline --no-daemon
15 failed — yml 기본값 계약, 64조합 readiness 행렬, 새 WARN 문구, 메일 요청 없음 → Job 0개
```

```
[RED] AC3 (2026-12-01, HEAD 69550a3 에서 domain OwnerAlertRouting.kt 만 e891c38 버전으로 임시 교체 → 실행 → git checkout 원복)
$ ./gradlew :apps:batch:test --tests io.premiumspread.application.job.ownermarket.OwnerMarketSignalJobTest --tests io.premiumspread.application.job.accountpnl.AccountPnlMonitorJobAccountAlertTest --offline --no-daemon
36 tests completed, 10 failed — (b) 급등 기본 경로 꺼짐 행 0, (d) 24h 신고가 행 0, (d') override SOUND, (f) 요약 Discord 1행·메일 없음,
  `같은 시간 안에 0_5퍼센트p … 행 없이 상태만 저장한다`, `빗썸만 바뀐 수동 회차는 Discord 무음으로만…` 등
  (Job 테스트는 Task 1 의 domain 변경 뒤에 작성돼 구현 순서상 RED 가 없었으므로, 옛 라우팅에 대해 실패함을 사후 확인했다)
```

### GREEN (2026-12-01, HEAD `69550a3`)

```
$ ./gradlew :domain:test --tests 'io.premiumspread.domain.owneralert.*' --offline --no-daemon            → exit 0 BUILD SUCCESSFUL (AC1·AC2)
$ ./gradlew :apps:batch:test --tests …OwnerMarketSignalJobTest --tests …AccountPnlMonitorJobAccountAlertTest --offline --no-daemon → exit 0 (AC3)
$ ./gradlew :infrastructure:batch:test --tests 'io.premiumspread.infrastructure.batch.owneralert.*' --offline --no-daemon → exit 0 (AC4)
$ ./gradlew :apps:batch:test --tests 'io.premiumspread.config.*' --offline --no-daemon                    → exit 0 (AC5)
AC6 G1 0행(exit 1) · G2 account 2행/market 1행 · G3 account-pnl-alert.md:41 "기본 `false`. `true`(대소문자·앞뒤 공백 무관) 일 때만 켜지고…"
    · G4 market 4행/account 10행(메일-only 조건 4개 함께) · G5 market 1행/account 2행 · G6 configuration-profiles.md:19 · G7 owner-ops-alert.md:68 "trim 후 equalsIgnoreCase("true") 일 때만 true"
R1 $ ./gradlew test architectureTest --parallel --offline --no-daemon → exit 0 BUILD SUCCESSFUL
R2 $ ./gradlew :apps:batch:integrationTest --offline --no-daemon → exit 0 BUILD SUCCESSFUL (구현자 실행 126 tests)
R3 $ bash docs/check-documentation.sh → exit 0 "documentation check passed (20 files, 15 required paths)"
ktlint: 로컬 bootstrap 이 CI 전용(네트워크 가드)이라 미실행 → PR CI `5. ktlint + detekt` 가 판정. 최종 리뷰어가 ktlint 1.8.0 으로 찾은
  위반 2건(OwnerMarketAlertIntegrationTest.kt:300 공백 줄)은 69550a3 에서 제거.
```

## 사람 확인 (T4)

없음.

## 변경 요청

| 대상 | 변경 전 | 변경 후 | 사유 | 승인 |
|---|---|---|---|---|

## 최종 판정

```
DoD VERDICT: issue-157-owner-email-default-off @ 69550a3
  수용기준 표:     6개  (T1 5 · T2 1 · T3 0 · T4 0)
  T1/T2 자동:      6개 중 6개 PASS
  T3 기록 제출:    0개 중 0건
  T4 사람 확인:    0개 중 0건 완료, 0건 대기
  변경 요청:       0건
  => VERIFIED
```

`69550a3` 뒤 커밋은 문서(`docs/work/**`, runbook·`.ai` 동기화)뿐이다. ktlint·detekt 는 PR CI 가 판정한다.

**사람 확인이 필요한 항목**

- 없음 (AC6 은 T2 — 위 G1~G7 재현 명령을 복붙해 확인할 수 있다)
