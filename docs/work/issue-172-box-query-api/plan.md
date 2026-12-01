# #172 박스 조회 API — 구현 계획 (결정 수준)

근거: 같은 디렉터리 `design.md` I1~I9, `dod.md` AC1~AC7. 순서는 Domain 포트 → JDBC adapter → Facade → Controller → 공개 정책·샘플·E2E.

## Task 1. Domain 포트 + JDBC 구현 (AC3)

- 바꿀 파일
  - `domain/src/main/kotlin/io/premiumspread/domain/ownermarket/PremiumBox.kt`: `PremiumBoxStore` 에 메서드를 더한다.
  - `infrastructure/common/.../persistence/jdbc/ownermarket/JdbcPremiumBoxStore.kt`
  - `infrastructure/common/src/integrationTest/.../JdbcPremiumBoxStoreIntegrationTest.kt`
- 시그니처: `fun findRange(pair: MarketPair, from: LocalDate, to: LocalDate): List<PremiumBox>`. KDoc 에 `[from, to)`, box_date 오름차순, 손상 행이 있으면 예외를 적는다.
- 구현 결정
  - `require(from <= to)` 다. `from == to` 면 쿼리 없이 `emptyList()` 를 돌려준다.
  - SQL: `find` 의 SELECT 에 `AND box_date >= ? AND box_date < ? ORDER BY box_date` 를 붙인다.
  - 매퍼 `toBox(pair)` 는 원시 `symbol`·`korea_exchange`·`foreign_exchange` 문자열을 `pair.symbol.code`·`koreaExchange.name`·`foreignExchange.name` 과 `==` 로 비교한다(`check`). 그다음 도메인 객체를 만든다. `find` 도 이 매퍼를 쓴다(기존 `.also { check(it.pair == pair) }` 를 대체한다).
- 테스트(통합 클래스에 메서드 추가)
  - `findRange returns rows in [from, to) ascending and excludes other pair`: d1·d2·d3·d4 와 d2 의 UPBIT 쌍 행을 넣는다. `findRange(PAIR, d1, d4)` 의 boxDate 가 `[d1, d2, d3]` 이고 모든 행의 pair 가 PAIR 인지 확인한다.
  - `findRange throws when any row in range is corrupt`: `ALTER TABLE premium_box_baseline ALTER CHECK ck_premium_box_baseline_value NOT ENFORCED` 로 CHECK 를 끄고 d2 에 low > entry 행을 넣는다. d1 은 정상이다. 예외(`IllegalArgumentException`)를 확인한다. 스키마는 `@BeforeEach latestSchema.reset()` 으로 복원된다.
  - `lowercase symbol row fails find and findRange`: 원시 INSERT 로 symbol='btc' 행을 넣는다. `findRange`·`find` 모두 `IllegalStateException` 이어야 한다.
  - `findRange with equal bounds returns empty`
- 검증: `./gradlew :infrastructure:common:integrationTest --tests '*JdbcPremiumBoxStoreIntegrationTest' --offline`

## Task 2. Application DTO + Facade (AC1·AC2)

- 바꿀 파일: `apps/api/.../application/premium/PremiumDtos.kt`, `PremiumFacade.kt`. 기존 `PremiumFacadeTest` 생성자 호출도 고친다.
- Criteria: `FindBoxes(symbol: String, from: LocalDate, to: LocalDate)`, `FindTodayBox(symbol: String)`
- Result
  - `BoxRange(boxes: List<Box>, missingDates: List<LocalDate>)`
  - `Box(boxDate, windowFrom, windowTo, entry: BoxLevel, mid: BoxLevel, exit: BoxLevel, high, low, sampleCount, expectedCount, computedAt)` 와 `companion from(PremiumBox)`
  - `BoxLevel(percentile, value)`
  - `BoxToday(boxDate: LocalDate, box: Box?, current: BoxCurrent?, position: BoxPosition?, distanceToEntry: BigDecimal?, distanceToExit: BigDecimal?)`
  - `BoxCurrent(rate, observedAt, fresh: Boolean)`
  - `BoxPosition(kind: String, percentile: Int?)`. kind 는 `WITHIN`·`ABOVE_HIGH`·`BELOW_LOW`.
