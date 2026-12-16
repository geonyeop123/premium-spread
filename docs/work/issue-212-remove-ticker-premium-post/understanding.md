# 개발자 이해문서 — fix: 티커 적재·김프 계산 POST endpoint 제거와 공개 경로 정리

- PR/MR: (생성 전) — 이슈 #212
- 브랜치: fix/issue-212-remove-ticker-premium-post ← dev
- 작성: 2026-12-16 · 문맥: warm

## 1. TL;DR

- 가입한 회원이면 누구나 쓸 수 있던 쓰기 endpoint 두 개(`POST /api/v1/tickers`, `POST /api/v1/premiums/calculate/{symbol}`)와 그 Controller·Facade·DTO를 지웠다.
- 어떤 handler도 없는 경로를 열어 두던 공개 규칙 `GET /api/v1/tickers/**`를 지웠고, `PublicEndpointPolicy.isPublic`이 운영 filter chain과 같은 matcher로 판정하게 했다.
- 삭제가 실제로 됐는지는 가입부터 로그인, Bearer 호출까지 실제로 거치는 새 E2E로 재고, 문서와 http 샘플에서도 두 경로를 지웠다.

## 2. 왜

- **문제**: 가입이 공개라서 아무나 계정을 만들 수 있다. 두 POST는 인증만 요구했기 때문에, 그렇게 만든 계정으로 미래 `observedAt`을 단 가짜 티커를 넣고 `calculate`를 부르면 가짜 premium 행이 생겼다. 이 행은 공개 `GET /api/v1/premiums/history`로 그대로 노출된다.
- **소비자 없음**: web과 batch 어느 쪽도 두 endpoint를 부르지 않는다. 실시간 김프 계산은 batch가 거래소와 FX 원천에서 직접 하고, 이 경로를 거치지 않는다.
- **목표**: owner 전용으로 남기지 않고 삭제한다. 이슈 #212의 "정해진 것(기본안)"이고 코디네이터가 승인했다.
- **제약**: 이번 wave(#210 wave 1)에서는 병렬 이슈와 파일이 겹치면 안 된다. `GlobalExceptionHandler`는 #216이 맡고 있고, domain 정리와 PremiumFacade 조회 로직 정리는 W2 몫이다.

## 3. 무엇을 바꿨나

| 영역 | 변경 | 파일 |
|---|---|---|
| 티커 적재 | 삭제 | `apps/api/.../interfaces/api/ticker/**`, `apps/api/.../application/ticker/**`, 단위·E2E 테스트 3개 |
| 김프 계산 | `calculate`·`calculateAndSave`·`PremiumCriteria.Create` 삭제, `PremiumFacade` 생성자에서 `TickerService` 제거 | `PremiumController.kt`, `PremiumFacade.kt`, `PremiumDtos.kt`, `PremiumFacade*Test.kt` 3개(생성자 인자만), `PremiumControllerTest`, `PremiumControllerE2ETest`(calculate 절 4개) |
| 공개 정책 | `GET /api/v1/tickers/**` 삭제, `isPublic(method, path)`(AntPathMatcher)을 `isPublic(request)`(`PublicEndpoint.requestMatcher()`)로 교체 | `infrastructure/api/.../security/PublicEndpointPolicy.kt` |
| 정책 테스트 | 운영 matcher로 판정하는 helper 추가, 빈 segment 경로와 tickers 경로를 비공개로 단언 | `PublicEndpointRequests.kt`(신규), `PublicEndpointPolicyTest.kt`, `AccountPnlEndpointNotPublicTest.kt` |
| 삭제 검증 | 신규 E2E | `apps/api/src/integrationTest/.../RemovedWriteEndpointE2ETest.kt` |
| 문서 | 두 경로 제거 | `http/api/tickers.http`(삭제), `http/api/premiums.http`, `http/README.md`, `README.md`, `docs/runbooks/auth-security.md`, `.ai/rules/http.md`, `.claude/skills/swagger-interface-pattern/SKILL.md`, `docs/harness-changelog.md`, `.ai/PROJECT_STATUS.md` |

`ApiSecurityConfiguration`은 바꾸지 않았다. 이 파일은 원래부터 `PublicEndpointPolicy.endpoints.map(PublicEndpoint::requestMatcher)`로 permitAll 목록을 만들고 있다.

## 4. 설계

공개 판정이 두 갈래로 나뉘어 있던 것을 한 갈래로 합쳤다. 운영 filter chain과 contract test가 이제 같은 함수(`requestMatcher()`)를 지난다.

```mermaid
flowchart LR
  E["PublicEndpointPolicy.endpoints<br/>(method + pattern 목록)"] --> RM["PublicEndpoint.requestMatcher()<br/>PathPatternRequestMatcher"]
  RM --> SC["ApiSecurityConfiguration<br/>permitAll (운영)"]
  RM --> IP["PublicEndpointPolicy.isPublic(request)<br/>(테스트가 부름)"]
  OLD["이전: isPublic(method, path)<br/>AntPathMatcher"] -. 삭제 .-> IP
```

## 5. 주요 결정과 버린 대안

- **삭제를 택하고 owner 전용 전환은 버렸다.** 소비자가 없는 쓰기 경로를 권한만 좁혀 남겨 두면, 같은 가짜 데이터 경로가 owner 계정 하나에 계속 걸려 있게 된다. 실시간 계산은 batch가 따로 한다.
- **`isPublic`을 운영 matcher로 판정하게 했다.** 예전 `isPublic`은 `AntPathMatcher`를 썼고 운영은 `PathPatternRequestMatcher`를 쓴다. 둘은 빈 segment(`/api/v1//premiums/...`)를 다르게 본다. 그래서 contract test가 "공개"라고 단언한 경로를 운영은 비공개로 판정할 수 있었다. 테스트가 운영과 다른 함수를 재면 공개 목록이 바뀌어도 테스트가 그것을 잡아 주지 못한다.
  - **버린 대안:** `AntPathMatcher`를 그대로 두고 tickers 규칙만 지우는 것.
- **domain과 오류 코드는 남겼다.**
  - `TickerService`와 `PremiumService.save`·`create`를 batch main은 쓰지 않지만, api `CacheWarmupService`와 `ApiInfrastructureAutoConfiguration`이 쓴다.
  - `ApplicationError.TICKER_NOT_FOUND`·`INVALID_TICKER`·`INVALID_QUOTE`는 #216이 소유한 `GlobalExceptionHandler`가 참조한다. 이 코드들을 만들어 내던 곳은 이번 삭제로 사라졌으니 W2-2에서 정리할 후보다.
- **E2E는 실제 가입과 JWT 경로를 거친다.** `with(user(...))`로 인증을 흉내 내면 이슈가 말하는 "가입한 아무 회원" 시나리오가 아니다. 그래서 `/members/register`로 가입하고 `/members/login`에서 받은 accessToken을 Bearer로 붙여 보낸다. swagger 노출은 springdoc이 controller에서 생성하므로 `/v3/api-docs`의 `paths`로 확인한다. 이때 `/premiums/current/{symbol}`이 목록에 있는지도 함께 단언해서, 빈 문서 때문에 테스트가 통과하는 일을 막는다.

## 6. 동작 확인 방법

```bash
# AC1 — 삭제 확인 E2E (Docker 필요)
./gradlew :apps:api:integrationTest --tests io.premiumspread.interfaces.api.RemovedWriteEndpointE2ETest --offline --no-daemon
# AC2 — 공개 정책
./gradlew :infrastructure:api:test --tests io.premiumspread.infrastructure.api.security.PublicEndpointPolicyTest --offline --no-daemon
# AC3 — 문서·main 코드에 두 경로 없음 (출력 없음, exit 1이 통과)
git grep -n -e /api/v1/tickers -e premiums/calculate -- http .ai/rules .ai/architecture .ai/context .ai/PROJECT_STATUS.md README.md docs/runbooks apps/api/src/main infrastructure/api/src/main
# 회귀 전체
./gradlew test architectureTest :apps:api:integrationTest :infrastructure:common:integrationTest --offline --no-daemon
```

구현 전(RED)에는 E2E가 티커 적재 201, 김프 계산 200을 받았고 api-docs에 두 경로가 모두 있었다. 정책 테스트는 빈 segment 경로와 tickers 경로를 공개로 판정했다. 실측 결과는 `dod.md` 증거 로그에 있다.

## 7. 후속·리스크·함정

- **동작 변화:** 익명 `GET /api/v1/tickers/...`가 404에서 401로 바뀐다. 원래 handler가 없던 경로이고 web은 이 경로를 부르지 않는다. 인증 회원이 지워진 두 POST를 부르면 404를 받는다(`NoResourceFoundException` 처리).
- **후속 (W2-2):** 이번 삭제로 생산자가 사라진 `ApplicationError` 코드 3개, 그리고 API에서 더 이상 쓰지 않는 domain `PremiumService.save`·`create` 경로를 정리할지 검토한다.
- **함정 — 줄바꿈:** `http/api/premiums.http`와 `PremiumControllerE2ETest.kt`는 원본이 CRLF다. `premiums.http`는 CRLF와 LF가 섞여 있다. 편집기나 스크립트가 줄바꿈을 정규화하면 diff가 파일 전체로 부푼다. 이번 브랜치에서는 원본 바이트를 기준으로 되돌렸다.
- **함정 — 비슷한 이름:** `.claude/agents/spec-reviewer.md`의 "Facade 두 개 주입" 위반 예시는 여전히 `TickerFacade`를 이름으로 든다. 설명용 예시라 그대로 두었다. 실재하는 타입으로 오해하지 않는다.
