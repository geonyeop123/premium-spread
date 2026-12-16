# plan — issue-219-api-premium-contract

결정만 적는다. 근거는 `design.md`, 기준은 `dod.md`(FROZEN)다. 구현은 메인 세션이 한다.
위임하지 않는 이유: 태스크가 모두 `apps/api` 한 모듈의 테스트 태스크를 공유한다. 같은 worktree에서 Gradle을 병렬로 돌리면 빌드 디렉터리가 충돌한다.

테스트 예산: 반복 중에는 클래스 필터를 쓴다. 커밋 직전에는 변경 모듈(`:domain:test`, `:apps:api:test`, `:infrastructure:api:test`)을 돌린다. 전체(AC15)는 리뷰 수정 뒤 1회만 돌린다.

## T1. domain 김프 조회 — 상한·interval·`[from,to)`·symbol 진입점 삭제

- 파일
  - `domain/.../premium/PremiumService.kt`
  - `PremiumSnapshot.kt`, `PremiumAggregationSnapshot.kt`: String 보조 생성자만 지운다
  - `domain/src/test/.../premium/PremiumServiceTest.kt`
- 시그니처
  - `findAll(pair, from, to)`: `from = max(from, to - 24h)`로 repository를 부른다.
  - `findAggregation(pair, interval, from, to, zone)`: 하나만 남긴다.
  - `MAX_RANGE`는 companion 하나에 둔다. history는 `HISTORY_MAX_RANGE = 24h`로 둔다.
  - 알 수 없는 interval은 `InvalidPremiumInputException`을 던진다.
- 정규화: 자르기 → `floor(from)`, `ceil(to)` 순서다. 1d는 zone 날짜로 계산한다. 자정과 같으면 그 날짜, 아니면 다음 날짜다.
- 삭제: `create`, `save`, `findLatestBySymbol`, `findLatestSnapshotBySymbol`, `findAllBySymbolAndPeriod`, `findAggregation(symbol, …)`.
- 컴파일을 맞추려고 고치는 호출부(동작 변경 없음)
  - `PremiumFacade`·`PremiumFacadeTest`·`PremiumControllerE2ETest`·`PremiumRepositoryImplTest`: pair 메서드와 `pair=` 생성자를 쓴다.
  - `CacheWarmupService`: `findLatestSnapshot(MarketPair.default(Symbol(s)))`를 쓴다.
- 테스트: `PremiumServiceTest` (a)~(f). 경계 `to` 포함을 단언하던 기존 테스트(:277)와 주석(:260)은 새 계약으로 뒤집는다.
- DoD: AC3, AC6(a)(b) 일부
- 검증: `./gradlew :domain:test --tests 'io.premiumspread.domain.premium.PremiumServiceTest'` → 커밋 전 `:domain:test :apps:api:test :infrastructure:api:test`

## T2. MarketPair 진입점 계약 테스트

- 파일: `apps/api/src/test/.../application/MarketPairEntryPointContractTest.kt`(신규)
- 단언: AC6 (a)~(e)를 리플렉션으로 확인한다. (c)(d)(e)는 T3·T4가 끝나야 GREEN이 된다. RED를 먼저 기록하고 T4 뒤에 GREEN을 기록한다.
- DoD: AC6

## T3. notification — symbol 진입점 삭제와 Facade 예외 경계

- 파일
  - domain: `NotificationSubscription.kt`(String `create` 삭제), `NotificationSubscriptionCommand.kt`(`Create(memberId, pair, direction, threshold)`), `NotificationSubscriptionService.kt`(create가 `command.pair`를 쓴다)
  - 위 진입점을 부르는 domain 테스트 2개
  - apps/api: `NotificationSubscriptionFacade.kt`, `NotificationSubscriptionDtos.kt`(`Result.Detail.memberId`·`Criteria.Create` 거래소 기본값·`Criteria.Update` `= null` 기본값 삭제), 그리고 Controller·Response 매핑
  - `NotificationSubscriptionRepositoryImplTest`(integrationTest) 호출부
- Facade
  - create: enum·`MarketPair(Symbol(symbol), k, f)` 해석만 `try`로 감싸 IAE를 `DOMAIN_ERROR`로 바꾼다.
  - update: 거래소를 바꿀 때 `service.findByIdAndMemberId`로 먼저 읽는다. 없으면 404, 있으면 기존 symbol로 `MarketPair`를 검증한다. 한쪽 거래소만 오면 `DOMAIN_ERROR`다.
  - 그 밖의 IAE는 변환하지 않는다. `NotificationSubscriptionNotFoundException`→404는 그대로 둔다.
- 테스트: `NotificationSubscriptionFacadeTest` (a)~(e)
- DoD: AC7, AC6(c)(d)

## T4. PremiumFacade·Controller — 범위 400, hasMore 삭제, AggregationZone