- Facade 생성자: `(tickerService, premiumService, aggregationProperties, premiumBoxStore: PremiumBoxStore, clock: Clock)`
- `findBoxes`: `translateInvalidInput` 안에서 실행한다. `requireValidRange(from <= to)`, `requireValidRange(DAYS.between(from, to) <= 60)`, `pair = MarketPair.default(parseSymbol)`, `store.findRange` 를 차례로 호출한다. missingDates 는 `from.datesUntil(to)` 중 결과 날짜 집합에 없는 날짜다.
- `findTodayBox`: `now = clock.instant()`, `today = now.atZone(KST).toLocalDate()`. 그다음 `box = store.find(pair, today)`, `snapshot = premiumService.findLatestSnapshot(pair)`, `fresh = MarketEvidence.current(snapshot, pair, now) != null` 을 구한다. 위치와 거리는 `box != null && fresh` 일 때만 계산한다. 위치는 `PremiumBoxPosition.of(box, snapshot.premiumRate)`, 거리는 `entry.value - rate`, `exit.value - rate` 다.
- 테스트(mockk, 새 클래스 2개)
  - `PremiumFacadeBoxRangeTest`
    - 60일 구간은 저장소를 부른다.
    - 61일 구간은 INVALID_PREMIUM_INPUT 이고 저장소를 부르지 않는다.
    - from>to 는 거부한다.
    - from==to 는 boxes 와 missingDates 가 모두 빈 목록이다.
    - 3일 구간에서 첫날·셋째 날 행만 있으면 둘째 날이 missingDates 에 나온다.
    - 잘못된 symbol(`" "`)은 INVALID_PREMIUM_INPUT 이다.
    - 호출 pair 가 default 다.
  - `PremiumFacadeTodayBoxTest`
    - KST 경계 3시각을 확인한다. `TimeZone.setDefault(UTC)` 와 Asia/Seoul 에서 반복하고 finally 에서 복원한다.
    - box·current 조합 4가지를 확인한다.
    - 10초 정각은 fresh 이고 위치가 Within 이며 거리 값이 정확하다.
    - 10초+1ms 는 stale 이고 위치·거리가 null 이며 current 는 남는다(fresh=false).
    - ABOVE_HIGH 는 percentile 이 null 이다.
- 검증: `./gradlew :apps:api:test --tests '*PremiumFacadeBoxRangeTest' --tests '*PremiumFacadeTodayBoxTest' --tests '*PremiumFacadeTest' --offline`

## Task 3. Controller + Response (AC4)

- 바꿀 파일: `PremiumController.kt`, `PremiumResponse.kt`, `PremiumControllerTest.kt`
- 경로
  - `@GetMapping("/box/{symbol}") fun getBoxes(@PathVariable symbol, @RequestParam @DateTimeFormat(iso = DATE) from: LocalDate, @RequestParam @DateTimeFormat(iso = DATE) to: LocalDate): ResponseEntity<PremiumResponse.BoxRange>`
  - `@GetMapping("/box/{symbol}/today") fun getTodayBox(@PathVariable symbol): ResponseEntity<PremiumResponse.BoxToday>`
- Response: Result 와 같은 모양의 `BoxRange`·`Box`·`BoxLevel`·`BoxToday`·`BoxCurrent`·`BoxPosition` 을 두고 각각 `from(result)` 를 갖는다. boxDate·missingDates 는 `LocalDate` 이며 Jackson 이 ISO 문자열로 직렬화한다(JavaTimeModule).
- 테스트(메서드 추가)
  - 구간 응답 JSON 경로: `$.boxes[0].boxDate`, `$.boxes[0].entry.percentile`, `$.missingDates[0]`
  - today 의 null 키: `$.box` 가 존재하고 null 인지 확인한다.
  - Facade INVALID_PREMIUM_INPUT 은 422 다(O1=A).
  - `from=2026-13-01` 은 400 INVALID_ARGUMENT 다.
  - from 누락은 400 이다.
- 검증: `./gradlew :apps:api:test --tests '*PremiumControllerTest' --offline`

## Task 4. 공개 정책 테스트·http 샘플·E2E (AC5·AC6·AC7)

- `PublicEndpointPolicyTest`: 두 경로 `isPublic(GET, …)` 이 true 다.
- `http/api/premiums.http`: `GET {{premium-api}}/api/v1/premiums/box/BTC?from=2026-11-01&to=2026-12-01`, `GET {{premium-api}}/api/v1/premiums/box/BTC/today`
- `apps/api/src/integrationTest/.../interfaces/api/premium/PremiumBoxE2ETest.kt`: `PremiumControllerE2ETest` 와 같은 어노테이션 구성이다. `JdbcTemplate` 으로 기본 쌍 2행(d1, d3)과 UPBIT 쌍 1행(d2)을 넣는다. 인증 없이 `GET /box/BTC?from=d1&to=d4` 를 호출하면 boxes 2개이고 missingDates 가 `[d2]` 다. today 호출은 200 이고 `$.boxDate` 가 존재한다. cleanup 은 `databaseCleanUp.truncateAllTables()` 다.
- 검증: `./gradlew :infrastructure:api:test --tests '*PublicEndpointPolicyTest' --offline`, `./gradlew :apps:api:integrationTest --tests '*PremiumBoxE2ETest' --offline`

## 최종 검증

`./gradlew test architectureTest :infrastructure:common:integrationTest :apps:api:integrationTest --parallel --continue --offline --no-daemon`
