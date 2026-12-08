---
feature: 계정 알림 매수김프 분모를 현재 국내가로
slug: issue-192-entry-premium-denominator
status: FROZEN
frozen_at: 2026-12-08
verdict_commit: 433f430b
source: https://github.com/geonyeop123/premium-spread/issues/192
---

## 범위

**포함**

- 매수김프 = `(K0 − F0·E) ÷ K × 100` (HOLDING: `AccountPnlBreakdown.of`, FLAT: `PositionObservation.flat`)
- 차이(현김프 − 매수김프)가 gross 손익과 반대 부호를 내지 않음
- ReferenceStep 단계 판정이 새 차이로 동작
- 평단 0 → 계산 불가(null) 계약 보존
- runbook 에 정의 변경 시점 기록

**제외**

- 순손익·순수익률 계산, 30일 박스·시장 김프(`premium_minute`), 과거 `entry_premium_percent` 행 재계산
- `Tracking.premiumRateDelta`, 알림 라벨 변경, ReferenceStep 상태 초기화

## 기존 gate 조사

| 찾아본 것 | 있었나 | 쓸 수 있나 |
|---|---|---|
| architecture test | 있음 `./gradlew architectureTest` | 회귀 방어선(R2). domain 에 새 의존 없음 |
| lint 규칙 | ktlint/detekt 는 `check` 경로 | 회귀 방어선 범위 밖(CI quality-gate 가 돈다) |
| custom gradle task | `:domain:test` (JUnit), `harnessCheck`(하네스 파일만), `docs/check-documentation.sh`(정본 문서) | `:domain:test` 를 AC 검증 수단으로, 문서 검사를 R3 로 |
| CI job | `.github/workflows/quality-gate.yml` | PR 에서 같은 task 를 돈다 |

## 수용기준

| # | 수용기준 (관찰 가능) | 근거 | 출처 | 티어 | 검증 수단 | 검증 명령 | 통과 조건 |
|---|---|---|---|---|---|---|---|
| AC1 | 실측 입력(K0 99,467,733 / F0 73,610 / K 64,333,000 / F 47,594.1 / E 1,323.2, 수량 0.15)으로 만든 HOLDING `AccountPnlBreakdown` 이 매수김프 3.21, 현김프 2.11, 차이 −1.10 을 낸다 | 이슈 AC1 | `요구` | T1 | `신규테스트` `io.premiumspread.domain.accountpnl.AccountPnlBreakdownTest` (실측 메서드 추가) | `./gradlew :domain:test --tests io.premiumspread.domain.accountpnl.AccountPnlBreakdownTest --offline` | exit 0 |
| AC2 | K = K0 이면 `HedgeQuote.entryPremiumPercent(K0, F0, E, K)` 가 `premiumPercent(K0, F0, E)` 와 같은 값을 낸다 | 이슈 AC2 (F = F0 는 매수김프에 영향 없음) | `요구` | T1 | `신규테스트` `io.premiumspread.domain.accountpnl.HedgeQuoteTest` | `./gradlew :domain:test --tests io.premiumspread.domain.accountpnl.HedgeQuoteTest --offline` | exit 0 |
| AC3 | 고정 seed 무작위 입력 1,000건(수량 동일 헤지)에서 `AccountPnlBreakdown` 의 차이와 `grossKrw` 가 반대 부호를 내지 않고, 스프레드 변화가 정확히 0 인 입력에서 차이가 0 이다 | 이슈 AC3. 반올림 때문에 "부호 완전 일치" 대신 반대 부호 없음(design D5) | `요구` | T1 | `신규테스트` `io.premiumspread.domain.accountpnl.AccountPnlBreakdownTest` (성질 메서드 추가) | `./gradlew :domain:test --tests io.premiumspread.domain.accountpnl.AccountPnlBreakdownTest --offline` | exit 0 |
| AC4 | 실측 입력의 reference(FLAT) 관측이 매수김프 3.21·차이 −1.10 을 내고, level 0 상태에서 `ReferenceStepPolicy.decide`(폭 0.5) 가 DOWN level −2 알림을 낸다 | 이슈 AC4 | `요구` | T1 | `신규테스트` `io.premiumspread.domain.accountpnl.ReferenceStepPolicyTest` (실측 메서드 추가) | `./gradlew :domain:test --tests io.premiumspread.domain.accountpnl.ReferenceStepPolicyTest --offline` | exit 0 |
| AC5 | runbook `docs/runbooks/account-pnl-alert.md` 의 `포지션 이력` 절에 `entry_premium_percent` 분모가 바뀐 날짜와 #192 가 적혀 있다 | 이슈 AC5 | `요구` | T2 | `기존` `docs/runbooks/account-pnl-alert.md` | `grep -n "#192" docs/runbooks/account-pnl-alert.md` | `포지션 이력` 절 행 번호(725 이후)에 `entry_premium_percent`·날짜를 포함한 행이 1건 이상 |

