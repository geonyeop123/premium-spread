# 개발자 이해문서 — refactor: 김프 조회 계약을 반열린 범위·최대 범위로 정리한다 (#219)

- PR/MR: (생성 전, PR 본문에서 이 문서를 링크한다)
- 브랜치: refactor/issue-219-api-premium-contract ← dev
- 작성: 2026-12-16 · 문맥: warm

## 1. TL;DR

- 김프 history와 aggregation 조회는 이제 같은 `[from,to)` 반열린 범위를 쓴다. 최대 범위를 넘는 요청은 거절하지 않고 `to` 쪽에서 잘라 준다.
- 범위 오류(`from >= to`)는 엔드포인트와 관계없이 400 `INVALID_ARGUMENT`다. 집계 응답에서 뜻이 거꾸로 계산되던 `hasMore`를 지웠다.
- #212가 남긴 symbol 진입점과 쓰지 않는 에러 코드 4개를 지웠다. 테스트 이름과 픽스처를 정리하고, infrastructure/api Redis 테스트를 `integrationTest` 태스크로 옮겼다.

## 2. 왜

- **같은 `from/to`가 엔드포인트마다 다른 뜻이었다.**
  - history·box·account-pnl은 반열림이었다. aggregation만 `to` 버킷을 포함해 닫힌 구간처럼 동작했다.
  - 범위 역전에 대한 응답도 달랐다. account-pnl과 바인딩 오류는 400이었고, premiums는 422였다.
  - `from == to`도 history·box는 빈 200, aggregation은 거절로 갈렸다.
- **history에 상한이 없었다.** 저장소 쿼리에 LIMIT가 없어서 1년 범위를 그대로 스캔했다.
- **`hasMore`가 거꾸로였다.** 범위를 자르지 않았을 때 `true`가 됐다. web은 이 값을 읽지 않는다.
- **#212 잔여.**
  - `PremiumService`에 symbol-only 메서드와 쓰는 곳 없는 `create`·`save`가 남아 있었다.
  - `ApplicationError`에도 던지는 곳 없는 코드 4개가 남아 있었다.
  - MarketPair identity 규칙(`.ai/rules/architecture.md`)과 어긋나는 진입점이었다.
