# 이슈 #212 — 티커 적재·김프 계산 POST endpoint 제거와 공개 경로 정리

- 이슈: https://github.com/geonyeop123/premium-spread/issues/212 (상위 #210 wave 1)
- 트랙: **M** — 소비자 없는 endpoint 2개 삭제와 공개 규칙 1개 축소. `apps:api`·`infrastructure:api` 2모듈, 파일 8개 초과.
  인가 판정 로직(filter chain matcher)은 바꾸지 않고, 존재하지 않는 경로의 공개 규칙만 지우므로 L의 "인증·인가 로직 변경"으로 보지 않았다.

## 문제

가입은 공개다. `POST /api/v1/tickers`와 `POST /api/v1/premiums/calculate/{symbol}`은 인증만 요구하므로, 아무나 가입한 뒤 미래 `observedAt`의 가짜 티커를 넣고
`calculate`로 가짜 premium 행을 만들어 공개 `GET /premiums/history`에 노출시킬 수 있다. 두 endpoint는 web·batch 어디서도 부르지 않는다.

## 결정

| # | 결정 | 근거 |
|---|---|---|
| D1 | 두 POST endpoint를 **삭제**한다. owner 전용으로 남기지 않는다 | 이슈 "정해진 것" + 코디네이터 승인. 실시간 김프 계산은 batch가 한다 |
| D2 | 삭제 대상: `interfaces/api/ticker/**`(Controller·Request/Response), `application/ticker/**`(Facade·Criteria/Result), `PremiumController.calculate`, `PremiumFacade.calculateAndSave`, `PremiumCriteria.Create`, 그 테스트 | 이슈 맡는 파일 |
| D3 | `PremiumFacade`의 `TickerService` 생성자 의존을 지운다. 이를 생성하는 테스트 3개(`PremiumFacadeTest`·`PremiumFacadeBoxRangeTest`·`PremiumFacadeTodayBoxTest`)는 생성자 인자만 고친다 | `calculateAndSave`가 유일한 사용처. 조회 로직은 건드리지 않는다 |
| D4 | Domain `TickerService`·`PremiumService.save`·`create`는 남긴다 | batch main은 직접 쓰지 않지만 api `CacheWarmupService`가 두 service를 쓰고, domain 정리는 W2-1·W2-2 몫 |
| D5 | `ApplicationError.TICKER_NOT_FOUND`·`INVALID_TICKER`·`INVALID_QUOTE`는 남긴다 | `GlobalExceptionHandler`(W1-f, #216 소유)가 참조한다. 생산자가 사라진 코드는 W2-2에서 정리할 후보로 보고한다 |
| D6 | 공개 규칙 `GET /api/v1/tickers/**`를 지운다 | 존재하지 않는 endpoint를 연다 |
| D7 | `PublicEndpointPolicy.isPublic`을 `isPublic(request: HttpServletRequest)`로 바꾸고 `PublicEndpoint.requestMatcher()`로 판정한다. `AntPathMatcher`를 지운다 | 운영 filter chain(`ApiSecurityConfiguration`)이 쓰는 matcher와 같은 함수다. 테스트는 `MockHttpServletRequest`로 부른다 |
| D8 | `http/api/tickers.http` 삭제, `premiums.http`의 POST 삭제, README·`docs/runbooks/auth-security.md`·`.ai/rules/http.md`·`http/README.md`의 해당 줄 정리 | 이슈 완료 기준. `.ai/planning/**`은 동결된 과거 기록이라 고치지 않는다 |
| D9 | 삭제 검증은 새 E2E `RemovedWriteEndpointE2ETest`로 한다. 공개 가입 → 로그인 → Bearer로 두 POST를 보내 404/405와 `ticker`·`premium` 행 수 불변을 확인하고, `/v3/api-docs`에 두 경로가 없음을 확인한다 | 이슈 완료 기준의 "인증 회원"을 실제 가입·JWT 경로로 재현. swagger는 springdoc이 controller에서 생성하므로 api-docs로 확인한다 |

## 건드리지 않는 것

`PremiumFacade` 조회 로직(W2-2), `GlobalExceptionHandler`(W1-f), domain, `ApiSecurityConfiguration`.
