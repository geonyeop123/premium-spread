---
feature: api 김프 조회 계약 정리(history 상한·hasMore·범위 단일화), 에러 매핑 통일, 테스트 정리
slug: issue-219-api-premium-contract
status: FROZEN
frozen_at: 2026-12-16 (계약 승인 orca msg_a5e7941a749b, 질문 msg_b9b27f5c4b72)
verdict_commit:
source: https://github.com/geonyeop123/premium-spread/issues/219
---

## 범위

**포함** (결정과 근거는 `design.md` D1~D12, §3)

- history 범위를 24시간으로 자르기. 최대 범위 표는 domain에 하나만 둔다. 알 수 없는 interval은 domain `InvalidPremiumInputException`으로 거절한다
- aggregation 응답에서 `hasMore`를 제거한다
- aggregation 범위를 `[from,to)` 겹침 기준으로 바꾼다
- symbol 진입점 삭제: `PremiumService` symbol 메서드와 `create`·`save`, snapshot 보조 생성자 2개, `NotificationSubscription.create(symbol)`. `NotificationSubscriptionCommand.Create`는 `pair: MarketPair`를 받는다
- 범위 오류를 400 `INVALID_ARGUMENT`로 통일하고, `from == to`를 거절한다. 미사용 `ApplicationError` 4개를 삭제한다
- `NotificationSubscriptionFacade`의 IAE 일괄 변환을 없애고, 입력 해석 블록만 변환한다
- `PremiumFacade`가 `AggregationZone`을 domain 값으로 받는다
- DTO 정리: Auth DTO를 inner class 패턴으로 바꾸고, notification DTO의 군더더기를 지운다
- yml 정리: dev·qa·prd 블록과 prd 세션 쿠키를 지운다
- `CacheWarmupService` → `ReadPathWarmupService`
- 테스트 정리:
  - Redis IT에 태그를 붙이고 `:infrastructure:api:integrationTest`를 만든다. CI·testing.md에도 반영한다
  - `AuthControllerSecurityTest` 이름을 바꾼다
  - `Phase1ConfigurationContractTest`를 고친다
  - contextLoads 테스트를 삭제한다
  - `*RepositoryImplTest` 4개 이름을 바꾼다
  - fixture를 모은다
  - `CacheWarmupServiceTest`를 MockK로 바꾼다
- 문서: `http/api/premiums.http`, `.ai` 문서의 API 서술

**제외** *(명시적으로 하지 않는 것 — scope creep 차단선)*

