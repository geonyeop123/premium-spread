---
feature: 박스 조회 API — 날짜 구간·오늘 위치 (A)
slug: issue-172-box-query-api
status: FROZEN
frozen_at: 2026-12-02 (승인: 조율 세션 "premium-spread repo onboarding" 회신, O1=A)
verdict_commit: c6b956b
source: https://github.com/geonyeop123/premium-spread/issues/172 · 정본 docs/work/kimp-box-chart-ui/design.md §4.1 D1~D6·§7 · 이 디렉터리 design.md I1~I9
---

## 범위

**포함**

- domain: `PremiumBoxStore.findRange(pair, from, to)` 포트 메서드
- infrastructure:common: `JdbcPremiumBoxStore.findRange` 구현
- apps:api: `PremiumFacade.findBoxes`·`findTodayBox`, `PremiumCriteria`·`PremiumResult` 박스 DTO, `PremiumController` 두 경로, `PremiumResponse` 박스 DTO
- infrastructure:api: `PublicEndpointPolicyTest` 두 경로 공개 단정(정책 본문은 그대로)
- `http/api/premiums.http` 두 요청 샘플

**제외** *(명시적으로 하지 않는 것)*

- Flyway migration·ADR 신규, `PublicEndpointPolicy` 본문 변경
- apps/web 변경(#173~#175)
- 기존 `/current`·`/history`·`/aggregation` 동작·오류 매핑 변경
- 박스 계산(#159)·위치 계산식(#162) 변경

## 기존 gate 조사

| 찾아본 것 | 있었나 | 쓸 수 있나 |
|---|---|---|
| architecture test | 있음 — root `architectureTest`(모듈 의존·import·bytecode 경계, Facade 의 infrastructure 참조 금지) | 예 — 회귀(R1) |
| lint 규칙 | 있음 — ktlint·detekt 는 CI `quality-gate.yml` 에서만 | 회귀로만 사용 |
| custom gradle task | 있음 — `verifyMigrations`·`verifyTestIsolationPolicy`·`harnessCheck` | migration·하네스를 건드리지 않아 대상 아님 |
| CI job | 있음 — `.github/workflows/quality-gate.yml` | 회귀(PR CI) |
| 기존 테스트 클래스 | 있음 — `PremiumFacadeTest`(mockk), `PremiumControllerTest`(WebMvcTest), `PremiumControllerE2ETest`(실 MySQL·Redis), `JdbcPremiumBoxStoreIntegrationTest`(공용 MySQL), `PublicEndpointPolicyTest` | Controller·JDBC·공개 정책은 기존 클래스에 메서드를 더하고, Facade 박스 2종과 E2E 는 새 클래스를 만든다 |
| http 샘플 계약 테스트 | 없음 — `http/api/*.http` 를 읽는 테스트·스크립트 없음(`grep -rl "http/api"` 0건) | AC7 은 T2 재현 명령 |

## 수용기준

| # | 수용기준 (관찰 가능) | 근거 | 출처 | 티어 | 검증 수단 | 검증 명령 | 통과 조건 |
|---|---|---|---|---|---|---|---|
| AC1 | `PremiumFacade.findBoxes` 가 `[2026-10-01, 2026-11-30)`(60일)을 받아들이고, `[2026-10-01, 2026-12-01)`(61일)과 `from > to` 는 `ApplicationException(INVALID_PREMIUM_INPUT)` 으로 거부한다. `from == to` 면 boxes·missingDates 가 모두 빈 목록이다. 저장소가 3일 구간 중 첫날·셋째 날 행만 주면 boxes 는 그 두 날짜를 오름차순으로 담고 missingDates 는 둘째 날 하나다. 저장소 호출 pair 는 `MarketPair.default(BTC)` 다. 잘못된 symbol 은 `INVALID_PREMIUM_INPUT` 이다 | D1·D4·D5, I3 | `상위` | T1 | `신규테스트` `io.premiumspread.application.premium.PremiumFacadeBoxRangeTest` | `./gradlew :apps:api:test --tests io.premiumspread.application.premium.PremiumFacadeBoxRangeTest --offline` | exit 0 |
| AC2 | `PremiumFacade.findTodayBox` 가 고정 Clock `2026-11-30T14:59:59Z`(KST 23:59:59)이면 boxDate 2026-11-30, `15:00:00Z`(KST 00:00)·`15:05:00Z`(KST 00:05)이면 2026-12-01 로 저장소를 조회한다. JVM 기본 시간대가 UTC 이든 Asia/Seoul 이든 결과가 같다. box·current 조합 4가지(둘 다/박스만/스냅샷만/둘 다 없음)에서 항상 결과를 내고 예외를 던지지 않는다. position·distanceToEntry·distanceToExit 은 박스와 fresh 현재값이 모두 있을 때만 값이 있다(거리 = entry.value − rate, exit.value − rate). 관측 나이 10초 정각은 fresh=true 로 값이 있고, 10초+1ms 는 fresh=false 이며 위치·거리가 null 이다 | D2, I4·I5 | `상위` | T1 | `신규테스트` `io.premiumspread.application.premium.PremiumFacadeTodayBoxTest` | `./gradlew :apps:api:test --tests io.premiumspread.application.premium.PremiumFacadeTodayBoxTest --offline` | exit 0 |
| AC3 | 실제 MySQL 에서 `JdbcPremiumBoxStore.findRange(PAIR, d1, d4)` 는 d1·d2·d3 행만 box_date 오름차순으로 돌려준다(d4 미포함). 같은 날짜의 다른 MarketPair(UPBIT-BINANCE) 행은 결과에 없다. CHECK 를 끈 상태에서 넣은 손상 행(low > entry_value)이나 symbol 이 소문자 `btc` 인 원시 행이 구간에 하나라도 있으면 목록 대신 예외를 던진다(소문자 행은 `find(PAIR, 그날)` 도 예외) | D3, I1, codex 스펙 ISSUE-2 | `상위` | T1 | `신규테스트` `io.premiumspread.infrastructure.common.persistence.jdbc.ownermarket.JdbcPremiumBoxStoreIntegrationTest` (기존 클래스에 메서드 추가) | `./gradlew :infrastructure:common:integrationTest --tests io.premiumspread.infrastructure.common.persistence.jdbc.ownermarket.JdbcPremiumBoxStoreIntegrationTest --offline` | exit 0 |
| AC4 | `GET /api/v1/premiums/box/BTC?from=..&to=..` 가 200 과 `boxes[0].entry.percentile`·`missingDates` 를 담은 JSON 을 낸다. `GET /api/v1/premiums/box/BTC/today` 는 box 없음·current 없음일 때 200 과 `box`·`current`·`position` 키에 null 을 낸다. Facade 가 `INVALID_PREMIUM_INPUT` 을 던지면 422 와 `code=INVALID_PREMIUM_INPUT` 을 낸다(O1=A). `from=2026-13-01` 이나 `from` 누락은 400 `INVALID_ARGUMENT` 다 | D1·D2·D5, I6·I7 | `상위` | T1 | `신규테스트` `io.premiumspread.interfaces.api.premium.PremiumControllerTest` (기존 클래스에 메서드 추가) | `./gradlew :apps:api:test --tests io.premiumspread.interfaces.api.premium.PremiumControllerTest --offline` | exit 0 |
| AC5 | `PublicEndpointPolicy.isPublic(GET, "/api/v1/premiums/box/BTC")` 와 `isPublic(GET, "/api/v1/premiums/box/BTC/today")` 가 true 다 | D6 | `상위` | T1 | `신규테스트` `io.premiumspread.infrastructure.api.security.PublicEndpointPolicyTest` (기존 클래스에 메서드 추가) | `./gradlew :infrastructure:api:test --tests io.premiumspread.infrastructure.api.security.PublicEndpointPolicyTest --offline` | exit 0 |
| AC6 | 실제 api Spring context(MySQL·Redis Testcontainers)에서 기본 쌍 박스 2행과 다른 쌍 1행을 넣으면, 인증 없는 구간 조회가 기본 쌍 2행과 빈 날짜를 missingDates 로 돌려준다. 인증 없는 today 조회는 200 이다 | S10 배선·D6 공개 | `추론` | T1 | `신규테스트` `io.premiumspread.interfaces.api.premium.PremiumBoxE2ETest` | `./gradlew :apps:api:integrationTest --tests io.premiumspread.interfaces.api.premium.PremiumBoxE2ETest --offline` | exit 0 |
| AC7 | `http/api/premiums.http` 에 구간 요청 `GET {{premium-api}}/api/v1/premiums/box/BTC?from=` 줄 1개와 today 요청 `GET {{premium-api}}/api/v1/premiums/box/BTC/today` 줄 1개가 있다 | D6, codex 스펙 ISSUE-3 | `상위` | T2 | `기존` `http/api/premiums.http` | (a) `grep -c "^GET {{premium-api}}/api/v1/premiums/box/BTC?from=" http/api/premiums.http` (b) `grep -c "^GET {{premium-api}}/api/v1/premiums/box/BTC/today$" http/api/premiums.http` | (a)·(b) 각각 출력 `1` |

**기준 개수**: 7개

**분할하지 않는 이유**: 해당 없음(8개 이하).

**티어 강등 사유**

- AC7 → T2: http 샘플을 읽는 기존 테스트·스크립트가 저장소에 없다. 샘플 두 줄을 검사하려고 새 스크립트를 만드는 것은 기능 대비 과하다. 재현 명령의 출력(`2`)으로 사람이 대조한다.

## 회귀 방어선

| # | 지켜야 할 동작 | 검증 명령 |
|---|---|---|
| R1 | 이슈 수용 기준의 전체 gate(기존 premium API·박스 저장·아키텍처 경계 포함) | `./gradlew test architectureTest :infrastructure:common:integrationTest :apps:api:integrationTest --parallel --continue --offline --no-daemon` |
| R2 | 정본 문서 검사 — `AGENTS.md`·`.ai/*`·`docs/runbooks/*` 를 고쳤을 때만(http 샘플은 이 검사 대상이 아니다) | `bash docs/check-documentation.sh` |

## 증거 로그

> 구현 중 append only.

### 작성 시점 기준선 (2026-12-02, aaf2938)

```
$ grep -c "^GET {{premium-api}}/api/v1/premiums/box/BTC?from=" http/api/premiums.http
0  (exit 1)
$ grep -c "^GET {{premium-api}}/api/v1/premiums/box/BTC/today$" http/api/premiums.http
0  (exit 1)
$ ./gradlew :apps:api:test --tests io.premiumspread.application.premium.PremiumFacadeBoxRangeTest --offline
BUILD FAILED — 테스트 클래스 없음(No tests found). RED 아님, 구현 전 기준선
$ ./gradlew :infrastructure:api:test --tests io.premiumspread.infrastructure.api.security.PublicEndpointPolicyTest --offline
exit 0 — 기존 메서드만 있음. AC5 단정 추가 전 기준선
```

### AC1 · AC2 (PremiumFacadeBoxRangeTest · PremiumFacadeTodayBoxTest)

```
[RED] 2026-12-02 (b1b20f3 작업 중) findBoxes/findTodayBox = TODO()
$ ./gradlew :apps:api:test --tests '*PremiumFacadeBoxRangeTest' --tests '*PremiumFacadeTodayBoxTest' --offline
15 tests completed, 15 failed (kotlin.NotImplementedError)

[GREEN] 2026-12-02 b1b20f3 → 보강 4383b84
$ ./gradlew :apps:api:test --tests io.premiumspread.application.premium.PremiumFacadeBoxRangeTest --tests io.premiumspread.application.premium.PremiumFacadeTodayBoxTest --tests io.premiumspread.interfaces.api.premium.PremiumControllerTest --offline
BUILD SUCCESSFUL
판별력: toBox 의 high/low 를 임시로 바꾸면 PremiumFacadeBoxRangeTest·PremiumControllerTest 각 1건 실패(4383b84 작업 중, 원복)
```

### AC3 (JdbcPremiumBoxStoreIntegrationTest)

```
[RED] 2026-12-02 (b499cc1 작업 중) findRange = TODO()
10 tests completed, 4 failed (kotlin.NotImplementedError at JdbcPremiumBoxStoreIntegrationTest.kt:147/:178)

[GREEN] 2026-12-02 86734b7
$ ./gradlew :infrastructure:common:integrationTest --tests io.premiumspread.infrastructure.common.persistence.jdbc.ownermarket.JdbcPremiumBoxStoreIntegrationTest --offline
BUILD SUCCESSFUL (11/11)
CHECK 복원 판별력: MethodName 순서 강제 + 복원 줄 제거 시 `rejects value order violation` 1건 실패 재현(fix round 1)
```

### AC4 (PremiumControllerTest)

```
[RED] 2026-12-02 051321e 의 테스트 + b1b20f3 의 PremiumController(엔드포인트 없음)
$ ./gradlew :apps:api:test --tests io.premiumspread.interfaces.api.premium.PremiumControllerTest --offline
10 tests completed, 6 failed (java.lang.AssertionError — 구간·today·422·400 두 건 모두 상태 불일치)
(구현자가 남긴 RED 는 compileKotlin 실패라 무효. 컨트롤러만 되돌려 다시 확보)

[GREEN] 2026-12-02 051321e → 4383b84
BUILD SUCCESSFUL
```

### AC5 · AC6 (PublicEndpointPolicyTest · PremiumBoxE2ETest)

```
[기준선] 정책이 이미 `/api/v1/premiums/**` 를 공개하므로 단정 추가 즉시 통과(0b1d43c)
[판별력 RED] 2026-12-02 PublicEndpointPolicy 의 `/api/v1/premiums/**` 를 임시로 `/api/v1/premiums/current/**` 로 좁힘
$ ./gradlew :infrastructure:api:test --tests io.premiumspread.infrastructure.api.security.PublicEndpointPolicyTest :apps:api:integrationTest --tests io.premiumspread.interfaces.api.premium.PremiumBoxE2ETest --continue --offline
PublicEndpointPolicyTest > 박스 구간과 오늘 위치 조회는 GET으로 공개한다() FAILED (5 tests, 1 failed)
PremiumBoxE2ETest 2 tests completed, 2 failed
(정책 원복, git status 깨끗함 확인)

[GREEN] 2026-12-02 0b1d43c
PublicEndpointPolicyTest BUILD SUCCESSFUL, PremiumBoxE2ETest 2/2 통과
```

### AC7

```
[RED] 작성 시점 기준선 두 grep 모두 0
[GREEN] 0b1d43c
$ grep -c "^GET {{premium-api}}/api/v1/premiums/box/BTC?from=" http/api/premiums.http
1
$ grep -c "^GET {{premium-api}}/api/v1/premiums/box/BTC/today$" http/api/premiums.http
1
```

### R1

```
[GREEN] 2026-12-02 c6b956b (origin/dev 0475018 로 rebase 후 재실행)
$ ./gradlew test architectureTest :infrastructure:common:integrationTest :apps:api:integrationTest --parallel --continue --offline --no-daemon
BUILD SUCCESSFUL in 1m 44s
$ bash docs/check-documentation.sh
documentation check passed (20 files, 15 required paths)

[GREEN] 2026-12-02 0b1d43c
$ ./gradlew test architectureTest :infrastructure:common:integrationTest :apps:api:integrationTest --parallel --continue --offline --no-daemon
BUILD SUCCESSFUL in 5m 25s
```

## 사람 확인 (T4)

없음.

## 변경 요청

| 대상 | 변경 전 | 변경 후 | 사유 | 승인 |
|---|---|---|---|---|

## 최종 판정

```
DoD VERDICT: issue-172-box-query-api @ c6b956b
  수용기준 표:     7개  (T1 6 · T2 1 · T3 0 · T4 0)
  T1/T2 자동:      7개 중 7개 PASS
  T3 기록 제출:    0개 중 0건
  T4 사람 확인:    0개 중 0건 완료, 0건 대기
  변경 요청:       0건
  => VERIFIED
```

판정 이후 커밋은 이 판정 기록(문서)뿐이다.
