# #218 domain: 쓰지 않는 포트·메서드·분기 제거, 중복 헬퍼 통합

- 이슈: https://github.com/geonyeop123/premium-spread/issues/218 (상위 #210 wave 2, W2-1)
- 트랙: **L** — 근거: 컴파일을 맞추려면 `domain`·`apps:api`·`apps:batch`·`infrastructure:common` 4개 모듈을 함께 바꿔야 한다.
  동작은 바꾸지 않는다. 도달 불가 분기 2개는 지워도 결과가 같다는 것을 아래 근거로 보인다.

## 문제

domain 모듈에 몇 가지 코드가 쌓여 있다.

- 구현도 주입도 없는 port 5개, 쓰지 않는 enum·메서드
- 주입하는 곳이 없는 `@Service`
- 절대 타지 않는 분기
- 같은 식을 세 군데에 복사한 private 헬퍼

이런 코드는 읽는 사람이 "어디서 쓰지?"를 매번 찾게 만든다. domain coverage(85% 게이트)도 실제로 쓰는 코드와 무관한 줄로 채워진다.
삭제 대상과 통합 방향은 이슈 "정해진 것"이 이미 정했다. 이 문서는 그 결정을 코드로 옮길 때 남는 세부 결정만 적는다.

## 결정

### 삭제 (참조 0 — 착수 시 grep 재확인 완료, 2026-12-16 dev `9a9e84b8`)

| # | 대상 | 결정 |
|---|---|---|
| D1 | `aggregation/AggregationPorts.kt`의 `TickerAggregationReadPort`·`TickerAggregationWritePort`·`PremiumAggregationWritePort`, `market/MarketPorts.kt`의 `TickerWritePort`, `premium/PremiumPorts.kt`의 `PremiumWritePort` | 지운다. 남는 import도 지운다 |
| D2 | `notification/NotificationDelivery.kt`의 `enum DeliveryStatus` | 지운다 |
| D3 | `PremiumPolicy.calculateRate` | 지운다 |
| D4 | `TickerRepository.findLatestKorea`·`findLatestForeign` (default 메서드) | 지운다 |
| D5 | `exchangerate/ExchangeRateService.kt`와 그 단위 테스트 | 지운다. `BatchComponentScanBoundaryTest`의 import와 목록 한 줄도 지운다. 이 테스트는 "batch context에 있으면 안 되는 bean" 목록이라, 클래스가 사라지면 그 항목도 의미가 없다. 시각 검증과 pair 검증은 `ExchangeRateRepository`/adapter가 맡는다 |

각 항목의 "grep 0건" 증거는 PR 본문에 명령과 출력으로 남긴다(AC3).

### 도달 불가 분기

| # | 대상 | 결정과 근거 |
|---|---|---|
| D6 | `BaseEntity.guard()`와 `@PrePersist @PreUpdate validateBeforeWrite()` | 둘 다 지운다. `guard`를 override하는 클래스가 저장소 전체에 0개라 콜백은 늘 `Unit`을 반환한다. 엔티티 생성자의 `require`·도메인 메서드 검증은 그대로다 |
| D7 | `AccountLiveSeriesWindow.of`의 `if (duration.isNegative) 0 else …` | `duration.seconds + (nano>0 ? 1 : 0)`만 남긴다. 바로 위에서 `end = if (requestedEnd.isBefore(start)) start else requestedEnd`로 고정하므로 `Duration.between(start, end)`는 음수가 될 수 없다 |

### 단순화