- `SpringDataPremiumRepository`·aggregation 쿼리·Redis reader 변경(#221). `*RepositoryImplTest`를 `infrastructure:common`으로 옮기는 일(#221)
- `PremiumCommand.kt` 삭제와 그 밖의 domain 파일(#218). `architecture-tests`의 `CACHE_ENTRY_POINTS` 문자열(#222)
- web의 `hasMore` 타입과 `boxChartData.ts` 주석(#223)
- premium 원시 row writer 복구나 history 엔드포인트 폐지
- API가 캐시를 쓰게 만드는 일

## 기존 gate 조사

| 찾아본 것 | 있었나 | 쓸 수 있나 |
|---|---|---|
| architecture test | 있음 — root `architectureTest`(모듈 의존·import·bytecode 경계, Facade→infrastructure 금지) | 회귀 방어선 R1. Facade가 `config.*`를 받지 않는다는 규칙은 지금 검사하지 않는다. 그래서 AC6에서 새 테스트로 잰다 |
| lint 규칙 | 있음 — ktlint·detekt(`quality-gate.yml`, `ci/bootstrap-quality-tools.sh`) | R2 |
| custom gradle task | 있음 — `:apps:api:integrationTest`(MySQL·Redis Testcontainers), `:infrastructure:common:integrationTest`, `verifyTestIsolationPolicy`(모든 Test task의 timeout·leak·reuse env 검사), `harnessCheck`, `docs/check-documentation.sh` | integrationTest를 AC1·AC2의 수단으로 쓴다. `:infrastructure:api:integrationTest`는 없어서 이번에 만든다(AC10). `verifyTestIsolationPolicy`는 새 Test task가 정책을 지키는지 재는 R3다 |
| CI job | 있음 — `quality-gate.yml`의 unit·architecture·api-integration·batch-integration·문서·harness job | PR에서 같은 gate가 다시 돈다. api-integration job에 `:infrastructure:api:integrationTest`를 더한다(AC11) |
| 기존 계약 테스트 | 있음 — `PremiumControllerE2ETest`(history 기간), `PremiumBoxE2ETest`, `GlobalExceptionHandlerTest`(코드→status 표), `Phase1ConfigurationContractTest`, `PremiumServiceTest`(집계 정규화) | 각 AC에서 갱신하거나 새 테스트를 더한다 |

## 수용기준

| # | 수용기준 (관찰 가능) | 근거 | 출처 | 티어 | 검증 수단 | 검증 명령 | 통과 조건 |
|---|---|---|---|---|---|---|---|
| AC1 | 실제 MySQL에 BTC 기본 pair premium row 3건이 있다: `to-25h`, `to-23h`, `to-1s`. `GET /api/v1/premiums/history/BTC?from=to-48h&to=to`는 200을 내고, `to-23h`와 `to-1s` 2건만 observedAt 오름차순으로 준다. `from == to`로 부르면 400 `INVALID_ARGUMENT`다 | 이슈 "공개 history 조회에 범위 상한" + 완료 기준 "history 범위 초과 E2E" | `요구` | T1 | `신규테스트` `io.premiumspread.interfaces.api.premium.PremiumControllerE2ETest` (history 24시간 초과 테스트) | `./gradlew :apps:api:integrationTest --tests 'io.premiumspread.interfaces.api.premium.PremiumControllerE2ETest' --offline --no-daemon` | exit 0 |
| AC2 | 로그인한 owner가 다음 요청을 보내면 모두 400을 받고, 본문 `code`는 `INVALID_ARGUMENT`다. 같은 E2E에서 `interval=5m`(그 밖은 올바름)은 422 `INVALID_PREMIUM_INPUT`이다. 요청 목록: premiums history·aggregation(1m)의 `from > to`와 `from == to`, box의 `from > to`·`from == to`·61일, account-pnl `/episodes`의 `from > to`·`from == to` | 이슈 "같은 입력 오류는 같은 status·code" + 완료 기준 "에러 매핑 통일 테스트" | `요구` | T1 | `신규테스트` `io.premiumspread.interfaces.api.RangeErrorContractE2ETest` | `./gradlew :apps:api:integrationTest --tests 'io.premiumspread.interfaces.api.RangeErrorContractE2ETest' --offline --no-daemon` | exit 0 |
| AC3 | `PremiumService`(fake repository)가 다음을 지킨다. (a) `findAll(pair, to-48h, to)`는 repository를 `(to-24h, to)`로 부른다. (b) `findAggregation`의 `interval="5m"`은 `InvalidPremiumInputException`을 던진다. (c) aggregation `1h`에서 `from=00:00, to=01:00`이면 repository를 `(00:00, 01:00)`로 부른다(`to` 버킷 제외). (d) `to=01:30`이면 `(00:00, 02:00)`으로 부른다. (e) `1d`에서 zone `Asia/Seoul`, `to`가 KST 자정이면 그 자정까지 부른다. (f) 반환 snapshot pair가 요청과 다르면 `IllegalArgumentException`이다(`InvalidPremiumInputException`이 아님) | design D1·D2·D4 — 상한·interval 판정을 domain 한 곳에 두고, `[from,to)`를 반영한다 | `요구` | T1 | `기존` `io.premiumspread.domain.premium.PremiumServiceTest` (갱신·추가) | `./gradlew :domain:test --tests 'io.premiumspread.domain.premium.PremiumServiceTest' --offline --no-daemon` | exit 0 |
| AC4 | `PremiumFacade`가 다음을 지킨다. (a) aggregation criteria의 `from`·`to`를 바꾸지 않고 domain에 넘긴다. 클램프는 domain만 한다. (b) domain이 `InvalidPremiumInputException`을 던지면 `ApplicationException(INVALID_PREMIUM_INPUT)`을 던진다. (c) history·aggregation·box의 `from >= to`와 box 61일은 `ApplicationException(INVALID_ARGUMENT)`이고, domain·store를 부르지 않는다. (d) aggregation 결과 타입에 `hasMore` 프로퍼티가 없다 | design D2·D3·D6 | `요구` | T1 | `기존` `io.premiumspread.application.premium.PremiumFacadeTest` (갱신·추가) | `./gradlew :apps:api:test --tests 'io.premiumspread.application.premium.PremiumFacadeTest' --offline --no-daemon` | exit 0 |
| AC5 | `GET /api/v1/premiums/aggregation/BTC?interval=1m&...`의 200 응답 JSON은 최상위 키가 `data` 하나뿐이다. `hasMore` 키는 없다 | 이슈 "`hasMore`를 정리한다", design D3 | `요구` | T1 | `기존` `io.premiumspread.interfaces.api.premium.PremiumControllerTest` (갱신) | `./gradlew :apps:api:test --tests 'io.premiumspread.interfaces.api.premium.PremiumControllerTest' --offline --no-daemon` | exit 0 |
| AC6 | 리플렉션으로 다음이 모두 참이다. (a) `PremiumService`의 public 메서드 이름 집합에 `create`·`save`·`findLatestBySymbol`·`findLatestSnapshotBySymbol`·`findAllBySymbolAndPeriod`가 없고, `findAggregation`은 오버로드 1개다. (b) `PremiumSnapshot`·`PremiumAggregationSnapshot`의 생성자 중 첫 파라미터가 `String`인 것이 없다. (c) `NotificationSubscription.Companion`에 `String` symbol을 받는 `create`가 없다. (d) `NotificationSubscriptionCommand.Create`의 생성자 파라미터에 `MarketPair`가 있고 `String` symbol·거래소 기본값이 없다. (e) `PremiumFacade` 생성자 파라미터 중 `io.premiumspread.config` 패키지 타입이 없고 `AggregationZone`이 있다 | 이슈 "symbol만 받는 진입점을 지운다", "Facade는 Properties 대신 domain 값" | `요구` | T1 | `신규테스트` `io.premiumspread.application.MarketPairEntryPointContractTest` | `./gradlew :apps:api:test --tests 'io.premiumspread.application.MarketPairEntryPointContractTest' --offline --no-daemon` | exit 0 |
| AC7 | `NotificationSubscriptionFacade`(mock service)가 다음을 지킨다. (a) create의 `koreaExchange=BINANCE`와 symbol 공백은 `ApplicationException(DOMAIN_ERROR)`이고 service를 부르지 않는다. (b) service가 `IllegalArgumentException`을 던지면 `ApplicationException`으로 바뀌지 않고 그대로 나간다. (c) 없는 구독에 거래소 변경 update를 하면 `ApplicationException(NOTIFICATION_SUBSCRIPTION_NOT_FOUND)`이다. (d) 있는 구독에 `foreignExchange=UPBIT`(KOREA 지역)를 주면 `DOMAIN_ERROR`이다. (e) 반환 `Result.Detail`에 `memberId` 프로퍼티가 없다 | 이슈 "`NotificationSubscriptionFacade.kt:75`가 IAE 전체를 바꾸지 않게", "미사용 memberId 제거" | `요구` | T1 | `기존` `io.premiumspread.application.notification.NotificationSubscriptionFacadeTest` (갱신·추가) | `./gradlew :apps:api:test --tests 'io.premiumspread.application.notification.NotificationSubscriptionFacadeTest' --offline --no-daemon` | exit 0 |
| AC8 | 다음이 참이다. (a) `ApplicationError.entries`에 `INVALID_TICKER`·`INVALID_QUOTE`·`TICKER_NOT_FOUND`·`STALE_PREMIUM_SNAPSHOT`이 없다. (b) 남은 모든 코드가 `GlobalExceptionHandler`에서 status와 비어 있지 않은 메시지를 갖는다. (c) `INVALID_ARGUMENT`→400, `INVALID_PREMIUM_INPUT`→422이다 | design D6·D7, #212 잔여 | `리뷰` | T1 | `기존` `io.premiumspread.interfaces.api.GlobalExceptionHandlerTest` (갱신) | `./gradlew :apps:api:test --tests 'io.premiumspread.interfaces.api.GlobalExceptionHandlerTest' --offline --no-daemon` | exit 0 |
| AC9 | YAML 파싱으로 다음이 참이다. (a) api `application.yml` 문서 중 `spring.config.activate.on-profile`이 `dev`·`qa`·`prd`인 것이 없다. (b) `application-prd.yml`에 `server.servlet.session` 경로가 없다. (c) `springdoc.api-docs.enabled`·`springdoc.swagger-ui.enabled`가 `false`이고 `management.endpoint.health.show-details`가 `never`다. (d) api와 batch의 `application.yml`에서 `aggregation.zone` 원문 값이 둘 다 `${AGGREGATION_ZONE:Asia/Seoul}`이다 | 이슈 "설정 블록을 정리한다", "`Phase1ConfigurationContractTest.kt:88,95`" | `요구` | T1 | `기존` `io.premiumspread.config.Phase1ConfigurationContractTest` (갱신) | `./gradlew :apps:api:test --tests 'io.premiumspread.config.Phase1ConfigurationContractTest' --offline --no-daemon` | exit 0 |
| AC10 | `RedisRefreshSessionStoreIntegrationTest`가 `:infrastructure:api:integrationTest`에서 공용 Redis fixture로 실행되어 통과한다. 필터에 맞는 테스트가 없으면 Gradle이 실패하므로, 이 명령이 exit 0이면 태스크에 포함된 것이다 | 이슈 "Docker 테스트에 태그를 붙이고 integrationTest 태스크에 넣는다" | `요구` | T1 | `신규테스트` 태스크 `:infrastructure:api:integrationTest` + 기존 클래스 `io.premiumspread.infrastructure.api.security.RedisRefreshSessionStoreIntegrationTest` | `./gradlew :infrastructure:api:integrationTest --tests 'io.premiumspread.infrastructure.api.security.RedisRefreshSessionStoreIntegrationTest' --offline --no-daemon` | exit 0 |
| AC11 | `:infrastructure:api:test`가 이 클래스를 고르지 않는다. 아래 명령은 `No tests found for given includes`로 실패한다. `.github/workflows/quality-gate.yml`과 `.ai/rules/testing.md`의 명령에 `:infrastructure:api:integrationTest`가 들어 있다 | 같은 이슈 항목 — unit `test`에서 Docker 테스트를 빼고, CI에서 실제로 돈다 | `요구` | T2 | 재현 명령 | `./gradlew :infrastructure:api:test --tests 'io.premiumspread.infrastructure.api.security.RedisRefreshSessionStoreIntegrationTest' --offline --no-daemon` 그리고 `grep -n 'infrastructure:api:integrationTest' .github/workflows/quality-gate.yml .ai/rules/testing.md` | 첫 명령: `No tests found for given includes`로 실패. 둘째 명령: 두 파일 모두 1줄 이상 출력 |
| AC12 | `ReadPathWarmupService`(MockK)는 다음을 지킨다. (a) `warmup.enabled=true`이고 symbols `[BTC]`이면 `ApplicationReadyEvent`에서 `premiumService.findLatestSnapshot(MarketPair.default(Symbol("BTC")))`를 1회 부른다. (b) exchanges `[(bithumb,btc),(binance,btc)]`이면 `tickerService.findLatestSnapshot("bithumb","btc")`와 `("binance","btc")`를 각각 1회 부른다. (c) premium 조회와 첫 ticker 조회가 예외를 던져도 둘째 ticker 조회는 불리고 이벤트 처리는 예외 없이 끝난다. (d) `enabled=false`면 아무것도 부르지 않는다. `CacheWarmupService`라는 클래스는 없다 | 이슈 "`CacheWarmupService`를 정리한다", "MockK로 바꾼다". (b)(c)의 ticker 경로는 codex 스펙 리뷰 ISSUE-4 | `요구`·`리뷰` | T1 | `신규테스트` `io.premiumspread.infrastructure.api.warmup.ReadPathWarmupServiceTest` | `./gradlew :infrastructure:api:test --tests 'io.premiumspread.infrastructure.api.warmup.ReadPathWarmupServiceTest' --offline --no-daemon` | exit 0 |
| AC13 | 다음 파일이 저장소에 없다: `PremiumSpreadApplicationTests.kt`, `*RepositoryImplTest.kt`, `AuthControllerSecurityTest.kt`, `CacheWarmupService*.kt`. `apps/api/src/integrationTest`에서 `fun login(` 정의는 공용 fixture 파일 1곳에만 있다. 아래 두 명령의 출력이 그 상태와 같다 | 이슈 "테스트" 절 — 이름·삭제·fixture 통합 | `요구` | T2 | 재현 명령 | `git ls-files '*PremiumSpreadApplicationTests.kt' '*RepositoryImplTest.kt' '*AuthControllerSecurityTest.kt' '*CacheWarmupService*.kt'` 그리고 `grep -rln 'fun login(' apps/api/src/integrationTest` | 첫 명령은 출력 없음. 둘째 명령은 파일 1개 |
| AC14 | `http/api/premiums.http`의 history 샘플은 `from`과 `to`의 차가 24시간 이하다. 이 파일에 interval별 최대 범위(history 24h·1m 24h·1h 30d·1d 365d), 잘림, `[from,to)`, 범위 오류 400 설명이 있고 `hasMore`는 없다. `.ai/PROJECT_STATUS.md`의 #219 행, `ARCHITECTURE_DESIGN.md`의 해당 서술, `.ai/planning/infrastructure-boundary/rest-contract.md`가 같은 계약을 적는다. rest-contract.md에는 aggregation 성공 body `{data}`, 범위 오류 400, 삭제된 `POST /api/v1/premiums/calculate/{symbol}` 행 없음이 반영된다. `docs/check-documentation.sh`가 통과한다 | 이슈 완료 기준 "http 샘플과 `.ai` 문서의 API 서술이 바뀐 계약과 일치" | `요구` | T2 | 재현 명령 + `기존` `docs/check-documentation.sh` | `bash docs/check-documentation.sh` 그리고 `grep -n 'history\|hasMore\|400\|\[from,to)' http/api/premiums.http` 그리고 `grep -n 'hasMore\|calculate\|aggregation\|400' .ai/planning/infrastructure-boundary/rest-contract.md` | 첫 명령 exit 0. 둘째 명령 출력에 위 설명이 보이고 `hasMore` 줄이 없음. 셋째 명령 출력에 `hasMore`·`calculate` 줄이 없고 aggregation `{data}` 행과 400 서술이 있음 |
| AC15 | 이슈 검증 명령이 통과한다(단일 Gradle 호출). 여기에 `:infrastructure:api:integrationTest`를 더한다 | 이슈 완료 기준 | `요구` | T1 | `기존` gradle task 조합 | `./gradlew test architectureTest :infrastructure:common:integrationTest :apps:api:integrationTest :infrastructure:api:integrationTest --parallel --continue --offline --no-daemon` | exit 0 |

**기준 개수**: 15개

**분할하지 않는 이유**: 이슈 #219는 wave 2의 단일 작업 단위이고, PR 하나와 `Closes #219` 하나로 닫히도록 배정됐다(#210). 기준이 많아도 서로 묶여 있다.

- 범위 오류 통일(AC2·AC4·AC8)과 history 상한(AC1·AC3)은 같은 Facade·Service 경로를 바꾼다.
- symbol 진입점 삭제(AC6)를 하면 테스트 fixture 정리(AC13)를 함께 해야 컴파일된다.

나누면 같은 파일을 여러 PR이 연달아 만진다. 이 레포는 병렬 wave라서 그 충돌 비용이 더 크다.

**티어 강등 사유** *(T1이 아닌 항목만. Gate 1에서 사람이 함께 승인한다)*

- **AC11 → T2:** "unit `test` 태스크가 이 클래스를 고르지 않는다"는 부정형 관찰이다. 이것을 exit 0 단일 명령으로 재려면 Gradle 테스트 선택 결과를 읽는 검사 스크립트가 필요하다. 그 스크립트의 정당성은 이번 변경보다 크다. CI 파일 포함 여부는 workflow를 실행해야만 T1이 되고, PR CI 실행 결과가 그 증거가 된다.
- **AC13 → T2:** 파일 부재와 정의 위치에 대한 관찰이다. 이것을 위해 레포에 검사 스크립트를 상시로 두면 다음 리팩터링의 잡음이 된다. 재현 명령 2개로 사람이 확인할 수 있다.
- **AC14 → T2:** 문서 서술이 계약과 일치하는지는 문장 의미 판정이다. `check-documentation.sh`는 정본 문서의 경로와 형식만 검사한다.

## 회귀 방어선

이번 변경으로 깨질 수 있는 기존 동작. RED 면제 대상이다.

| # | 지켜야 할 동작 | 검증 명령 |
|---|---|---|
| R1 | 모듈 경계·import 규칙(Facade→infrastructure 금지 등) | `./gradlew architectureTest --offline --no-daemon` (AC15에 포함) |
| R2 | ktlint·detekt | `.github/workflows/quality-gate.yml`의 ktlint·detekt 명령 |
| R3 | 새 Test task도 timeout·leak 검출·reuse env 정책을 갖는다 | `./gradlew verifyTestIsolationPolicy --offline --no-daemon` |
| R4 | 박스 구간·오늘 위치 E2E. 범위 조건만 400으로 바뀌고 나머지 동작은 같다 | `./gradlew :apps:api:integrationTest --tests 'io.premiumspread.interfaces.api.premium.PremiumBoxE2ETest' --offline --no-daemon` (AC15에 포함) |
| R5 | 인증 E2E(로그인·refresh 회전·logout). Auth DTO를 옮겨도 JSON 필드 이름은 같다 | `./gradlew :apps:api:integrationTest --tests 'io.premiumspread.interfaces.api.member.MemberControllerE2ETest' --offline --no-daemon` (AC15에 포함) |
| R6 | notification 구독 저장 adapter(이름만 바뀜) | AC15의 `:apps:api:integrationTest`에 포함 |
| R7 | 하네스 문서 정합(testing.md를 고친다) | `./gradlew harnessCheck --offline --no-daemon` |

## 증거 로그

> 구현 중 append only. 지우거나 고쳐 쓰지 말 것.

### 작성 시점 기준선 (2026-12-16, dev 9a9e84b8)

- 기존 클래스 필터 실행: `:domain:test PremiumServiceTest`, `:apps:api:test`(PremiumFacadeTest·PremiumControllerTest·NotificationSubscriptionFacadeTest·GlobalExceptionHandlerTest·Phase1ConfigurationContractTest), `:infrastructure:api:test RedisRefreshSessionStoreIntegrationTest`, `verifyTestIsolationPolicy` → `BUILD SUCCESSFUL`. 명령과 클래스 이름이 유효하다는 것을 확인했다. 새 단언은 아직 없으므로 이 결과는 RED가 아니다. RED는 태스크별로 테스트를 쓴 뒤 기록한다.
- AC11 기준선:
  - `:infrastructure:api:test --tests '...RedisRefreshSessionStoreIntegrationTest'`가 클래스를 찾아 실행했다(Docker Redis 기동, exit 0). unit `test`에 Docker 테스트가 들어 있음을 재현했다.
  - `grep -n 'infrastructure:api:integrationTest' quality-gate.yml testing.md` → 출력 없음, exit 1.
- AC13 기준선:
  - `git ls-files` → 8개 파일이 출력됐다: `PremiumSpreadApplicationTests`, `*RepositoryImplTest` 4개, `AuthControllerSecurityTest`, `CacheWarmupService`, `CacheWarmupServiceTest`.
  - `fun login(` 정의는 3개 파일에 있다.
- AC14 기준선:
  - history 샘플은 `2024-01-01T00:00:00Z ~ 2024-12-31T23:59:59Z`로, 거의 1년이다.
  - 범위·오류 설명이 없다.
  - `check-documentation.sh` → `documentation check passed (20 files, 15 required paths)`.
  - rest-contract.md grep → 13행 `POST .../calculate/{symbol}`(#212에서 삭제된 엔드포인트), 16행 aggregation `{data,hasMore}`, 35행 "transport 400/405 … semantic 422". 범위 오류 400 서술은 없다.

### codex 스펙 리뷰 (2026-12-16)

- 1라운드 4건: ISSUE-3(rest-contract.md 누락)·ISSUE-4(AC12 ticker 경로) ACCEPT → AC12·AC14 확장.
- 반박 라운드: ISSUE-2(web `hasMore` 타입) ACCEPTED, ISSUE-1(history raw row writer 부재) MAINTAINED.
- ISSUE-1은 이슈 범위 밖의 존폐 결정이라 계약 승인에서 열린 결정으로 묻는다.

### 구현 RED/GREEN

- T1 (AC3) RED: `./gradlew :domain:test --tests 'io.premiumspread.domain.premium.PremiumServiceTest'` → 20개 중 7개 실패. 실패 이유는 모두 기대한 단언이다: history 48h 미절단, 1h `to=02:00` 미응답, 정렬된 `to` 미제외, 1m 겹침 bucket 누락, 1d KST 자정 정규화, `5m`이 IAE(InvalidPremiumInputException 아님), 집계 48h 미절단.
- T1 GREEN: 같은 명령 exit 0. 호출부 정리 후 `:domain:test :apps:api:test :infrastructure:api:test compileIntegrationTestKotlin` exit 0.
- T2 (AC6) RED: `./gradlew :apps:api:test --tests 'io.premiumspread.application.MarketPairEntryPointContractTest'` → 5개 중 3개 실패. (c) `NotificationSubscription` create 파라미터에 `java.lang.String`이 있다. (d) `Command.Create` 파라미터에 `MarketPair`가 없고 `String`·`DefaultConstructorMarker`가 있다. (e) `PremiumFacade` 생성자에 `io.premiumspread.config.AggregationProperties`가 있다. (a)(b)는 T1 커밋 뒤에 테스트를 써서 처음부터 통과했다. T1 이전 코드에서는 `findAllBySymbolAndPeriod`와 `String` 생성자가 있었다(T1 RED 참조).
- T3 (AC7) RED: `./gradlew :apps:api:test --tests 'io.premiumspread.application.notification.NotificationSubscriptionFacadeTest'` → 10개 중 4개 실패. (b) service IAE가 `ApplicationException: DOMAIN_ERROR`로 바뀌었다. (c)(d) Facade가 구독을 먼저 읽지 않고 `service.update`를 바로 불렀다(mock 응답 없음). (e) `Result.Detail` 필드에 `memberId`가 있다.
- T3 GREEN: 같은 명령 exit 0. AC6 (c)(d)도 통과로 바뀌었다. `:domain:test :apps:api:test` → 186개 중 실패 1개. 그 1개는 AC6 (e)로, T4에서 GREEN이 된다.
- T4 (AC4·AC5·AC6(e)) RED: 생성자·설정만 바꾼 상태에서 `./gradlew :apps:api:test --tests 'io.premiumspread.application.premium.*' --tests '*PremiumControllerTest' --tests '*MarketPairEntryPointContractTest'` → 37개 중 8개 실패. box·history·aggregation 범위 오류가 400 대신 422를 냈고, `from == to`가 통과했고, `AggregationPage`에 `hasMore` 필드가 있었고, 응답 최상위 키가 `data` 하나가 아니었다. AC6 (e)는 이 단계에서 통과로 바뀌었다.
- T4 GREEN: 같은 명령 exit 0. AC6 (a)~(e) 5개가 모두 통과한다. `:domain:test :apps:api:test :infrastructure:api:test :apps:api:compileIntegrationTestKotlin :infrastructure:common:compileIntegrationTestKotlin` → exit 0.
- T5 (AC8) RED: `./gradlew :apps:api:test --tests 'io.premiumspread.interfaces.api.GlobalExceptionHandlerTest'` → 18개 중 1개 실패. `ApplicationError.entries`에 `INVALID_TICKER`·`INVALID_QUOTE`·`TICKER_NOT_FOUND`·`STALE_PREMIUM_SNAPSHOT`이 남아 있었다. 모든 코드의 status·메시지 단언과 400/422 단언은 처음부터 통과했다(현 매핑이 이미 맞다).
- T5 GREEN: 네 코드를 enum·status 매핑·메시지 표에서 지운 뒤 같은 명령 exit 0. 지우기 전 main 코드 참조는 enum·GlobalExceptionHandler뿐이었다(grep). `:apps:api:test` exit 0.
- T6 (AC1·AC2) RED: E2E는 T1·T4 구현 뒤에 썼으므로, 구현을 잠시 되돌린 변형으로 RED를 냈다 — `PremiumService.findAll`의 24시간 자르기를 빼고 `requireValidRange`가 `INVALID_PREMIUM_INPUT`을 던지게 바꾼 뒤 `./gradlew :apps:api:integrationTest --tests '*PremiumControllerE2ETest' --tests '*RangeErrorContractE2ETest'` → 8개 중 3개 실패. history 상한 테스트는 `$.length()` 2 대신 3, history `from == to`는 400 대신 422, 범위 계약 테스트는 첫 경로(history `from > to`)에서 400 대신 422였다. 변형은 `git checkout`으로 되돌렸다.
- T6 GREEN: 같은 명령 exit 0. login helper를 `E2EFixtures` 한 곳으로 모은 뒤 영향받은 E2E(premium·box·member·accountpnl·tradeprep 패키지) 90개 실패 0. `grep -rln 'fun login(' apps/api/src/integrationTest` → `E2EFixtures.kt` 1개.
- T7 (AC9) RED: `./gradlew :apps:api:test --tests 'io.premiumspread.config.Phase1ConfigurationContractTest'` → 11개 중 2개 실패. 프로필 목록에 `dev`·`qa`·`prd`가 있었고, `application-prd.yml`의 `server.servlet.session`이 `{cookie={http-only=true, same-site=strict, secure=true}}`였다. (c) springdoc·health, (d) api·batch zone 원문 단언은 처음부터 통과했다(YAML 파싱으로 바꾼 회귀 방어선).
- T7 GREEN: 빈 프로필 블록 셋과 session 블록을 지운 뒤 같은 명령 exit 0. prd의 springdoc 비활성은 `application-prd.yml`에 그대로 있다. `:apps:api:test` exit 0.
- T8 (R5·AC13 일부): 회귀 방어선이라 RED 면제. `AuthControllerWebMvcTest`(이름 변경)에 login 응답 키 4개·refresh 응답 키 1개를 고정하는 단언을 더했다. DTO를 `AuthRequest.Login`·`AuthResponse.Login/Refresh`로 옮기고 `AuthCriteria`·`AuthResult`를 `private constructor` 컨테이너로 바꾼 뒤 `:apps:api:test :apps:api:compileIntegrationTestKotlin` exit 0.
- T9 (AC12): RED — `ReadPathWarmupServiceTest`(MockK, 5건)를 옛 `CacheWarmupService`에 붙여 돌리면 5건 중 1건 실패(`캐시를 채우는 것처럼 읽히는 CacheWarmupService 이름은 없다` :: `Expecting code to raise a throwable`). (a)~(d)는 동작 보존이라 처음부터 통과. infrastructure/api 에 springmockk 를 test 의존으로 더하고 `gradle.lockfile`을 `--write-locks`로 갱신(apps/api 와 같은 mockk 1.13.3·springmockk 4.0.2). GREEN — 파일·클래스를 `ReadPathWarmupService`로, bean 메서드를 `readPathWarmupService`로, 로그를 "Read path warmup completed"로 바꾼 뒤 `./gradlew :infrastructure:api:test :apps:api:test --offline --no-daemon` exit 0(235건, 실패 0).
- T10 (AC10·AC11·R3·R7): RED — `./gradlew :infrastructure:api:integrationTest --tests '...RedisRefreshSessionStoreIntegrationTest'` exit 1(`task 'integrationTest' not found in project ':infrastructure:api'`). `./gradlew :infrastructure:api:test --tests '...RedisRefreshSessionStoreIntegrationTest'` exit 0 — unit `test`가 Docker 테스트를 실행하고 있었다. GREEN — `test`는 `integration` 태그를 빼고 같은 test source set에 `integrationTest`를 등록, 클래스에 `@Tag("integration")`을 달고 자체 `@Container` 대신 공용 `RedisTestContainersConfig.host()/port()`를 쓰게 했다. AC10 명령 exit 0(8건, 실패 0). AC11 첫 명령 exit 1 `No tests found for given includes`, 둘째 grep은 `quality-gate.yml:105`·`testing.md:8,18,25`. api-integration job과 `ci/quality-gate-contract-test.sh`의 고정 명령을 함께 바꿔 `bash ci/quality-gate-contract-test.sh` exit 0. 전체 검증 명령 사본 7곳(`.ai/rules/testing.md`·`.ai/instructions.md`·`AGENTS.md`·qa-agent·orchestrator·qa-verification·test-strategy)을 맞추고 `docs/harness-changelog.md`에 1행. `./gradlew harnessCheck harnessCheckTest verifyTestIsolationPolicy` exit 0(R3·R7), `docs/check-documentation.sh` exit 0, `:infrastructure:api:test` exit 0.
- T11 (AC13): RED — T11 전 `git ls-files '*PremiumSpreadApplicationTests.kt' '*RepositoryImplTest.kt' ...`가 5개를 출력(`PremiumSpreadApplicationTests.kt`, `NotificationSubscriptionRepositoryImplTest.kt`, `ExchangeRateRepositoryImplTest.kt`, `PremiumRepositoryImplTest.kt`, `TickerRepositoryImplTest.kt`). `AuthControllerSecurityTest`는 T8, `CacheWarmupService*`는 T9에서 이미 빠졌다. GREEN — `PremiumSpreadApplicationTests`를 지우고(같은 context를 E2E가 띄운다), 4개를 `JpaPremiumRepositoryAdapterTest`·`JpaTickerRepositoryAdapterTest`·`JdbcExchangeRateRepositoryAdapterTest`·`JpaNotificationSubscriptionRepositoryAdapterTest`로 바꿨다. unit의 PremiumSnapshot·PremiumBox private 빌더 6개(PremiumFacadeTest·PremiumFacadeTodayBoxTest·PremiumFacadeBoxRangeTest·TradePreparationFacadeTest)를 `TestFixtures.kt`의 `PremiumSnapshotFixtures`·`PremiumBoxFixtures`로 모으고, 쓰는 곳이 없던 `PremiumFixtures.premiumWithRate`를 지웠다. AC13 첫 명령 출력 없음, 둘째 명령 `E2EFixtures.kt` 1개. `./gradlew :apps:api:test :apps:api:compileIntegrationTestKotlin` exit 0.
- T12 (AC14 일부): RED — `http/api/premiums.http` history 샘플이 `2024-01-01T00:00:00Z`→`2024-12-31T23:59:59Z`(약 1년)이고 범위·400 설명이 없었다. `rest-contract.md`에 `POST /api/v1/premiums/calculate/{symbol}` 행과 aggregation `{data,hasMore}`가 남아 있었다. GREEN — premiums.http 머리에 `[from,to)`·400/422·interval별 최대 범위·잘림·`{data}`를 적고 24h 이내 샘플, 24h 초과 잘림 샘플, from==to·from>to 400 샘플을 더했다. rest-contract.md는 calculate 행과 #212에서 지운 `POST /api/v1/tickers` 행을 빼고 aggregation을 `{data}`로, 범위 계약 문단을 더했다. `bash docs/check-documentation.sh` exit 0. 둘째 grep에 history·400·`[from,to)` 줄이 나오고 `hasMore` 없음, 셋째 grep에 aggregation `{data}` 행과 400 서술이 나오고 `hasMore`·`calculate` 없음. PROJECT_STATUS·ARCHITECTURE_DESIGN은 tech-docs 단계에서 맞춘다.
- 리뷰 수정 (Claude 리뷰 R2·N4·N5·N6·N7, AC 변경 없음): RED — `PremiumFacadeTest` `to 가 지원 범위 밖이면 ...` 실패(`MockKException: no answer found` — Facade가 `to=Instant.MIN+1s`를 domain에 넘겼다), `NotificationSubscriptionFacadeTest` `저장된 구독의 symbol 불변식 위반은 ...` 실패(IAE 대신 `ApplicationException: DOMAIN_ERROR`), `PremiumServiceTest` `history도 from과 to가 같으면 ...` 실패(저장소가 `from==to`로 불림). 1h 정확히 30일·warmup (c) 보강은 회귀 방어선이라 처음부터 통과. GREEN — Facade history·aggregation에 `to ∈ [EPOCH, 9999-12-31T00:00Z]` 검사(400 `INVALID_ARGUMENT`), `PremiumService.findAll`에 `require(from < to)`, 저장된 symbol을 `parseInput` 밖에서 만든다. integration test의 옛 이름(`FindLatestBySymbol`·`FindAllBySymbolAndPeriod`·`FindLatestSnapshotBySymbol`)을 pair 기반으로 바꿨다. `./gradlew :domain:test :apps:api:test :infrastructure:api:test :apps:api:compileIntegrationTestKotlin` exit 0, ktlint·detekt exit 0.

- 최종 전체 실행 (f38a2d22): `./gradlew test architectureTest :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest :apps:api:integrationTest :apps:batch:integrationTest :infrastructure:api:integrationTest --parallel --continue --offline --no-daemon` → `BUILD SUCCESSFUL`, exit 0. test-results XML 합계 2601건, 실패 0·오류 0·건너뜀 0. `:domain:test`·`:apps:api:test`·`:infrastructure:api:test`는 같은 SHA의 커밋 직전 실행(exit 0) 결과라 UP-TO-DATE였다. AC1~AC10·AC12·AC15와 R1·R4·R5·R6이 이 실행에 포함된다.
- 커버리지: `./gradlew jacocoTestReport jacocoTestCoverageVerification --offline --no-daemon` exit 0 (overall·domain·application 기준 통과). Redis 테스트를 unit에서 뺀 영향(리뷰 R1)은 기준 미달을 만들지 않았다.
- AC11: 첫 명령 exit 1 `No tests found for given includes: [...RedisRefreshSessionStoreIntegrationTest]`, 둘째 grep `quality-gate.yml:105`·`testing.md:8,18,25`.
- AC13: 첫 명령 출력 없음, 둘째 명령 `apps/api/src/integrationTest/kotlin/io/premiumspread/interfaces/api/E2EFixtures.kt` 1개.
- AC14: `bash docs/check-documentation.sh` exit 0. premiums.http grep에 `[from,to)`·400·interval별 최대 범위·history 24h 샘플이 있고 `hasMore` 없음. rest-contract.md grep에 aggregation `{data}` 행(14)과 400 서술(29~32)이 있고 `hasMore`·`calculate` 없음. PROJECT_STATUS #219 행과 ARCHITECTURE_DESIGN:28은 41e07fea에서 맞췄다.
- R2: ktlint·detekt exit 0 (f38a2d22 커밋 직전). R3·R7: `./gradlew harnessCheck harnessCheckTest verifyTestIsolationPolicy --offline --no-daemon` exit 0.

- dev 머지 (67877dd4, #218·#221·#222·#223 포함): 충돌은 `.ai/PROJECT_STATUS.md`(양쪽 행 유지)와 `infrastructure/api/gradle.lockfile`(dev 쪽을 받고 `--write-locks`로 다시 생성, dev 대비 springmockk·mockk 추가분만 다름) 둘이었다. `./gradlew test architectureTest :apps:api:compileIntegrationTestKotlin :infrastructure:common:compileIntegrationTestKotlin :apps:batch:compileIntegrationTestKotlin --parallel --continue --offline --no-daemon` exit 0. 이어서 전체 실행(위와 같은 명령) exit 0 — unit·architecture task는 직전 실행과 같은 트리라 UP-TO-DATE, integrationTest 4개와 verifyMigrations는 다시 실행. test-results XML 합계 2665건, 실패 0·오류 0·건너뜀 0. `./gradlew jacocoTestReport jacocoTestCoverageVerification harnessCheck harnessCheckTest verifyTestIsolationPolicy --offline --no-daemon` exit 0. web `boxChartData.ts`를 다시 대조해 D4-a 결론이 같음을 design.md에 적었다.

- CI 1차(PR #237, run 49771504189): `1. Compile + architecture`의 `bash docker/deploy-contract-test.sh`가 `Quality Gate API job must run exact strict API integration task`로 실패했다. T10에서 api-integration job 명령에 `:infrastructure:api:integrationTest`를 붙였는데 이 검사기는 옛 명령을 고정 문자열로 기대했다(로컬 전체 실행·`ci/quality-gate-contract-test.sh`에는 걸리지 않는 검사). 기대 문자열을 새 명령으로 바꿨다. 정상 표본 `bash docker/deploy-contract-test.sh` exit 0, 위반 표본(job에서 `:infrastructure:api:integrationTest`를 뺀 quality-gate.yml) exit 1. 나머지 job(unit+coverage·api·batch·common integration·ktlint+detekt·scan·docker)은 1차에서 모두 pass.

- dev 재머지 (95568f0d, #220 포함): 충돌은 `.ai/PROJECT_STATUS.md` 하나(양쪽 행 유지). `infrastructure/api/gradle.lockfile`은 자동으로 합쳐졌고 `--write-locks`로 다시 만들어도 바뀌지 않았다. 전체 실행(같은 명령) exit 0 — #220이 바꾼 모듈의 unit·architecture·integration task가 다시 돌았다. test-results XML 합계 2701건, 실패 0·오류 0·건너뜀 0. `./gradlew compileKotlin jacocoTestReport jacocoTestCoverageVerification verifyCoverageExclusions verifySecurityDependencyVersions harnessCheck harnessCheckTest verifyTestIsolationPolicy :build-logic:test --offline --no-daemon` exit 0. ktlint·detekt exit 0, `ci/quality-gate-contract-test.sh`·`docs/check-documentation.sh`·`docker/deploy-contract-test.sh` exit 0.

## 사람 확인 (T4)

해당 없음 (T4 기준 없음).

## 변경 요청

> 동결 후 기준을 바꿔야 할 때만 작성. 사람이 승인하기 전까지 구현을 중단한다.

| 대상 | 변경 전 | 변경 후 | 사유 | 승인 |
|---|---|---|---|---|

## 최종 판정

```
DoD VERDICT: issue-219-api-premium-contract @ 95568f0d
  수용기준 표:     15개  (T1 12 · T2 3 · T3 0 · T4 0)
  T1/T2 자동:      15개 중 15개 PASS
  T3 기록 제출:    0개 중 0건
  T4 사람 확인:    0개 중 0건 완료, 0건 대기
  변경 요청:       0건
  => VERIFIED
```
