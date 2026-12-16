# plan — issue-218-domain-cleanup

계약: `dod.md`(FROZEN), 결정: `design.md`. 구현은 전부 메인 세션이 한다. 위임 조건(파일이 겹치지 않는 독립 묶음 2개 이상, 남은 태스크 8개 이상)에 해당하지 않는다.
태스크마다 커밋한다. 커밋 직전 검증은 아래 "커밋 전" 명령이다. 전체 검증(AC1)은 모든 태스크와 리뷰 수정이 끝난 뒤 한 번 돌린다.

## T1 삭제와 도달 불가 분기 (D1~D7) — AC3

- 지울 것
  - port 5개: `aggregation/AggregationPorts.kt`, `market/MarketPorts.kt`, `premium/PremiumPorts.kt`
  - `notification/NotificationDelivery.kt`의 `DeliveryStatus`
  - `premium/PremiumPolicy.kt`의 `calculateRate`
  - `ticker/TickerRepository.kt`의 default 메서드 2개
  - `exchangerate/ExchangeRateService.kt`와 그 테스트
  - `BaseEntity`의 `guard`·`validateBeforeWrite`와 남는 import
  - `AccountLiveSeriesWindow.of`의 음수 분기
- 다른 모듈: `apps/batch/src/integrationTest/.../BatchComponentScanBoundaryTest.kt` import 1줄과 목록 1줄
- 테스트: 기존 `AccountLivePositionTest`(window 길이), `BaseEntityTest`가 그대로 통과한다
- 커밋 전: AC3 grep 두 개 0줄, `./gradlew :domain:test :apps:batch:compileIntegrationTestKotlin --offline --no-daemon`

## T2 단순화 (D8~D13) — R3

- D8 `TradePreparation.registerTarget(desiredEntryPremiumRate, boundBalanceSnapshotId, boundBalanceBasis)`
  - 호출부 전부에서 마지막 인자를 지운다. api main `TradePreparationFacade`, domain 테스트, api test·integrationTest, batch integrationTest
- D9 `ExactTransfer`의 `krwAfter`를 지운다. `BoxTransferPlannerTest`의 주석도 맞춘다
- D10 `nextWarned = koreaOnlyManual`
- D11 `PremiumPolicy`
  - `DISPLAY_SCALE`·`normalizeDisplay`만 남긴다. `PremiumCalculation`은 `(foreignPriceInKrw, storagePremiumRate, displayPremiumRate)`
  - `Premium.kt`가 `displayPremiumRate`를 쓴다. api `TradePreparationFacade`는 `normalizeDisplay`를 부른다
  - `PremiumPolicyTest`·`PremiumTest`를 갱신한다. 반올림 단언값(1.2349→1.23, 1.2350→1.24, -1.2350→-1.24)은 그대로 둔다
- D12 private 래퍼 3개를 지우고 `HedgeQuote.*`를 직접 부른다
- D13 `AccountAlertPolicy.decide(state, round, settings, zone, gap, episode)`. 기본값을 지우고 테스트가 `null`을 명시한다
- 커밋 전: `./gradlew :domain:test :apps:api:test :apps:api:compileIntegrationTestKotlin :apps:batch:compileIntegrationTestKotlin :apps:batch:test --offline --no-daemon`

## T3 중복 통합 (D14~D17) — AC4~AC7

- D14 `MarketAlertState.cooledDown(cooldown: Duration, now: Instant): Boolean`
  - 세 정책의 private 함수를 지운다
  - 신규 테스트 `MarketAlertModelTest`: `lastNotifiedAt` null이면 true, 경과 == cooldown이면 true, cooldown - 1ns면 false
- D15 `common/time/HourBucket.kt`의 `object HourBucket { fun start(at: Instant, zone: ZoneId): Instant }`
  - `NetPercentSwingPolicy.bucketStart`와 `BoxHourlyPolicy.floorHour`를 지운다. `AccountAlertPolicy`·`BoxHourlyPolicy`가 `HourBucket.start`를 부른다
  - 신규 `HourBucketTest`: 옮긴 경계 단언 3개
- D16 `PositionLegs`
  - 프로퍼티 `isOpen`·`hedged`·`isFlat`을 둔다
  - `ReferenceLegs.of(legs: PositionLegs)`와 `ReferenceLegs.of(position: AccountHedgePosition)`을 둔다
  - `PositionEpisodePolicy`·`PositionGuard`·`ReferenceStep`이 이것을 쓴다
  - 신규 테스트
    - `AccountAlertStateTest`: 4조합 상태
    - `PositionEpisodePolicyTest`: of(legs)·of(position)이 short·long 모두 절댓값
- D17 `LiquidationProximityContent` 상수에 `REARM_WIDTH`를 보간한다. 기존 `LiquidationProximityContentTest`가 문구 불변을 단언한다
- 커밋 전: `./gradlew :domain:test --offline --no-daemon`, `git grep -n '10%p' -- domain/src/main` 0줄

## T4 LedgerEpisodeStatus (D18) — AC8

- domain `AccountPnlLedger.kt`
  - `enum class LedgerEpisodeStatus { OPEN, CLOSED }`를 둔다. `LedgerEpisode.status`의 타입을 이것으로 바꾼다
  - `hasPendingEvent`가 enum으로 비교한다. `STATUS_CLOSED`를 지운다
- 다른 모듈
  - infra `JdbcAccountPnlLedgerReader`: `LedgerEpisodeStatus.valueOf(getString("status"))`
  - api `AccountPnlLedgerFacade`: `status.name`
- 테스트 갱신
  - `LedgerFixtures`(`status: LedgerEpisodeStatus = CLOSED`)
  - `AccountPnlLedgerPolicyTest`, `AccountLivePositionTest`
  - api `AccountPnlLedgerFacadeTest`
  - infra `JdbcAccountPnlLedgerReaderIntegrationTest`(enum 단언)
- `AccountPnlLedgerContractTest`의 JSON `"OPEN"`/`"CLOSED"` 단언은 바꾸지 않는다
- 커밋 전: `./gradlew :domain:test :apps:api:test :infrastructure:common:test :infrastructure:common:compileIntegrationTestKotlin --offline --no-daemon`

## T5 테스트 정리 (D19~D21) — AC9

- 지울 테스트
  - `AuthPortsTest`의 getter-only 테스트
  - `PremiumPairContractTest`의 리플렉션 테스트
  - `OwnerAlertRoutingTest`의 테스트 2개
  - 남는 import·val도 지운다
- `LedgerFixtures.kt`에 빌더를 둔다
  - `koreaSpot(...)`·`foreignPerp(...)`: 모든 생성자 필드에 이름 붙은 기본값
  - `koreaLeg(q, avg)`·`foreignLeg(q, entry)`
- accountpnl 테스트의 private `korea(`·`foreign(`을 지우고 공용 빌더를 호출한다. 파일마다 원래 기본값을 인자로 넘긴다
  - `pnl(`은 공용 빌더 조합으로 본문이 짧아지는 경우만 바꾼다
- 기대 리터럴은 바꾸지 않는다
- 커밋 전: `./gradlew :domain:test --offline --no-daemon`, AC9 grep 0줄