- 파일
  - `PremiumFacade.kt`, `PremiumDtos.kt`(`Result.Aggregation`의 hasMore 삭제)
  - `PremiumController.kt`, `PremiumResponse.kt`
  - `config/AggregationConfiguration.kt`(신규): `@EnableConfigurationProperties(AggregationProperties)`와 `@Bean aggregationZone`
  - `PremiumSpreadApplication.kt`: 어노테이션 이동
- Facade
  - history·aggregation·box의 `from >= to`와 box 60일 초과는 `ApplicationException(INVALID_ARGUMENT)`다. 범위 검사는 domain 호출 전에 한다.
  - 기간 계산: box는 `DAYS.between > 60`을 거절한다. 기존과 같은 기준이다.
  - `MAX_RANGE`와 `AggregationProperties` 의존을 지운다.
- 테스트
  - `PremiumFacadeTest`(AC4), `PremiumFacadeBoxRangeTest`(400 전환)
  - `PremiumControllerTest`(AC5: 최상위 키 `data` 하나)
- DoD: AC4, AC5, AC6(e)

## T5. ApplicationError 정리

- 파일: `ApplicationException.kt`, `GlobalExceptionHandler.kt`, `GlobalExceptionHandlerTest.kt`
- 삭제: `INVALID_TICKER`, `INVALID_QUOTE`, `TICKER_NOT_FOUND`, `STALE_PREMIUM_SNAPSHOT`. grep으로 참조 0을 확인한 뒤 지운다.
- 테스트: 모든 entries가 status와 비어 있지 않은 메시지를 갖는다. `INVALID_ARGUMENT`→400, `INVALID_PREMIUM_INPUT`→422다.
- DoD: AC8

## T6. 범위 오류·history 상한 E2E

- 파일
  - `apps/api/src/integrationTest/.../E2EFixtures.kt`(신규): `login(mockMvc, objectMapper, email)`과 box fixture builder. 기존 3곳의 `fun login(`을 이것으로 바꾼다.
  - `RangeErrorContractE2ETest.kt`(신규)
  - `PremiumControllerE2ETest.kt`(history 24h 초과 테스트 추가)
- DoD: AC1, AC2, AC13(login 1곳)

## T7. 설정 정리

- 파일: `application.yml`(dev·qa·prd 블록 삭제), `application-prd.yml`(`server.servlet.session` 삭제), `Phase1ConfigurationContractTest.kt`(YAML 파싱 단언 (a)~(d))
- DoD: AC9

## T8. Auth DTO inner class

- 파일
  - `interfaces/api/auth/AuthRequest.kt`(`Login`), `AuthResponse.kt`(`Login`, `Refresh`): 새로 만든다
  - `AuthController.kt`: 중첩 DTO를 지운다
  - `application/auth/AuthDtos.kt`: `AuthCriteria`·`AuthResult`를 `class X private constructor()`로 바꾼다
- JSON 필드 이름은 그대로다(R5).
- `AuthControllerSecurityTest`를 `AuthControllerWebMvcTest`로 바꾸고 KDoc을 단다.
- DoD: R5, AC13

## T9. warmup 이름과 MockK 테스트

- 파일: `infrastructure/api/.../warmup/ReadPathWarmupService.kt`(이동·이름 변경), `ApiInfrastructureAutoConfiguration.kt`, `ReadPathWarmupServiceTest.kt`(MockK, (a)~(d)). `CacheWarmupService*`는 지운다.
- DoD: AC12

## T10. infrastructure/api integrationTest 태스크

- 파일
  - `infrastructure/api/build.gradle.kts`: `test`가 `integration` 태그를 뺀다. 같은 test source set으로 `integrationTest` 태스크를 등록한다. timeout·leak·reuse env는 convention을 따른다.
  - `RedisRefreshSessionStoreIntegrationTest`: `@Tag("integration")`을 단다. 공용 `RedisTestContainersConfig.host()/port()`를 사용할 수 있으면 그것을 쓴다.
  - `.github/workflows/quality-gate.yml`: api-integration job에 태스크를 더한다.
  - `.ai/rules/testing.md`: 명령을 갱신한다.
  - `docs/harness-changelog.md`: 1행을 더한다.
- DoD: AC10, AC11, R3, R7

## T11. 테스트 이름·삭제

- `PremiumSpreadApplicationTests` 삭제
- `*RepositoryImplTest` 4개를 `Jpa*/Jdbc*RepositoryAdapterTest`로 이름을 바꾼다
- `TestFixtures`로 unit builder를 모은다
- DoD: AC13

## T12. 문서

- `http/api/premiums.http`: 24h 이내 샘플을 쓰고, 상한·자르기·`[from,to)`·400을 적는다.
- `.ai/planning/infrastructure-boundary/rest-contract.md`: aggregation을 `{data}`로, 범위 400으로 고치고 calculate 행을 지운다.
- PROJECT_STATUS·ARCHITECTURE_DESIGN은 tech-docs 에이전트가 맡는다.
- DoD: AC14
