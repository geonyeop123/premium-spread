---
feature: 티커 적재·김프 계산 POST endpoint 제거와 공개 경로 정리
slug: issue-212-remove-ticker-premium-post
status: FROZEN
frozen_at: 2026-12-16 (코디네이터 승인 msg_a7ca36917e5c)
verdict_commit: 45a04176
source: https://github.com/geonyeop123/premium-spread/issues/212
---

## 범위

**포함**

- `POST /api/v1/tickers` 삭제: `interfaces/api/ticker/**`, `application/ticker/**`와 그 테스트
- `POST /api/v1/premiums/calculate/{symbol}` 삭제: `PremiumController.calculate`, `PremiumFacade.calculateAndSave`, `PremiumCriteria.Create`, 그 테스트, `PremiumFacade`의 `TickerService` 의존
- 공개 규칙 `GET /api/v1/tickers/**` 삭제
- `PublicEndpointPolicy.isPublic`이 운영 filter chain과 같은 `PublicEndpoint.requestMatcher()`로 판정
- http 샘플(`tickers.http` 삭제, `premiums.http` POST 삭제), README·`docs/runbooks/auth-security.md`·`.ai/rules/http.md`·`http/README.md`의 해당 줄

**제외** *(명시적으로 하지 않는 것)*

- domain(`TickerService`·`PremiumService.save/create`) — batch main은 쓰지 않지만 api `CacheWarmupService`가 쓰고, 정리는 W2-1·W2-2 몫
- `GlobalExceptionHandler`(W1-f #216 소유)와 그것이 참조하는 `ApplicationError.TICKER_NOT_FOUND`·`INVALID_TICKER`·`INVALID_QUOTE`
- `PremiumFacade` 조회 로직(W2-2), `ApiSecurityConfiguration`
- `.ai/planning/**` 동결된 과거 기록

## 기존 gate 조사

| 찾아본 것 | 있었나 | 쓸 수 있나 |
|---|---|---|
| architecture test | 있음 — root `architectureTest`(Controller→Facade 단일 주입, 모듈 경계) | 회귀 방어선 R1로 쓴다. 삭제 여부는 재지 않는다 |
| lint 규칙 | 있음 — CI `quality-gate.yml`의 ktlint·detekt | 회귀 방어선(PR 전 실행). 기준 판정에는 쓰지 않는다 |
| custom gradle task | 있음 — `:apps:api:integrationTest`(Testcontainers), `:infrastructure:api:test`, `harnessCheck`, `docs/check-documentation.sh` | AC1·AC2의 실행 수단. 삭제된 endpoint를 직접 재는 task는 없어 신규 테스트를 만든다 |
| CI job | 있음 — `.github/workflows/quality-gate.yml` | PR CI로 R1 재확인 |
| 기존 E2E | `TickerControllerE2ETest`·`PremiumControllerE2ETest`가 삭제될 경로의 **성공**을 단언 | 삭제·정리 대상. 경로가 없음을 재는 테스트는 없다 |
| 기존 정책 테스트 | `PublicEndpointPolicyTest`가 `AntPathMatcher` 기반 `isPublic`으로 `GET /api/v1/tickers/BTC` 공개를 단언 | 고쳐 쓴다 |

## 수용기준

| # | 수용기준 (관찰 가능) | 근거 | 출처 | 티어 | 검증 수단 | 검증 명령 | 통과 조건 |
|---|---|---|---|---|---|---|---|
| AC1 | 공개 가입→로그인한 회원이 Bearer로 `POST /api/v1/tickers`와 (세 티커가 준비된 상태에서) `POST /api/v1/premiums/calculate/BTC`를 보내면 둘 다 404 또는 405가 나고 `ticker`·`premium` 행 수가 0으로 남는다. 테스트 profile의 `/v3/api-docs` `paths`에 두 경로가 없다 | 이슈 완료 기준 2·4(swagger) | `요구` | T1 | `신규테스트` `io.premiumspread.interfaces.api.RemovedWriteEndpointE2ETest` | `./gradlew :apps:api:integrationTest --tests io.premiumspread.interfaces.api.RemovedWriteEndpointE2ETest --offline --no-daemon` | exit 0, 3 tests 통과 |
| AC2 | `PublicEndpointPolicy.isPublic`이 `PublicEndpoint.requestMatcher()`로 판정해, 운영 matcher가 비공개로 보는 `GET /api/v1//premiums/current/BTC`와 `GET /api/v1/tickers/BTC`를 비공개로 판정한다 | 이슈 완료 기준 3, 정해진 것(공개 규칙 삭제) | `요구` | T1 | `기존` `io.premiumspread.infrastructure.api.security.PublicEndpointPolicyTest`(고쳐 씀) | `./gradlew :infrastructure:api:test --tests io.premiumspread.infrastructure.api.security.PublicEndpointPolicyTest --offline --no-daemon` | exit 0 |
| AC3 | http 샘플·README·runbook·`.ai` 정본 문서·api/security main 코드에 `/api/v1/tickers`와 `premiums/calculate` 문자열이 없다 | 이슈 완료 기준 4 | `요구` | T2 | `기존` `git grep` | `git grep -n -e /api/v1/tickers -e premiums/calculate -- http .ai/rules .ai/architecture .ai/context .ai/PROJECT_STATUS.md README.md docs/runbooks apps/api/src/main infrastructure/api/src/main` | 출력 없음, exit 1 |

**기준 개수**: 3개

**분할하지 않는 이유**: 해당 없음(8개 이하)

**티어 강등 사유**

- AC3 → T2: 저장소에 문서 내 삭제 경로를 재는 이름 붙은 산출물이 없고, 이 일회성 정리를 위해 스크립트를 커밋하는 것은 이슈 범위 밖이다. 대신 각 대안(`-e`)이 RED에서 개별로 매치함을 아래 증거 로그에 남겼다. swagger 쪽은 AC1의 api-docs 단언이 T1로 잰다.

## 회귀 방어선

| # | 지켜야 할 동작 | 검증 명령 |
|---|---|---|
| R1 | 이슈 완료 기준 1의 전체 검증 명령이 통과한다(남은 premium 조회·box·박스 Facade 테스트, architecture 경계, common 통합 포함) | `./gradlew test architectureTest :apps:api:integrationTest :infrastructure:common:integrationTest --offline --no-daemon` |
| R2 | 계정 손익 경로 비공개 단언(`AccountPnlEndpointNotPublicTest`)이 새 `isPublic`으로도 통과한다 | R1에 포함(`:infrastructure:api:test`) |
| R3 | CI 형식 검사(ktlint·detekt) 통과 | `.github/workflows/quality-gate.yml`의 명령 그대로 |

## 증거 로그

### AC1

```
[RED] 2026-12-16 a7ded49a (+ 신규 테스트만 추가, 구현 전)
$ ./gradlew :apps:api:integrationTest --tests 'io.premiumspread.interfaces.api.RemovedWriteEndpointE2ETest' --offline --no-daemon -q
tests="3" failures="3"
인증 회원의 티커 적재 POST는 404 또는 405이고 ticker 행이 생기지 않는다() | AssertionError: Expecting actual: 201 to be in: [404, 405]
인증 회원의 김프 계산 POST는 404 또는 405이고 premium 행이 생기지 않는다() | AssertionError: Expecting actual: 200 to be in: [404, 405]
OpenAPI 문서에 삭제된 두 경로가 없다() | AssertionError: ... not to contain ["/api/v1/tickers", "/api/v1/premiums/calculate/{symbol}"] but found [...]
BUILD FAILED

[GREEN] 2026-12-16 9d37c207 (T2 커밋 직후), 45a04176 (최종 HEAD 재실행)
$ ./gradlew :apps:api:integrationTest --tests io.premiumspread.interfaces.api.RemovedWriteEndpointE2ETest --offline --no-daemon -q
exit=0 · tests="3" skipped="0" failures="0" errors="0"
OpenAPI 문서에 삭제된 두 경로가 없다()
인증 회원의 김프 계산 POST는 404 또는 405이고 premium 행이 생기지 않는다()
인증 회원의 티커 적재 POST는 404 또는 405이고 ticker 행이 생기지 않는다()
```

### AC2

```
[RED] 2026-12-16 a7ded49a (+ 고쳐 쓴 테스트, 테스트 helper는 기존 AntPathMatcher isPublic(method, path) 호출)
$ ./gradlew :infrastructure:api:test --tests '*PublicEndpointPolicyTest' --offline --no-daemon -q
6 tests completed, 2 failed
운영 filter chain과 같은 PathPattern matcher로 판정한다() | AssertionFailedError: Expecting value to be false but was true
존재하지 않는 tickers 경로는 공개하지 않는다() | AssertionFailedError: Expecting value to be false but was true
BUILD FAILED

[GREEN] 2026-12-16 aeec6928 (T3 커밋, 이후 이 모듈 변경 없음)
$ ./gradlew :infrastructure:api:test --offline --no-daemon -q
exit=0 · PublicEndpointPolicyTest tests="6" failures="0" errors="0" · AccountPnlEndpointNotPublicTest tests="4" failures="0"
```

### AC3

```
[RED] 2026-12-16 a7ded49a — 대안별 개별 매치 확인
$ git grep -n -e "/api/v1/tickers" -- <같은 경로>
README.md:166, TickerController.kt:14, docs/runbooks/auth-security.md:53, http/api/tickers.http:2,14, PublicEndpointPolicy.kt:19   (exit 0)
$ git grep -n -e "premiums/calculate" -- <같은 경로>
README.md:148, http/api/premiums.http:2   (exit 0)

[GREEN] 2026-12-16 45a04176
$ git grep -n -e /api/v1/tickers -e premiums/calculate -- http .ai/rules .ai/architecture .ai/context .ai/PROJECT_STATUS.md README.md docs/runbooks apps/api/src/main infrastructure/api/src/main
(출력 없음) exit=1
```

### 회귀 방어선

```
[R1] 2026-12-16 1804087f
$ ./gradlew test architectureTest :apps:api:integrationTest :infrastructure:common:integrationTest --offline --no-daemon --continue
BUILD SUCCESSFUL in 8m 39s · 2426 tests, skipped 0, failures 0, errors 0
  apps/api test 169 · integrationTest 151 · apps/batch test 508 · architectureTest 36 · domain 884
  infrastructure/api 37 · infrastructure/batch 298 · infrastructure/common test 64 · integrationTest 217
  modules/jpa 7 · modules/redis 18 · supports email 12 · logging 9 · monitoring 16
1804087f..45a04176 의 Kotlin 변경은 PremiumControllerE2ETest 줄바꿈 복원뿐 → 45a04176 에서 해당 클래스 재실행 tests="5" failures="0"
[R2] R1 에 포함 — AccountPnlEndpointNotPublicTest 4건 통과
[R3] 45a04176 ktlint exit=0 · 1804087f detekt exit=0 (이후 Kotlin 변경은 줄바꿈뿐, ktlint 재실행 exit=0)
     harnessCheck "하네스 검사 통과: 파일 22개" · docs/check-documentation.sh "documentation check passed (20 files, 15 required paths)"
```

## 사람 확인 (T4)

| # | 확인 사항 | 확인자 | 날짜 | 앵커 |
|---|---|---|---|---|
| — | 없음 | | | |

## 변경 요청

| 대상 | 변경 전 | 변경 후 | 사유 | 승인 |
|---|---|---|---|---|

## 최종 판정

```
DoD VERDICT: issue-212-remove-ticker-premium-post @ 45a04176
  수용기준 표:     3개  (T1 2 · T2 1 · T3 0 · T4 0)
  T1/T2 자동:      3개 중 3개 PASS
  T3 기록 제출:    0개 중 0건
  T4 사람 확인:    0개 중 0건 완료, 0건 대기
  변경 요청:       0건
  => VERIFIED
```
