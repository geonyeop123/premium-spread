# 개발자 이해문서 — feat: 박스 조회 API — 날짜 구간·오늘 위치 (#172)

- PR: https://github.com/geonyeop123/premium-spread/pull/178
- 브랜치: feat/issue-172-box-query-api ← dev
- 작성: 2026-12-02 · 문맥: warm

## 1. TL;DR
- 웹 박스 화면(#174)이 쓸 공개 API 두 개를 추가했다. 하나는 날짜 구간의 30일 박스 목록(`/premiums/box/{symbol}?from&to`)이고, 다른 하나는 오늘 박스와 현재 김프의 위치(`/premiums/box/{symbol}/today`)다.
- Domain 포트 `PremiumBoxStore.findRange` 와 JDBC 구현을 더했다. 원시 문자열 비교로 다른 쌍이나 소문자 symbol 행을 막고, 손상 행이 하나라도 있으면 부분 결과 없이 예외를 낸다.
- 위치 계산은 #162 알림과 같은 `PremiumBoxPosition`·`MarketEvidence`(10초 신선도)를 재사용한다. 그래서 화면 값과 알림 값이 갈리지 않는다.

## 2. 왜
- **배경**: 박스 기준선(#159)은 `premium_box_baseline` 에 하루 한 행 저장된다. 하지만 조회 API 가 없어서 웹에서 박스선을 그릴 수 없었다. 상위 설계 `docs/work/kimp-box-chart-ui/design.md` §4.1 D1~D6 이 이 API 를 확정했다.
- **목표**: 웹이 계산식을 다시 짜지 않고 저장 행과 서버 계산 결과만 받게 한다(정본은 저장 행).
- **제약**
  - 오늘 = 주입 Clock 의 Asia/Seoul 날짜다. 서버 기본 시간대에 의존하지 않는다.
  - 범위는 저장소 규칙인 `[from,to)` 이고 최대 60일이다.
  - MarketPair 를 보존한다(기본 쌍만).
  - migration·ADR 은 만들지 않는다.

## 3. 무엇을 바꿨나

| 모듈 | 파일 | 변경 |
|---|---|---|
| domain | `ownermarket/PremiumBox.kt` | `PremiumBoxStore.findRange(pair, from, to)` |
| infrastructure:common | `JdbcPremiumBoxStore.kt` | `findRange` 를 구현했다. `find`·`findRange` 가 같이 쓰는 매퍼는 `Symbol`/`Exchange` 로 바꾸기 **전에** 원시 문자열을 비교한다 |
| apps:api | `PremiumFacade.kt`, `PremiumDtos.kt` | `findBoxes`·`findTodayBox`, Criteria/Result DTO 를 더했다. 생성자에 `PremiumBoxStore`·`Clock` 을 추가했다 |
| apps:api | `PremiumController.kt`, `PremiumResponse.kt` | 두 GET 경로와 Response DTO 를 더했다 |
| 테스트 | `PremiumFacadeBoxRangeTest`, `PremiumFacadeTodayBoxTest`, `PremiumControllerTest`, `JdbcPremiumBoxStoreIntegrationTest`, `PublicEndpointPolicyTest`, `PremiumBoxE2ETest`(신규 integrationTest) | AC1~AC6 |
| apps:batch 테스트 fake | `OwnerMarketTestFakes.kt`, `PremiumBoxBaselineJobTest.kt` | 포트 메서드 추가로 fake 에 `findRange` 를 넣었다 |
| 문서 | `http/api/premiums.http`, `.ai/PROJECT_STATUS.md`, `.ai/architecture/ARCHITECTURE_DESIGN.md`, 정본 design D5 정정 | |

## 4. 설계

```mermaid
sequenceDiagram
  participant W as Web
  participant C as PremiumController
  participant F as PremiumFacade
  participant S as PremiumBoxStore (domain port)
  participant J as JdbcPremiumBoxStore
  participant P as PremiumService
  W->>C: GET /box/BTC?from=2026-11-01&to=2026-12-01
  C->>F: findBoxes(FindBoxes)
  F->>F: from<=to, 일수<=60, MarketPair.default
  F->>S: findRange(pair, from, to)
  S->>J: SELECT ... box_date >= from AND < to ORDER BY box_date
  J-->>F: List<PremiumBox> (손상·다른 쌍 행이면 예외)
  F-->>C: BoxRange{boxes, missingDates}
  W->>C: GET /box/BTC/today
  C->>F: findTodayBox
  F->>F: today = clock.instant() @ Asia/Seoul
  F->>S: find(pair, today)
  F->>P: findLatestSnapshot(pair)
  F->>F: fresh = MarketEvidence.current(...) != null
  F-->>C: BoxToday{box?, current?, position?, distance?}
```

```mermaid
flowchart TD
  A{box 있음?} -->|아니오| N[position·거리 null]
  A -->|예| B{snapshot 있음?}
  B -->|아니오| N
  B -->|예| D{now - observedAt <= 10초?}
  D -->|아니오| N2[current.fresh=false, position·거리 null, box 유지]
  D -->|예| Y[position = PremiumBoxPosition.of, 거리 = P30/P80 - rate]
```

## 5. 주요 결정과 버린 대안
- **오류 상태(O1=A)**
  - 정본 D5 는 "INVALID_PREMIUM_INPUT 400" 이라고 적었지만, 현행 `GlobalExceptionHandler` 는 이 오류를 422 로 매핑한다.
  - 의미 오류(from>to, 60일 초과, 잘못된 symbol)는 422 `INVALID_PREMIUM_INPUT` 이다. 날짜 형식 오류·누락은 Spring 바인딩에서 400 `INVALID_ARGUMENT` 가 된다. 집계 API 와 같은 동작이다.
  - 400 으로 맞추려면 기존 매핑을 바꿔야 해서 집계·히스토리 API 의 422 계약이 깨진다. 그래서 그 대안은 버렸다. 조율 세션이 승인했고 정본 D5 문구도 정정했다.
  - **이슈 #172 본문의 "400" 과 다르다.**
- **원시 문자열 비교(codex 스펙 리뷰 지적)**
  - `utf8mb4_unicode_ci` 는 대소문자를 구분하지 않는다. 그래서 `btc` 행도 `symbol = 'BTC'` 조건에 걸린다. 게다가 `Symbol()` 이 대문자로 정규화하므로, 변환한 뒤의 pair 비교로는 이 행을 못 잡는다.
  - 그래서 매퍼가 원시 문자열을 먼저 비교한다. 기존 `find` 도 같은 매퍼를 쓴다(동작 변경 — 7절).
- **raw `premiumRate` 사용**
  - #162 요약·알림이 원값으로 `PremiumBoxPosition.of` 를 부르므로 같게 맞췄다.
  - `/current` 의 `apiDisplayPremiumRate`(2자리 반올림)는 쓰지 않는다.
- **Result 가 도메인 타입을 노출하지 않음**
  - `PremiumResult.Box.from(PremiumBox)` 를 두면 architectureTest("facade public contracts do not expose domain types")가 실패한다.
  - 그래서 매핑을 Facade private `toBox` 에 둔다. 기존 `toDetail` 과 같은 패턴이다.
- **today 는 항상 200**: 박스나 스냅샷이 없어도 404 로 바꾸지 않는다. `/current` 와 다르며, 웹이 빈 상태를 그리기 위해서다.

## 6. 동작 확인 방법
```bash
./gradlew test architectureTest :infrastructure:common:integrationTest :apps:api:integrationTest --parallel --continue --offline --no-daemon
./gradlew :apps:api:test --tests 'io.premiumspread.application.premium.PremiumFacade*' --tests '*PremiumControllerTest' --offline
./gradlew :infrastructure:common:integrationTest --tests '*JdbcPremiumBoxStoreIntegrationTest' --offline
./gradlew :apps:api:integrationTest --tests '*PremiumBoxE2ETest' --offline
```
- 로컬에서 수동 호출은 `http/api/premiums.http` 의 박스 두 요청으로 한다.
- 판별력 확인은 DoD 증거 로그에 있다. 확인한 항목은 다음과 같다.
  - Controller 를 되돌리면 6건이 실패한다.
  - 공개 정책을 좁히면 정책 테스트 1건과 E2E 2건이 실패한다.
  - high/low 를 바꾸면 매핑 테스트 2건이 실패한다.
  - CHECK 복원 줄을 빼면 다른 테스트가 실패한다.

## 7. 후속·리스크·함정
- **동작 변경**: 기존 `JdbcPremiumBoxStore.find` 도 이제 원시 symbol·exchange 가 요청 pair 와 정확히 같지 않은 행에서 `IllegalStateException` 을 던진다. 이전에는 소문자 행을 정규화해서 조용히 돌려줬다. 호출부별 영향은 다음과 같다.
  - `OwnerMarketSignalJob` 은 `attempt("box")` 로 감싸므로 박스 신호만 보류된다.
  - `PremiumBoxBaselineJob` 은 `JobResult.Failure` 가 된다.
  - 그런 행은 수동 INSERT 로만 생긴다.
- **percentile 단위**: `box.entry.percentile` 같은 박스 단은 0~1 비율(`0.300`)이고, `position.percentile` 은 0~100 정수다. 웹(#174)에서 섞어 쓰지 않도록 주의해야 한다.
- **KST 상수가 두 곳에 있음**: `PremiumFacade.KST` 와 `PremiumBoxBaselineJob.BOX_ZONE`. 지금은 둘 다 `Asia/Seoul` 이다. 한쪽만 바꾸면 API 의 "오늘" 과 box_date 가 어긋난다. 도메인 상수로 합치는 일은 후속 후보다.
- **테스트 함정**
  - `JdbcPremiumBoxStoreIntegrationTest` 의 손상 행 테스트는 CHECK 를 `NOT ENFORCED` 로 끈다. `LatestSchemaFixture` 의 fingerprint 는 ENFORCED 상태를 보지 않으므로, 테스트가 `finally` 에서 직접 복원한다.
  - `DatabaseCleanUp` 은 JPA 테이블만 비운다. 그래서 E2E 는 `premium_box_baseline` 을 직접 DELETE 한다.
