# #172 박스 조회 API — 날짜 구간·오늘 위치 (구현 결정)

- 설계 정본: `docs/work/kimp-box-chart-ui/design.md` §4.1 D1~D6, §7 API 항목(2026-12-02 승인). 이 문서는 정본을 바꾸지 않고, 구현할 때 정해야 하는 세부 결정만 적는다.
- 트랙: feature-track **L** — domain·infrastructure:common·apps:api 3개 모듈에 걸친다. 브레인스토밍은 정본 승인으로 갈음한다.
- 기준 커밋: dev `aaf2938`. 정본 §3 현행 사실 S7~S12를 다시 확인했고 S7 한 가지만 달랐다(아래 I7).

## 구현 결정

| ID | 결정 | 근거 |
|---|---|---|
| I1 | `PremiumBoxStore.findRange(pair, from, to): List<PremiumBox>`. `[from, to)`, `box_date` 오름차순이다. `from > to` 면 `require` 위반이고, `from == to` 면 빈 목록을 돌려준다. `JdbcPremiumBoxStore` 는 `find` 와 같은 컬럼과 매퍼로 `WHERE pair AND box_date >= ? AND box_date < ? ORDER BY box_date` 를 실행한다. utf8mb4_unicode_ci 비교라 원시 `btc` 행도 `BTC` 조건에 걸리고, `Symbol()` 이 대문자로 정규화하므로 변환 뒤 `pair` 비교로는 잡히지 않는다. 그래서 매퍼는 `Symbol`·`Exchange` 로 바꾸기 **전에** 원시 문자열(symbol·korea_exchange·foreign_exchange)이 요청 pair 의 `code`·`name` 과 정확히 같은지 `check` 한다. `find`·`findRange` 가 같은 매퍼를 쓴다(codex 스펙 리뷰 ISSUE-2). 그 다음 `PremiumBox` init 의 `require` 도 통과해야 한다. 매퍼가 한 행에서 예외를 내면 `query` 전체가 실패하므로 부분 목록은 나오지 않는다 | D3, 아키텍처 규칙 "손상 row 하나라도 있으면 부분 결과 금지" |
| I2 | `PremiumFacade` 에 `findBoxes(PremiumCriteria.FindBoxes)`·`findTodayBox(PremiumCriteria.FindTodayBox)` 를 더한다. 생성자에 Domain 포트 `PremiumBoxStore` 와 `Clock`(api 의 `apiClock` bean)을 받는다. infrastructure 타입은 참조하지 않는다 | D4, Controller→Facade 단일 주입 |
| I3 | 구간 검증: `from > to` 거부, `ChronoUnit.DAYS.between(from, to) > 60` 거부(60일 통과, 61일 거부). `missingDates` 는 `[from, to)` 의 각 날짜 중 결과에 없는 날짜를 오름차순으로 담는다 | D1 |
| I4 | 오늘: `clock.instant().atZone(Asia/Seoul).toLocalDate()`. 박스는 `store.find(MarketPair.default(symbol), today)`, 현재값은 `premiumService.findLatestSnapshot(pair)` 를 쓴다. `fresh` 는 `MarketEvidence.current(snapshot, pair, now) != null` 이다. #161·#162 알림이 쓰는 10초 기준과 같은 함수이고, 음수 나이는 0으로 본다 | D2 |
| I5 | `current.rate`·위치·거리는 모두 스냅샷의 **원값 `premiumRate`** 로 계산한다. #162 요약·알림이 `PremiumBoxPosition.of(box, snapshot.premiumRate)` 를 쓰므로 같은 값이 나와야 한다. 거리 = `entry.value − rate`, `exit.value − rate`(반올림 없음, %p). `position = {kind: WITHIN\|ABOVE_HIGH\|BELOW_LOW, percentile: Int?}` 이고, percentile 은 WITHIN 일 때만 값이 있다 | D2, S11 |
| I6 | 응답 DTO: `PremiumResponse.BoxRange{boxes, missingDates}`, `PremiumResponse.Box{boxDate, windowFrom, windowTo, entry, mid, exit, high, low, sampleCount, expectedCount, computedAt}`, `PremiumResponse.BoxLevel{percentile, value}`, `PremiumResponse.BoxToday{boxDate, box, current, position, distanceToEntry, distanceToExit}`, `PremiumResponse.BoxCurrent{rate, observedAt, fresh}`, `PremiumResponse.BoxPosition{kind, percentile}`. Jackson 기본값(ALWAYS) 그대로 null 필드도 키를 남긴다. **단위**: `BoxLevel.percentile` 은 0~1 비율(DB `DECIMAL(4,3)`, 예 `0.300`), `BoxPosition.percentile` 은 0~100 정수다(최종 리뷰 Minor 2). `PremiumResult.Box` 는 도메인 `PremiumBox` 를 공개 계약에 노출하지 않으려고(architectureTest) Facade private 매퍼로 만든다. Application 쪽은 같은 이름의 `PremiumResult.*` 와 `PremiumCriteria.FindBoxes(symbol, from, to)`·`FindTodayBox(symbol)` 를 둔다 | 네이밍 규칙(inner class) |
| I7 | **오류 상태(열린 결정 O1)**: 정본 D5 는 "`INVALID_PREMIUM_INPUT` 400" 이라고 적었지만, 현행 `GlobalExceptionHandler` 는 `INVALID_PREMIUM_INPUT` 을 **422** 로 매핑한다. 집계 API 도 422 다. 날짜 형식 오류와 누락은 Spring 바인딩(`@RequestParam LocalDate`, `@DateTimeFormat(iso = DATE)`)에서 `MethodArgumentTypeMismatchException`·`MissingServletRequestParameterException` 으로 끝나며 **400 `INVALID_ARGUMENT`** 가 된다. 집계 API 의 `Instant` 파라미터와 같은 동작이다. 추천: 이 현행 계약을 따른다. 의미 오류(from>to·60일 초과·잘못된 symbol)는 422 `INVALID_PREMIUM_INPUT`, 형식 오류는 400 `INVALID_ARGUMENT` 다 | 정본 D5 의 의도는 "집계 API 의 `translateInvalidInput` 패턴 재사용"이다 |
| I8 | 배선 검증: apps:api 통합 테스트 하나로 실제 Spring context·MySQL 에서 두 경로를 호출한다(`JdbcPremiumBoxStore` bean 주입과 JSON 직렬화를 확인한다) | S10 "api 에서도 bean 으로 쓸 수 있다"를 실측한다 |
| I9 | `PublicEndpointPolicy` 는 바꾸지 않는다. 이미 `GET /api/v1/premiums/**` 가 공개이므로 테스트에 두 경로 단정만 더한다. `http/api/premiums.http` 에 두 요청을 더한다 | D6 |