| # | 대상 | 결정 |
|---|---|---|
| D8 | `TradePreparation.registerTarget(…, at: Instant)` | 본문에서 `at`을 쓰지 않으므로 파라미터를 지운다. 호출부(api Facade 1곳, domain·api·batch 테스트)를 같이 고친다 |
| D9 | `BoxTransferPlanner.ExactTransfer`의 `entryKrw`·`krwAfter` | 두 생성 지점 모두 같은 값을 넣으므로 `krwAfter`를 지우고 `entryKrw` 하나만 남긴다 |
| D10 | `PositionChangePolicy`의 `nextWarned = koreaOnlyManual && (warned \|\| warning)` | `nextWarned = koreaOnlyManual`. `warning`이 `koreaOnlyManual && !warned`라서 `koreaOnlyManual`이 참이면 `warned \|\| warning`은 항상 참이다 |
| D11 | `PremiumPolicy.ENTITY_SCALE`·`API_DISPLAY_SCALE`(둘 다 2)과 `normalizeEntity`·`normalizeDisplay` | `DISPLAY_SCALE = 2`와 `normalizeDisplay` 하나로 합친다. `PremiumCalculation`의 `entityPremiumRate`·`apiDisplayPremiumRate`도 같은 값이라 `displayPremiumRate` 하나로 합친다. 남기는 이름을 `normalizeDisplay`로 정한 이유는 `PremiumSnapshot.apiDisplayPremiumRate`(W2-2 소관 파일)가 이미 그 이름을 부르고 있어서다. 그 파일을 건드리지 않아도 된다. api의 `TradePreparationFacade`가 부르는 `normalizeEntity`는 `normalizeDisplay`로 바꾼다(컴파일 추종 1줄) |
| D12 | `AccountPnlBreakdown`의 private `premiumPercent`·`entryPremiumPercent`, `AccountNetPnl`의 private `vwap` | 지우고 호출부가 `HedgeQuote.*`를 직접 부른다 |
| D13 | `AccountAlertPolicy.decide`의 `gap: ReferenceGap? = null`, `episode: OpenEpisodeRef? = null` | 기본값을 지운다. 운영 호출부(`AccountPnlMonitorJob`)는 이미 둘 다 넘긴다. 테스트 호출부는 `null`을 명시한다 |

### 중복 통합

| # | 대상 | 결정 |
|---|---|---|
| D14 | 쿨다운 판정(`PremiumSwingPolicy`·`BoxExtremePolicy`·`PremiumExtremePolicy`의 같은 private `cooledDown`) | `MarketAlertState`에 `fun cooledDown(cooldown: Duration, now: Instant): Boolean`을 두고 세 private을 지운다. 판정은 데이터(`lastNotifiedAt`) 쪽에 둔다. `lastNotifiedAt == null`이면 true, 아니면 `Duration.between(last, now) >= cooldown`(경계 포함)이다 |
| D15 | zone 정시 내림(`BoxHourlyPolicy.floorHour` private, `NetPercentSwingPolicy.bucketStart`) | `domain/common/time/HourBucket.kt`의 `object HourBucket { fun start(at: Instant, zone: ZoneId): Instant }` 하나로 합친다. 두 정책 모두 이 함수를 부르고, `NetPercentSwingPolicy.bucketStart`와 private `floorHour`는 지운다. `BoxHourlyPolicy`의 정수 시간 오프셋 전제 KDoc은 호출부에 남긴다. ownermarket이 accountpnl 정책을 부르는 의존을 만들지 않으려고 중립 패키지에 둔다. 기존 `NetPercentSwingPolicyTest`의 bucketStart 경계 단언은 `HourBucketTest`로 옮긴다. `AccountPnlAlertContent.hourly`는 `ZonedDateTime`의 `hour`도 함께 쓰므로 이번 범위에서 빼고 그대로 둔다(이슈 목록에 없다) |
| D16 | leg 상태(`isOpen`·`hedged`·`isFlat`)와 `ReferenceLegs` 생성 | `PositionLegs`에 계산 프로퍼티 `isOpen`·`hedged`·`isFlat`을 둔다. `PositionEpisodePolicy`·`PositionGuard`·`ReferenceStep`이 이 프로퍼티를 쓴다. `ReferenceLegs`에 companion `of(legs: PositionLegs)`와 `of(position: AccountHedgePosition)`을 둔다. 앞의 것은 `PositionEpisodePolicy.referenceOf`를, 뒤의 것은 `ReferenceStep.holding`을 대신한다. 둘을 따로 두는 이유는 입력이 다르기 때문이다. `holding`은 dust 정규화 전 snapshot 원값을 쓰고, `PositionLegs`는 정규화된 leg다. 하나로 합치면 기준값이 바뀔 수 있다. DB 컬럼으로 `ReferenceLegs`를 복원하는 infra adapter는 바꾸지 않는다 |
| D17 | `LiquidationProximityContent`의 하드코딩 `"10%p"` 2곳 | `LiquidationProximityPolicy.REARM_WIDTH`로 문자열을 만든다. 렌더링 결과 문자열은 같다 |
| D18 | `LedgerEpisode.status: String` | domain에 `enum class LedgerEpisodeStatus { OPEN, CLOSED }`를 두고 필드 타입을 바꾼다. 값 두 개는 DB CHECK 제약(`V24` `ck_account_position_episode_status`)과 같다. `hasPendingEvent`는 `status == LedgerEpisodeStatus.CLOSED`로 비교하고 private `STATUS_CLOSED`는 지운다. infra `JdbcAccountPnlLedgerReader`는 `LedgerEpisodeStatus.valueOf(getString("status"))`로 읽는다. CHECK 제약 때문에 다른 값은 들어올 수 없다. api `AccountPnlLedgerFacade`는 `status.name`으로 Result에 넣는다. Result·Response·JSON은 String 그대로라 **API 계약은 바뀌지 않는다** |

