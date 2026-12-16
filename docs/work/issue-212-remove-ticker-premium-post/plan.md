# plan — 이슈 #212

설계 결정은 `design.md`, 기준은 `dod.md`(FROZEN). 위임 없음 — 태스크 4개, 파일이 서로 겹쳐 메인 세션이 순서대로 한다.

## T1. 티커 적재 POST 삭제 (AC1)

- 삭제: `apps/api/src/main/.../interfaces/api/ticker/TickerController.kt`·`TickerDtos.kt`, `apps/api/src/main/.../application/ticker/TickerFacade.kt`·`TickerDtos.kt`
- 삭제 테스트: `TickerControllerTest`(unit), `TickerFacadeTest`(unit), `TickerControllerE2ETest`(integration) — 지워진 경로의 성공을 단언하므로
- 신규 테스트: `io.premiumspread.interfaces.api.RemovedWriteEndpointE2ETest` — `인증 회원의 티커 적재 POST는 404 또는 405이고 ticker 행이 생기지 않는다`
- 검증: `./gradlew :apps:api:compileTestKotlin :apps:api:compileIntegrationTestKotlin --offline`

## T2. 김프 계산 POST 삭제 (AC1)

- `PremiumController.calculate` 삭제, `PremiumFacade.calculateAndSave`·`TickerService` 생성자 인자 삭제, `PremiumCriteria.Create` 삭제
- 테스트: `PremiumFacadeTest`의 calculateAndSave 테스트 삭제, `PremiumFacadeTest`·`PremiumFacadeBoxRangeTest`·`PremiumFacadeTodayBoxTest`의 생성자 인자만 수정, `PremiumControllerTest`의 calculate 테스트 삭제, `PremiumControllerE2ETest`의 `-- calculateAndSave --` 4개 테스트와 그것만 쓰는 helper 삭제
- 신규 테스트 단언: `인증 회원의 김프 계산 POST는 404 또는 405이고 premium 행이 생기지 않는다`, `OpenAPI 문서에 삭제된 두 경로가 없다`
- 검증: `./gradlew :apps:api:test --offline`, `./gradlew :apps:api:integrationTest --tests io.premiumspread.interfaces.api.RemovedWriteEndpointE2ETest --offline`

## T3. 공개 정책 (AC2)

- `PublicEndpointPolicy`: `GET /api/v1/tickers/**` 삭제, `AntPathMatcher` 삭제, `fun isPublic(request: HttpServletRequest): Boolean = endpoints.any { it.requestMatcher().matches(request) }`
- 테스트 helper `PublicEndpointRequests.kt`의 `isPublic(method, path)`가 `MockHttpServletRequest`(servletPath 포함)를 만들어 위 함수를 부른다. `AccountPnlEndpointNotPublicTest`는 helper를 쓰게 바꾼다
- 검증: `./gradlew :infrastructure:api:test --offline`

## T4. 문서 (AC3)

- `http/api/tickers.http` 삭제, `http/api/premiums.http` POST 블록 삭제, `http/README.md` 트리 줄 삭제
- `README.md` 두 행, `docs/runbooks/auth-security.md` 공개 목록 행, `.ai/rules/http.md` "Premium/Ticker 조회" → "Premium 조회"
- 주석 정리: `AccountPnlEndpointNotPublicTest`·`TradePreparationAuthContractTest`의 "premiums·tickers" 선례 문구
- `.ai/PROJECT_STATUS.md`는 자기 이슈 줄만 (문서 최신화 에이전트)
- 검증: dod AC3 `git grep` 명령, `bash docs/check-documentation.sh`