- **제약.**
  - 유일한 외부 소비자는 web(`apps/web/src/lib/box/boxChartData.ts`)이고 web 수정은 #223 소유다. 그래서 web을 고치지 않고도 버킷이 빠지지 않는 계약이어야 했다(코디네이터 승인 조건).
  - DB 쿼리(`infrastructure/common`, #221)는 건드리지 않는다.

## 3. 무엇을 바꿨나

| 영역 | 변경 | 핵심 파일 |
|---|---|---|
| 범위 계약 | history 최대 24h 자르기, 집계 interval별 최대 범위(1m 24h·1h 30d·1d 365d), `floor(from)`·`ceil(to)` 버킷 정규화, `from < to` 요구 | `domain/.../premium/PremiumService.kt` |
| 오류 매핑 | 범위 오류는 Facade에서 400 `INVALID_ARGUMENT`. 표현 범위 밖 `to`(EPOCH 이전, 9999-12-31 이후)도 400. 알 수 없는 interval은 422 `INVALID_PREMIUM_INPUT`으로 유지 | `apps/api/.../application/premium/PremiumFacade.kt` |
| 응답 | `AggregationPage(data)`. `hasMore` 삭제 | `application/premium/PremiumDtos.kt`, `interfaces/api/premium/PremiumResponse.kt` |
| 집계 zone | `AggregationConfiguration`이 `AggregationZone` bean을 노출하고 Facade가 받는다 | `apps/api/.../config/AggregationConfiguration.kt` |
| symbol 진입점 | `PremiumService` symbol 메서드·`create`·`save`, snapshot String 생성자, 알림 구독 symbol 생성을 삭제. `NotificationSubscriptionCommand.Create(pair)` | domain premium·notification |
| 알림 구독 오류 | 일괄 IAE→422 변환을 없애고 사용자 입력 해석 블록만 `DOMAIN_ERROR`로 바꾼다. 저장 데이터 불변식 위반은 그대로 500 | `NotificationSubscriptionFacade.kt` |
| 에러 코드 | `INVALID_TICKER`·`INVALID_QUOTE`·`TICKER_NOT_FOUND`·`STALE_PREMIUM_SNAPSHOT` 삭제 | `ApplicationError.kt`, `GlobalExceptionHandler.kt` |
| DTO·설정 | Auth DTO를 `AuthRequest`/`AuthResponse` inner class로. 빈 프로필 블록과 prd 세션 쿠키 설정 삭제 | `interfaces/api/auth/*`, `application*.yml` |
| warmup | `CacheWarmupService` → `ReadPathWarmupService`. 캐시를 채우지 않고 읽기 경로만 데운다 | `infrastructure/api/.../warmup/` |
| 테스트 | `:infrastructure:api:integrationTest` 신설과 CI 반영, 테스트 이름을 대상 adapter에 맞춤, `E2EFixtures`·`TestFixtures` 공용화, 범위 오류 E2E | `infrastructure/api/build.gradle.kts`, `.github/workflows/quality-gate.yml`, `apps/api/src/integrationTest/...` |
| 문서 | http 샘플, rest-contract, PROJECT_STATUS, ARCHITECTURE_DESIGN, testing 규칙과 하네스 명령 사본 | `http/api/premiums.http` 외 |

## 4. 설계

집계 요청 하나가 처리되는 순서다. history는 interval 검증과 정규화가 없고 자르기만 한다.

```mermaid
flowchart TD
  A["GET /premiums/aggregation/{symbol}?interval&from&to"] --> B{"Facade: from < to 그리고 to가 지원 범위 안?"}
  B -- 아니오 --> E400["400 INVALID_ARGUMENT"]
  B -- 예 --> C{"Domain: interval이 1m/1h/1d?"}
  C -- 아니오 --> E422["InvalidPremiumInputException → 422 INVALID_PREMIUM_INPUT"]
  C -- 예 --> D["from = max(from, to - maxRange[interval])"]
  D --> F["floor(from), ceil(to) — 1d는 AggregationZone 자정 기준"]
  F --> G["저장소: bucket >= from AND bucket < to"]
  G --> H["200 {data:[...]}"]
```

`to` 버킷이 빠지는 규칙은 다음과 같다. `to`가 경계에 맞으면 그 시각에 시작하는 버킷은 `[from,to)`와 겹치지 않아 빠진다. 경계 사이면 `to`가 든 버킷은 겹치므로 포함된다.

```mermaid
flowchart LR
  T1["to = 01:00 (경계)"] --> R1["ceil = 01:00 → 01:00 버킷 제외"]
  T2["to = 01:30 (경계 사이)"] --> R2["ceil = 02:00 → 01:00 버킷 포함"]
```

## 5. 주요 결정과 버린 대안

| 결정 | 이유 | 버린 대안 / trade-off |
|---|---|---|
| history 상한 초과는 **잘라서 200** | aggregation이 이미 자른다. web 1분봉 첫 로드는 `floor(now)` 기준이라 폭이 상한을 1분 미만만큼 넘을 수 있다 | 거절(400)하면 지금 동작하는 web 호출이 깨진다 |
| 최대 범위 표는 domain `PremiumService` 한 곳 | Facade와 domain에 표가 둘이면 갈린다 | Facade `MAX_RANGE` 유지 → 삭제 |
| `hasMore` 삭제, `{data}` wrapper 유지 | 값이 거꾸로였고 web은 읽지 않는다. wrapper를 바꾸면 web 파싱이 깨진다 | 계산을 고쳐 남기기. 클라이언트는 이미 최대 범위 덩어리로 요청하므로 쓸 곳이 없다 |
| 집계는 **겹치는 버킷** 기준 `[from,to)` | 아키텍처 규칙과 다른 엔드포인트가 반열림이다. web `prependRows`가 `< first`로 거르므로 결과가 같다 | 닫힌 구간 유지 → 덩어리 경계마다 같은 버킷이 두 번 온다 |
| 범위 오류는 400 `INVALID_ARGUMENT` | 바인딩 오류와 account-pnl이 이미 400이다. `INVALID_ARGUMENT` KDoc이 범위 오류를 400으로 둔다 | 422 유지 → 엔드포인트마다 다른 코드 |
| domain의 `from >= to`는 IAE, 400 변환은 Facade | domain 방어와 Application 오류 변환을 나눈다. AC3(f)가 domain IAE를 고정한다 | domain에서 `InvalidPremiumInputException` → 422가 되어 계약과 어긋난다 |
| 표현 범위 밖 `to`는 Facade에서 400 | `to - 24h`나 일 경계 올림이 `Instant`/`LocalDate` 범위를 넘으면 500이 된다(Claude 리뷰 R2) | `DateTimeException`을 잡아 변환 → 저장소 쪽 데이터 오류까지 400으로 가릴 수 있다 |
| warmup은 이름만 바꾼다 | 캐시 writer는 batch 하나여야 한다 | API가 실제로 캐시를 채우기 → writer가 둘이 된다 |
| Redis 테스트는 같은 source set에 태그로 분리 | 테스트가 1개뿐이다 | source set 신설 → 설정 비용만 크다 |

## 6. 동작 확인 방법

- 전체 검증(단일 Gradle 호출, Docker 필요):

  ```bash
  ./gradlew test architectureTest :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest :apps:api:integrationTest :apps:batch:integrationTest :infrastructure:api:integrationTest --parallel --continue --offline --no-daemon
  ```

- 계약별 테스트:
  - domain 범위·정규화: `./gradlew :domain:test --tests '*PremiumServiceTest'`
  - Facade 오류 변환: `./gradlew :apps:api:test --tests '*PremiumFacadeTest' --tests '*NotificationSubscriptionFacadeTest'`
  - E2E(실제 MySQL): `./gradlew :apps:api:integrationTest --tests '*RangeErrorContractE2ETest' --tests '*PremiumControllerE2ETest'`
  - Redis 이전: `./gradlew :infrastructure:api:integrationTest --tests '*RedisRefreshSessionStoreIntegrationTest'`
- 수동 확인: `http/api/premiums.http`의 샘플이 24h 이내 history, 24h 초과 자르기, `from == to` 400, 집계 1m/1h/1d, 역전 400을 담고 있다.
- 완료 기준 15개와 증거는 `docs/work/issue-219-api-premium-contract/dod.md`에 있다.

## 7. 후속·리스크·함정

- **외부 계약이 바뀐다.** 소비자는 web 하나이고, 호출별 대조는 design.md D4-a에 있다. 결론은 빠지는 버킷이 없고 `from >= to`를 보내지 않는다는 것이다.
- **web 잔여:** #223 머지로 `hasMore` 타입·mock은 사라졌다. `boxChartData.ts:217` 주석 "서버는 `to` 버킷(기존 첫 행)도 돌려준다"만 틀린 설명으로 남았다. 동작은 맞다 — `prependRows`는 기존 첫 행보다 이른 행만 붙이고, `mergeAggregationRows`는 들어온 첫 행부터 교체한다.
- **premium 원시 row writer가 없다.**
  - history 엔드포인트는 새 row가 쌓이지 않는 테이블을 읽는다.
  - `JpaPremiumRepositoryAdapter.kt:29`의 `save`는 호출자가 없고, `Premium.kt:18` `@Table(name="premium")`에 `INSERT`하는 곳도 없다.
  - writer를 되살릴지 엔드포인트를 없앨지는 별도 이슈로 다룬다.
- **다른 이슈 소유 잔여:**
  - `VerifiedBalanceNoCacheArchitectureTest.kt:51,422`의 `CacheWarmupService` 문자열(#222).
  - 쓰는 곳이 없어진 `PremiumCommand.kt`(#218).
  - `PROJECT_STATUS.md:14`의 "cache warmup" 표기.
- **커버리지:** Redis 테스트가 unit `test`에서 빠져 `RedisRefreshSessionStore`는 unit jacoco 집계(`test.exec`만 모은다)에서 빠진다. 로컬 `jacocoTestReport jacocoTestCoverageVerification`(f38a2d22, dev 머지 뒤 67877dd4)은 exit 0으로 기준을 넘었다. 최종 증거는 CI artifact다.
- **함정:**
  - 테스트 파일 몇 개(`PremiumControllerE2ETest.kt`, `MemberControllerE2ETest.kt`, `PremiumRepositoryTest.kt`)는 CRLF/LF가 섞여 있다. 편집기가 줄바꿈을 통째로 바꾸면 diff가 파일 전체로 커진다.