## 열린 결정

| # | 질문 | 선택지 | 추천 |
|---|---|---|---|
| O1 (결정: **A**, 2026-12-02 조율 세션 승인. 정본 D5 문구도 이 PR 에서 정정) | 입력 오류의 HTTP 상태 | (A) 현행 계약을 따른다: 의미 오류는 422 `INVALID_PREMIUM_INPUT`, 날짜 형식·누락은 400 `INVALID_ARGUMENT`. (B) 정본 문구대로 의미 오류도 400 으로 한다. 새 `ApplicationError` 가 필요하거나 기존 매핑을 바꿔야 하고, 매핑을 바꾸면 기존 집계·히스토리 API 의 422 계약이 깨진다 | **A** |

## 리뷰 이력

| 차수 | 지적 | 판정 | 반영 |
|---|---|---|---|
| codex 스펙 1차 ISSUE-1 (high) | 정본 D5 400 ↔ 현행 422 불일치를 승인 없이 구현 계약으로 씀 | ACCEPT | O1 으로 계약 승인 때 결정받는다. 승인 전 FROZEN 금지 |
| codex 스펙 1차 ISSUE-2 (high) | 소문자 symbol 손상 행이 `Symbol` 대문자 정규화로 pair 검사를 우회 | ACCEPT | I1 원시 문자열 검사, AC3 에 소문자 행 사례 추가 |
| 최종 리뷰(Claude) Minor 1~3 | 박스 필드 매핑 전체 미단정, percentile 픽스처 단위, stale 시 box 유지 미단정 | ACCEPT | 4383b84 테스트 보강 |
| 최종 리뷰(Claude) Minor 4 | KST 상수 이중 정의(Facade·PremiumBoxBaselineJob) | 보류 | 둘 다 Asia/Seoul 고정, 도메인 상수 통합은 batch 까지 건드려 범위 밖 — 후속 제안 |
| codex 스펙 1차 ISSUE-3 (medium) | AC7 이 두 요청을 구별하지 못함, R2 가 http 샘플을 검사하지 않음 | ACCEPT | AC7 을 두 패턴으로 분리, R2 설명 정정 |

## 하지 않는 것

- Flyway migration, ADR, `PublicEndpointPolicy` 본문 변경, 웹(apps/web) 변경, 기존 `/current`·`/aggregation` 동작 변경