### 테스트 정리

| # | 대상 | 결정 |
|---|---|---|
| D19 | `AuthPortsTest`의 getter-only 테스트(`refresh session은 원문 대신 hash와 family generation을 보유한다`), `PremiumPairContractTest`의 abstract-method 리플렉션 테스트 | 지운다. 컴파일러가 이미 보장하는 것만 단언한다 |
| D20 | `OwnerAlertRoutingTest`의 `EMAIL_ONLY 는 모든 종류가 메일만`·`메일과 Discord 를 모두 쓰면 기본 표대로` | 지운다(이슈 결정). `resolve`는 종류와 무관한 한 식이고, 같은 단언을 종류별 테스트(`OwnerOpsAlertKindTest`·`OwnerMarketAlertKindTest`·`OwnerAccountAlertKindTest`의 EMAIL_ONLY 테스트와 email+discord 라우팅 테스트)가 이미 한다. (리뷰 정정) 종류별 테스트는 27종 중 14종만 돈다. 남는 근거는 `resolve`와 `EMAIL_ONLY` 구성(`entries.associateWith`)에 종류 분기가 없다는 점이다 |
| D21 | `accountpnl/*Test.kt`의 private `korea(`·`foreign(`·`pnl(` 빌더 | 같은 패키지 `LedgerFixtures.kt`(이미 `ledgerEpisode` 공용 빌더가 있다)에 named-parameter 빌더를 둔다. `koreaSpot(...)`·`foreignPerp(...)`는 모든 필드가 이름 붙은 기본값을 가진다. leg용은 `koreaLeg(q, avg)`·`foreignLeg(q, entry)`다. 테스트마다 다른 기본값은 호출할 때 인자로 넘겨 **단언값이 그대로**이게 한다. `pnl(...)`은 테스트마다 시그니처가 크게 달라, 공용 빌더 조합으로 줄어드는 것만 옮기고 고유 조립은 남긴다. `DomainTestFixtures`(루트 패키지)는 ticker·premium 전용이라 accountpnl 빌더를 넣지 않는다 |

## 영향 밖

- `premium/PremiumService.kt`, `PremiumSnapshot`·`PremiumAggregationSnapshot` 보조 생성자, `NotificationSubscription`의 symbol 진입점: #219 소관이라 건드리지 않는다.
- 다른 모듈은 컴파일 추종 변경만 한다. 바꾸는 곳은 아래가 전부다.
  - `apps/api`: `TradePreparationFacade.kt` 2줄(normalize·registerTarget), `AccountPnlLedgerFacade.kt` 1줄(`status.name`)과 테스트 호출부
  - `apps/batch`: `BatchComponentScanBoundaryTest` 2줄, registerTarget을 부르는 integrationTest
  - `infrastructure/common`: `JdbcAccountPnlLedgerReader.kt` 1줄, 그 integrationTest의 단언
- API 응답·DB 스키마·Redis·알림 문구는 바뀌지 않는다. `"10%p"`는 같은 문자열로 렌더링된다.

## 위험

- **D16 기준값 변화**: `ReferenceLegs` 생성을 하나로 합치면 dust 정규화 여부가 바뀔 수 있다. 그래서 factory를 둘로 나눴다. 기존 `ReferenceStepTest`·`PositionEpisodePolicyTest`가 통과하는지로 확인한다.
- **D21 기본값 차이**: 빌더를 공용으로 바꿀 때 어떤 테스트의 기본값이 공용 기본값과 다르면 단언이 조용히 의미를 바꿀 수 있다. 테스트 파일의 기존 단언 숫자는 바꾸지 않는다. 바뀌어야 통과한다면 빌더 인자로 원래 값을 넘긴다.
