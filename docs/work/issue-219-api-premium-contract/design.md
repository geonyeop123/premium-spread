---
feature: api 김프 조회 계약 정리(history 상한·hasMore·범위 단일화), 에러 매핑 통일, 테스트 정리
slug: issue-219-api-premium-contract
source: https://github.com/geonyeop123/premium-spread/issues/219
track: L
---

# 설계 — #219

트랙 L의 근거는 두 가지다. 외부 계약을 하위 호환 없이 바꾼다: aggregation 응답에서 `hasMore`를 빼고, 범위 오류 status를 422에서 400으로, `from == to`를 거절로 바꾼다. 그리고 4개 모듈에 걸친다(apps/api, domain, infrastructure/api, CI·문서).

이 문서에는 결정과 근거만 적는다. 이슈 본문의 "정해진 것"은 다시 설명하지 않고, 이슈가 구현 세션에 맡긴 선택만 정한다.

## 1. 김프 조회 계약

### D1. history 범위는 잘라서 준다 — 거절하지 않는다

aggregation이 이미 범위를 자르고 있으므로(`from = max(from, to - maxRange)`) history도 같은 방식을 쓴다. 이슈는 "기존 aggregation 동작에 맞춰" 정하라고 했다.

- 상한은 24시간이다. 1분 집계와 같은 상한을 쓴다. history는 원시 관측 row이므로 가장 촘촘한 집계(1분)보다 넓게 열 이유가 없다.
- 잘린 쪽은 오래된 구간이다. `to`에서 거꾸로 24시간을 남긴다.
- DB 쿼리(`SpringDataPremiumRepository`, #221 소유)는 바꾸지 않는다. 상한은 domain `PremiumService`가 쿼리 범위를 줄여서 지킨다.

거절 대신 자르는 이유가 하나 더 있다. web은 1분봉을 `floor(now, 1m)` 기준 24시간 덩어리로 요청한다. 그래서 요청 폭이 24시간을 1분 미만만큼 넘을 수 있다. 상한 초과를 거절하면 지금 동작하는 web 호출이 깨진다.

### D2. 최대 범위 표는 domain `PremiumService` 하나만 둔다

- `PremiumFacade.MAX_RANGE`를 지운다.
- 알 수 없는 interval은 domain이 `InvalidPremiumInputException`으로 거절한다. Facade의 `translateInvalidInput`이 이것을 422 `INVALID_PREMIUM_INPUT`으로 바꾼다. 지금 domain은 이 경우 `IllegalArgumentException`을 던지는데, 그대로 두면 pair 불변식 위반(`require(snapshot.pair == pair)`)과 구분되지 않는다. 그래서 예외 타입을 나눈다.
- `InvalidPremiumInputException`은 이미 있는 domain 예외라서 새 타입을 만들지 않는다.

### D3. `hasMore`는 응답에서 뺀다

- 지금 `hasMore`는 뜻이 거꾸로 계산된다. domain이 범위를 자르지 않았을 때 `true`가 된다.
- web은 이 필드를 읽지 않는다. 타입 선언(`boxChartData.ts:253`)만 있다.
- 그래서 고치기보다 지운다. 응답은 `{ "data": [...] }`로 남기고 wrapper도 유지한다. wrapper까지 바꾸면 web 파싱이 깨진다.
- 자르기 계약은 http 샘플과 `.ai` 문서에 interval별 최대 범위로 적는다. 클라이언트는 최대 범위 안에서 덩어리로 나눠 요청한다. web은 이미 그렇게 한다.
- web 타입에서 필드를 지우는 일은 #223의 몫이다. #223 본문이 "`hasMore` 필드를 지운다 … W2-2가 응답에서 정리한다"로 이 순서를 이미 정했다. TS 타입은 런타임 검증이 없고 읽는 곳이 없으므로 서버가 먼저 빼도 런타임 동작은 같다(codex 스펙 리뷰 ISSUE-2 반박).

### D4. 집계 범위는 `[from,to)`에 맞춘다 — 겹침 기준

현재 `normalizeRange`는 `to`를 버킷 단위로 내린 뒤 1단위를 더한다. 그래서 경계에 맞춘 `to`(예: 01:00)도 01:00 버킷을 포함한다. 결과적으로 `[from, to]`처럼 동작한다.

**결정:** 요청 구간 `[from,to)`와 **겹치는 버킷**만 돌려준다.

- `normalizedFrom = floor(from, unit)`, `normalizedTo = ceil(to, unit)`.
- `to`가 경계에 맞으면 `ceil(to) = to`이므로 그 시각에 시작하는 버킷은 빠진다.
- `to`가 경계 사이(예: 01:30)이면 01:00 버킷은 `[from,to)`와 겹치므로 포함된다.
- 1d는 `AggregationZone`의 날짜로 같은 규칙을 쓴다. zone 자정과 같으면 그 날짜이고, 아니면 다음 날짜의 자정이다.
- 저장소 쿼리(DB `time >= ? AND time < ?`, Redis score `[from, nextDown(to)]`)는 이미 버킷 시작 시각 기준 `[from,to)`다. 그러므로 domain이 `ceil(to)`를 넘기면 끝이다.

**근거:**

- 아키텍처 규칙(`.ai/rules/architecture.md` "range는 `[from,to)`")과 history·box·account-pnl이 모두 반열림이다. aggregation만 닫힌 구간이면 같은 `from/to` 쌍이 엔드포인트마다 다른 뜻이 된다.
- web 덩어리 이어붙이기(`prependRows`)는 `< first`로 중복을 거른다. `to` 버킷이 빠져도 결과가 같다. 덩어리 경계가 서로 맞물리므로 빠지는 행이 없다.
- 반대로 남겨 두면 덩어리 경계마다 같은 버킷이 두 번 오고, 그 중복을 클라이언트가 걸러야 한다.

`PremiumServiceTest`의 해당 테스트(경계 `to` 포함 단언, :277)와 반대 주석(:260)을 새 계약으로 고친다. KDoc에도 이 규칙을 적는다.

`boxChartData.ts`(~219행)의 주석 "서버는 `to` 버킷(기존 첫 행)도 돌려준다"는 이 변경 뒤 틀린 설명이 된다. web 파일이므로 고치지 않고 #223에 넘긴다(worker_done 보고).

### D4-a. web 호출 대조 — 바뀐 계약에서 빠지는 버킷이 없다

계약 승인 조건(코디네이터 msg_a5e7941a749b)으로 유일한 소비자 `apps/web/src/lib/box/boxChartData.ts`의 `fetchAggregation` 호출을 대조했다. domain 순서는 지금과 같이 "원시 `from`을 `to - max`로 자르기 → 버킷 정규화"다. web `floorTo`는 1m·1h에서 UTC 내림과 같고(KST 오프셋이 단위의 배수), 1d는 KST 자정 내림이다.

| 호출 | from | to | 바뀐 계약의 결과 | 빠지는 버킷 | from>=to |
|---|---|---|---|---|---|
| 첫 로드 `loadBoxChart`(:154 `full`) | `windowStart = floorTo(now - windowMs)` | `now`(경계 밖) | 1m·1h는 폭이 상한을 단위 미만만큼 넘는다. 자르기가 `from`을 `now - max`로 옮기지만 `floor`하면 다시 `windowStart`다. `ceil(now)`가 `now`가 든 버킷을 포함한다. 이전 `truncate(now)+1`과 같은 범위다 | 없음 | 없음: `windowStart < now` |
| 폴링 `tailFrom`(:239) | `tail = floorTo(now - tailMs)` 또는 마지막 행 버킷 또는 `windowStart` | `now` | `[from, ceil(now))`. `now`가 경계와 정확히 같을 때만 `now`에 시작하는 버킷이 빠진다. 그 버킷은 막 시작해 표본이 없고, 다음 폴링(from이 그 이전)에서 들어온다 | 없음 | 없음: 마지막 행 버킷이 `tail` 이상이면 `tail`을 쓰고, `tail = floor(now - tailMs) < now`다. 아니면 `last < tail < now` 또는 `windowStart < now` |
| 과거 덩어리 `loadBoxHistory`(:204-213) | `max(windowFrom - chunkMs, limit)` (경계 정렬) | `windowFrom` (경계 정렬) | `to` 버킷(기존 첫 행)이 빠진다. `prependRows`(:94)는 기존 첫 행보다 이른 행만 붙이고, 끝 판정(:219)도 그 수로 하므로 결과가 같다. 폭은 `chunkMs`이고 상한과 같거나 작다(1m 24h=24h, 1h 30d=30d, 1d 56d≤365d). 그래서 잘리지 않는다 | 없음 | 없음: :206이 `to <= limit`면 호출하지 않는다. 그래서 `from = max(to - chunk, limit) < to`다 |
| 끝 `from == limit`(:228) | — | — | `historyEnd`가 켜진다. 다음 호출은 `to = limit`이므로 :206에서 멈춘다 | — | 요청 없음 |

박스 호출(`kstBoxDateRange`, boxApi.ts:66)은 `to = KST 날짜(end) + 1일 > from`이다. 폭은 최대 57일(1d 첫 로드 56일 창 + 1, 과거 56일 덩어리 + 1)이라 60일 한도 안이다. 따라서 400 전환 대상(역전·같음·60일 초과)을 보내지 않는다. web은 status·code로 분기하지 않는다. 남는 것은 주석 :218("서버는 `to` 버킷도 돌려준다")과 `hasMore` 타입(:253)뿐이다. 둘 다 #223에 넘긴다.

dev 머지(#223 포함, 67877dd4) 뒤 다시 대조했다. 위 줄 번호는 머지 전 기준이고 지금은 1~2줄 앞당겨졌다(`loadBoxChart` 호출 :157, 과거 덩어리 :212, 주석 :217). #223은 `hasMore` 타입을 지우고 `mergeAggregationRows`의 `'append'` 인자를 없앴다. 병합은 여전히 들어온 첫 행 시각부터 기존 행을 교체하고, `tailFrom`·`loadBoxHistory`의 `from`·`to` 계산은 바뀌지 않았다. 그래서 결론은 같다. 남은 것은 주석 :217 하나다.

### D5. symbol 진입점을 지운다

| 대상 | 처리 |
|---|---|
| `PremiumService.findLatestBySymbol`·`findLatestSnapshotBySymbol`·`findAllBySymbolAndPeriod`·`findAggregation(symbol, …)` | 삭제. Facade와 `CacheWarmupService`는 `MarketPair.default(symbol)`로 pair 메서드를 부른다 |
| `PremiumService.create`·`save` | 삭제. main에서 호출하는 곳이 없다(#212가 남긴 잔여) |
| `PremiumSnapshot`·`PremiumAggregationSnapshot`의 `constructor(symbol: String, …)` | 삭제. 테스트는 `pair = MarketPair.default(Symbol(..))`를 쓴다 |
| `NotificationSubscription.create(memberId, symbol: String, …)` | 삭제 |
| `NotificationSubscriptionCommand.Create`의 거래소 기본값 | 삭제하고, symbol·거래소 3개 필드 대신 `pair: MarketPair` 하나를 받는다. 거래소 조합 검증이 Command를 만들 때 끝나므로 service가 다시 조립하지 않는다 |

`PremiumCommand.kt`는 `create`를 지우면 쓰는 곳이 없어지지만 #218 소유이므로 남기고 보고한다.

## 2. 에러·경계

### D6. 범위 오류는 400 `INVALID_ARGUMENT`로 통일하고, `from == to`는 거절한다

| 입력 | 지금 | 바뀐 뒤 |
|---|---|---|
| premiums history `from > to` | 422 `INVALID_PREMIUM_INPUT` | 400 `INVALID_ARGUMENT` |
| premiums history `from == to` | 200 빈 목록 | 400 `INVALID_ARGUMENT` |
| premiums aggregation `from >= to` | 422 | 400 |
| premiums box `from > to` | 422 | 400 |
| premiums box `from == to` | 200 빈 목록 | 400 |
| premiums box 60일 초과 | 422 | 400 |
| account-pnl `to <= from` | 400 `INVALID_ARGUMENT` | 그대로 |
| 알 수 없는 interval·잘못된 symbol | 422 `INVALID_PREMIUM_INPUT` | 그대로 |

**근거:**

- 범위 역전은 요청 형식 오류다. 바인딩 실패(형식이 틀린 시각)와 account-pnl이 이미 400을 쓴다. `ApplicationError.INVALID_ARGUMENT`의 KDoc도 범위 오류를 400으로 두고 "새 400 코드를 만들지 않는다"고 적어 두었다. 다수 쪽에 맞춘다.
- `from == to`는 `[from,to)`에서 공집합이다. account-pnl이 이미 거절하고 aggregation도 거절한다. history·box만 빈 200을 주던 것을 맞춘다.
- web은 status·code로 분기하지 않는다. grep에 422·`INVALID_PREMIUM_INPUT` 참조가 없다. 박스 날짜 범위(`kstBoxDateRange`)는 항상 `to > from`이다.

### D7. 미사용 `ApplicationError` 코드를 지운다

`INVALID_TICKER`, `INVALID_QUOTE`, `TICKER_NOT_FOUND`, `STALE_PREMIUM_SNAPSHOT`은 main에서 던지는 곳이 없다. #212 이후 남은 것이다. enum, `GlobalExceptionHandler.statusOf`·메시지 표, 테스트 참조를 함께 지운다. web에서 참조하는 곳도 없다.

### D8. `NotificationSubscriptionFacade`의 일괄 IAE 변환을 없앤다

`TradePreparationFacade`의 원칙을 따른다: 사용자 입력을 해석하는 호출만 좁게 변환한다.

- **create:** 입력 해석 블록 안에서 enum 3개와 `MarketPair(Symbol(symbol), k, f)`를 만든다. 이 블록의 IAE만 422 `DOMAIN_ERROR`가 된다. 그다음 `Command.Create(pair = …)`로 service를 부른다.
- **update:** 거래소를 바꾸면 symbol이 필요하다(symbol은 바꿀 수 없다). 그래서 먼저 `service.findByIdAndMemberId`로 구독을 읽는다. 없으면 404 `NOTIFICATION_SUBSCRIPTION_NOT_FOUND`다. 그 symbol로 `MarketPair`를 입력 해석 블록에서 검증한다. 한쪽 거래소만 온 경우는 지금처럼 `DOMAIN_ERROR`다.
- 그 밖의 IAE(domain 불변식, pair 불일치 등)는 변환하지 않는다. 그대로 500으로 나간다.
- `NotificationSubscriptionNotFoundException` → 404 변환은 유지한다.

### D9. `PremiumFacade`는 `AggregationZone`을 받는다

- `config`에 `AggregationConfiguration`을 두고 `@Bean fun aggregationZone(properties): AggregationZone`으로 domain 값을 노출한다. `@EnableConfigurationProperties`도 `PremiumSpreadApplication`에서 이 클래스로 옮긴다.
- `TradePreparationConfiguration`과 같은 방식이다.
- Facade는 `config.*` 타입을 import하지 않는다.

### D10. DTO 정리

- **Auth:**
  - `AuthController`의 중첩 `LoginRequest`·`LoginResponse`·`RefreshResponse`를 `AuthRequest.Login`, `AuthResponse.Login`·`AuthResponse.Refresh`로 옮긴다. 각각 `interfaces/api/auth/` 아래 새 파일이다.
  - `AuthCriteria`·`AuthResult`는 `class X private constructor()`로 바꾼다.
  - JSON 필드 이름은 바꾸지 않는다.
- **Notification:**
  - `Result.Detail.memberId`를 지운다. 응답에 나가지 않는 필드다.
  - `Criteria.Create`의 거래소 기본값을 지운다. 기본값은 API 계약이라 Request(`NotificationSubscriptionRequest.Create`)에만 남긴다.
  - `Criteria.Update`의 `= null` 기본값도 지운다. Controller가 모든 필드를 넘기므로 필요 없다.

### D11. 설정 정리

- `application.yml`:
  - 비어 있는 `dev`·`qa` 프로필 블록을 지운다.
  - `prd` 블록(`springdoc.api-docs.enabled: false`)도 지운다. `application-prd.yml`과 중복이다.
- `application-prd.yml`:
  - `server.servlet.session.cookie.*`를 지운다. 보안 설정이 `SessionCreationPolicy.STATELESS`라 세션 쿠키가 생기지 않는다.
  - refresh 쿠키 속성은 `CookieProperties`가 따로 소유한다.

### D12. `CacheWarmupService`는 하는 일에 맞게 이름을 바꾼다

- 이 서비스는 캐시를 채우지 않는다. 기동 직후 김프·티커 읽기 경로를 한 번씩 호출한다(Redis → DB fallback).
- 캐시 쓰기는 batch 소유다. API가 캐시를 쓰면 두 writer가 생긴다. 그래서 "실제로 채우게 하기"는 택하지 않는다.
- 이름을 `ReadPathWarmupService`로 바꾸고, 로그를 "read path warmup"으로 고친다.
- symbol 진입점 대신 `MarketPair.default`로 pair 메서드를 부른다.
- 설정 prefix `warmup`과 `WarmupProperties`는 유지한다. 운영 env 호환을 위해서다.
- 동작은 유지한다: symbols마다 premium `findLatestSnapshot(MarketPair.default(symbol))`, exchanges마다 `tickerService.findLatestSnapshot(exchange, symbol)`을 부르고, 한 조회의 실패가 다음 조회를 막지 않는다. 테스트는 ticker 경로와 실패 격리까지 단언한다(codex 스펙 리뷰 ISSUE-4).
- 테스트는 MockK로 바꾼다.
- `architecture-tests/.../VerifiedBalanceNoCacheArchitectureTest`의 `CACHE_ENTRY_POINTS`가 옛 이름 문자열을 갖고 있다. 이름이 바뀌어도 테스트는 통과하지만 목록이 낡는다. #222 소유이므로 보고만 한다.

## 3. 테스트

| 대상 | 결정 |
|---|---|
| `RedisRefreshSessionStoreIntegrationTest` | `@Tag("integration")`을 붙이고, 자체 컨테이너 대신 `RedisTestContainersConfig.host()/port()`를 쓴다. 그래서 `testFixtures(:modules:redis)` 의존을 실제로 쓰게 된다. `infrastructure/api`의 `test`는 integration 태그를 빼고, 같은 test source set에서 태그만 고르는 `integrationTest` 태스크를 등록한다. 테스트가 한 개뿐이라 source set을 따로 만들지 않는다. CI API 통합 job과 `.ai/rules/testing.md` 명령에 `:infrastructure:api:integrationTest`를 더한다. Test task 공통 정책(timeout·leak·reuse env)은 convention plugin이 모든 `Test`에 적용하므로 따로 설정하지 않는다 |
| `AuthControllerSecurityTest` | 필터를 끈 WebMvc 테스트이고, 보안 필터 계약은 E2E가 검증한다. 이름을 `AuthControllerWebMvcTest`로 바꾸고 KDoc에 필터를 끈 이유를 적는다 |
| `Phase1ConfigurationContractTest` :88 | API와 batch의 `application.yml` 두 파일을 실제로 읽는다. `aggregation.zone`이 같은 env placeholder(`${AGGREGATION_ZONE:Asia/Seoul}` 형태)인지 단언한다 |
| `Phase1ConfigurationContractTest` :95 | `application-prd.yml`을 YAML로 파싱해 `springdoc.api-docs.enabled == false`, `springdoc.swagger-ui.enabled == false`, `management.endpoint.health.show-details == never`를 키 경로로 단언한다 |
| `PremiumSpreadApplicationTests` | 삭제한다. 같은 context를 띄우는 E2E가 이미 있다 |
| `*RepositoryImplTest` 4개 | 대상 adapter 이름에 맞춰 바꾼다. test의 3개는 `JpaPremiumRepositoryAdapterTest`·`JpaTickerRepositoryAdapterTest`·`JdbcExchangeRateRepositoryAdapterTest`, integrationTest의 1개는 `JpaNotificationSubscriptionRepositoryAdapterTest`다. `infrastructure:common`으로 옮기는 일은 #221 소유 모듈이라 하지 않는다 |
| fixture | PremiumBox·PremiumSnapshot 빌더는 unit `TestFixtures`에 모은다. integrationTest source set은 test output을 보지 못한다. 그래서 E2E 쪽 `login` helper 3벌과 박스 빌더는 integrationTest 안의 공용 파일 하나(`E2EFixtures`)에 모은다 |
| `CacheWarmupServiceTest` | MockK로 바꾸고 새 이름을 따른다 |

새로 만드는 테스트:

- history 범위 초과 E2E: 24시간을 넘는 요청에서 오래된 row가 빠지고 `to` 직전 24시간 row만 오는지 확인한다.
- 범위 오류 통일 E2E: premiums history·aggregation·box와 account-pnl episodes가 같은 역전·`from == to` 입력에 같은 400 `INVALID_ARGUMENT`를 내는지 확인한다.
- notification IAE 경계 단위 테스트.

## 4. 문서

- `http/api/premiums.http`: history 샘플을 24시간 안으로 줄인다. 최대 범위·자르기·`[from,to)`·오류 status 주석을 단다.
- `.ai/PROJECT_STATUS.md`의 이 이슈 행, `ARCHITECTURE_DESIGN.md`의 "cache warmup" 서술, `.ai/rules/testing.md` 명령은 tech-docs 단계에서 맞춘다.
- `.ai/planning/infrastructure-boundary/rest-contract.md`: aggregation 성공 body를 `{data}`로, 범위 오류를 400으로 고치고, #212에서 삭제된 `POST /premiums/calculate/{symbol}` 행을 지운다. 이슈 완료 기준의 "`.ai` API 서술"에 해당한다(codex 스펙 리뷰 ISSUE-3).

## 5. 위험과 알려진 사실

- **premium 원시 row에는 writer가 없다.** batch는 캐시만 쓰고, #212가 POST 계산을 지웠다. 그래서 history 엔드포인트는 새 row가 쌓이지 않는 테이블을 읽는다. 이번 범위는 계약 정리이고, 엔드포인트의 존폐는 보고한다. 상한은 writer 유무와 무관하게 LIMIT 없는 스캔을 막는 방어이므로 이슈 본문대로 둔다. writer 복원은 batch(#220) 쪽이고 엔드포인트 폐지는 이슈가 요구하지 않은 계약 삭제라 범위 밖이다(codex 스펙 리뷰 ISSUE-1 반박).
- **외부 계약 변경**(400 전환, `from == to` 거절, `hasMore` 제거, aggregation `to` 버킷 제외)은 web 외 소비자가 있으면 깨진다. 이 저장소 밖에 다른 소비자는 없다.
- **병렬 소유:**
  - domain의 다른 파일은 #218 소유다. 이번에 손대는 것은 `PremiumService`, 보조 생성자 2개, notification 3파일의 symbol 진입점뿐이다.
  - `infrastructure/common`·`modules/redis`는 #221 소유다. 쿼리는 바꾸지 않는다.
  - `architecture-tests`는 #222, `apps/web`는 #223 소유다.
  - CI(`.github/workflows/quality-gate.yml`)에 태스크 1개를 더하는 것은 이슈의 "integrationTest 태스크에 넣는다"에 따른 것이다.