**기준 개수**: 5개

**분할하지 않는 이유**: 해당 없음(8개 이하)

**티어 강등 사유**

- AC5 → T2: 문서 문장의 존재 확인이다. 이것만을 위한 검사 스크립트는 그 자체가 검증 대상이 되므로 만들지 않는다. 사람이 grep 출력으로 재현한다.

## 검사 산출물

해당 없음.

## 회귀 방어선

| # | 지켜야 할 동작 | 검증 명령 |
|---|---|---|
| R1 | 평단 0 이면 `holdingOrNull`·`flat` 이 예외 없이 null (design D3), 알림 문구·ReferenceStep 기존 테스트 | `./gradlew :domain:test --offline` |
| R2 | 모듈 경계 | `./gradlew architectureTest --offline` |
| R3 | 정본 문서 검사 | `bash docs/check-documentation.sh` |
| R4 | 전체 스위트(완료 직전 1회) | `./gradlew test architectureTest :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest :apps:api:integrationTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon` |

## 증거 로그

> 구현 중 append only.

### 기준선 (계약 작성 시점, 2026-12-08)

```
[기준선] 2026-12-08 dev 0f840ad6
$ ./gradlew :domain:test --tests ...AccountPnlBreakdownTest --tests ...HedgeQuoteTest --tests ...ReferenceStepPolicyTest --offline -q
(출력 없음, 통과 — 신규 메서드 추가 전)
$ grep -n "#192" docs/runbooks/account-pnl-alert.md
(0건, exit 1) → AC5 RED
```

### AC1 · AC3 · AC4 (T1)

```
[RED] 2026-12-08 구현 전 (HedgeQuote.entryPremiumPercent 를 옛 식에 위임하는 stub 상태)
- AccountPnlBreakdownTest 실측: expected 3.21 but was 2.08            (AC1)
- AccountPnlBreakdownTest 스프레드 변화 0: expected 0 but was 0.74     (AC3)
- AccountPnlBreakdownTest 무작위 성질: gross>0 인데 gap=-14.80         (AC3)
- ReferenceStepPolicyTest 실측 FLAT: expected 3.21 but was 2.08        (AC4)
(옛 식 2.08 은 이슈 본문의 2.18 과 다르다 — 이슈 표의 시스템 값은 다른 환율 시점 값으로 보이며 AC 기대값 3.21/2.11/−1.10 과는 무관)

[GREEN] 2026-12-08 433f430b
$ ./gradlew :domain:test --tests io.premiumspread.domain.accountpnl.AccountPnlBreakdownTest --offline   → exit 0
$ ./gradlew :domain:test --tests io.premiumspread.domain.accountpnl.ReferenceStepPolicyTest --offline   → exit 0
```

### AC2 (T1)

```
[RED 해당 없음] AC2 는 "K = K0 이면 옛 값과 같다"는 불변 기준이라 옛 식(stub)에서도 통과한다 — 회귀 방어선 성격이므로 RED 면제로 기록한다.
[GREEN] 2026-12-08 433f430b
$ ./gradlew :domain:test --tests io.premiumspread.domain.accountpnl.HedgeQuoteTest --offline   → exit 0
```

### AC5 (T2)

```
[GREEN] 2026-12-08 433f430b
$ grep -n "#192" docs/runbooks/account-pnl-alert.md
381:- **매수김프 정의(#192, 2026-12-08부터)**: ...
755:- `entry_premium_percent` 분모는 2026-12-08 배포(#192)부터 진입 평단에서 현재 국내 정리가로 바뀌었다. ...
(755 행은 `## 포지션 이력 (#129)` 절(725행~) 안)
```

### 회귀 방어선 R1–R4

```
[GREEN] 2026-12-08 6716e2ae (이후 커밋 433f430b 는 .ai/PROJECT_STATUS.md 문서만 변경)
$ ./gradlew test architectureTest :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest :apps:api:integrationTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon
BUILD SUCCESSFUL in 5m 49s — 실패 0 (domain 887 · api 191+193 · batch 508+147 · common 64+202 테스트)
$ bash docs/check-documentation.sh
documentation check passed (20 files, 15 required paths)
ktlint: 로컬 부트스트랩이 CI 전용 정책이라 미실행. 변경 main .kt 3개에 130자 초과 줄 0건(awk) — CI quality-gate 5단계가 최종 확인
```

## 사람 확인 (T4)

해당 없음.

## 변경 요청

| 대상 | 변경 전 | 변경 후 | 사유 | 승인 |
|---|---|---|---|---|

## 최종 판정

```
DoD VERDICT: issue-192-entry-premium-denominator @ 433f430b
  수용기준 표:     5개  (T1 4 · T2 1 · T3 0 · T4 0)
  T1/T2 자동:      5개 중 5개 PASS
  T3 기록 제출:    0개 중 0건
  T4 사람 확인:    0개 중 0건 완료, 0건 대기
  변경 요청:       0건
  => VERIFIED
```
