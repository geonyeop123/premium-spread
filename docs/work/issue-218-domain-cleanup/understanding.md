# 개발자 이해문서 — refactor: domain 쓰지 않는 포트·메서드·분기 제거, 중복 헬퍼 통합

- PR/MR: (생성 전) · 이슈 #218
- 브랜치: refactor/issue-218-domain-cleanup ← dev
- 작성: 2026-12-16 · 문맥: warm

## 1. TL;DR
- `domain` 모듈에서 아무도 부르지 않는 port 5개, 메서드, 서비스, 도달할 수 없는 분기를 지웠다.
- 정책 여러 곳에 복사돼 있던 쿨다운 판정·정시 버킷·leg 상태 판정·재알림 폭 문구를 한 곳으로 모으고, `LedgerEpisode.status`를 문자열에서 enum으로 바꿨다.
- 동작은 바뀌지 않는다. API 응답, DB 스키마, Redis, 알림 문구는 그대로이고 다른 모듈은 컴파일에 필요한 줄만 고쳤다.

## 2. 왜
- 전수조사(#210)에서 domain에 참조 0인 코드와 복사된 헬퍼가 쌓여 있음이 드러났다. 참조 0인 port가 남아 있으면 새 adapter를 만들 때 "구현해야 하나"를 헷갈리게 만든다. 복사된 판정은 한쪽만 고치면 정책끼리 경계가 갈린다.
- 목표는 지우고 합치되 관측 가능한 동작을 바꾸지 않는 것이다. 그래서 수용 기준은 "삭제 심볼 grep 0줄"과 "합친 헬퍼의 경계값 테스트", 그리고 기존 테스트가 단언 변경 없이 통과하는 것이다.
- 제약: #219(apps:api), #220(apps:batch), #221(infrastructure:common)이 같은 시기에 병렬로 돈다. 그래서 다른 모듈은 design.md "영향 밖"에 적은 컴파일 추종 줄만 고쳤다. `PremiumService`, `PremiumSnapshot` 보조 생성자, `NotificationSubscription`의 symbol 진입점은 #219 몫이라 손대지 않았다.

## 3. 무엇을 바꿨나

| 묶음 | 내용 | 핵심 파일 |
|---|---|---|
| 삭제 | `TickerAggregationReadPort`·`TickerAggregationWritePort`·`PremiumAggregationWritePort`·`TickerWritePort`·`PremiumWritePort`, `DeliveryStatus`, `PremiumPolicy.calculateRate`, `TickerRepository.findLatestKorea/Foreign`, `ExchangeRateService`(+테스트, batch boundary 목록 2줄), `BaseEntity.guard/validateBeforeWrite`, `AccountLiveSeriesWindow.of` 음수 분기 | `aggregation/AggregationPorts.kt`, `market/MarketPorts.kt`, `premium/PremiumPorts.kt`, `common/BaseEntity.kt` |
| 단순화 | `TradePreparation.registerTarget`의 `at` 제거, `ExactTransfer.krwAfter` 제거, `nextWarned` 식, `PremiumPolicy`의 같은 값(2)인 `ENTITY_SCALE`·`API_DISPLAY_SCALE`을 `DISPLAY_SCALE` 하나로, `normalizeEntity`·`normalizeDisplay`를 `normalizeDisplay` 하나로 합침(`PremiumCalculation.entityPremiumRate`·`apiDisplayPremiumRate` → `displayPremiumRate`, 계산·저장 scale은 그대로), HedgeQuote private 래퍼 제거, `AccountAlertPolicy.decide`의 `gap`·`episode` 기본값 제거 | `tradeprep/TradePreparation.kt`, `ownermarket/BoxTransferPlanner.kt`, `premium/PremiumPolicy.kt` |
| 통합 | `MarketAlertState.cooledDown`(3정책), `common/time/HourBucket.start`(BoxHourly·NetPercentSwing·AccountAlert), `PositionLegs.isOpen/hedged/isFlat`·`ReferenceLegs.of(legs|position)`, `LiquidationProximityContent`의 `REARM_WIDTH` 문구, `LedgerEpisodeStatus { OPEN, CLOSED }` | `ownermarket/MarketAlertModel.kt`, `common/time/HourBucket.kt`, `accountpnl/AccountAlertState.kt`, `accountpnl/PositionEpisode.kt`, `accountpnl/AccountPnlLedger.kt` |
| 다른 모듈 | api `TradePreparationFacade`(at 인자·normalizeDisplay), api `AccountPnlLedgerFacade`(`status.name`), infra `JdbcAccountPnlLedgerReader`(`LedgerEpisodeStatus.valueOf`), batch boundary 테스트와 통합 테스트의 registerTarget 호출 | — |
| 테스트 | 무의미·중복 테스트 4개 삭제(D19·D20), accountpnl 테스트 9개의 private `korea`/`foreign` 빌더를 `LedgerFixtures.kt`의 `koreaSpot`·`foreignPerp`·`koreaLeg`·`foreignLeg`로 통합 | `accountpnl/LedgerFixtures.kt` |

## 4. 설계

통합한 헬퍼가 어디서 쓰이는지:

```mermaid
flowchart LR
  CD[MarketAlertState.cooledDown] --> PS[PremiumSwingPolicy]
  CD --> BE[BoxExtremePolicy]
  CD --> PE[PremiumExtremePolicy]
  HB[HourBucket.start] --> BH[BoxHourlyPolicy]
  HB --> NS[NetPercentSwingPolicy]
  HB --> AA[AccountAlertPolicy]
  PL[PositionLegs.isOpen / hedged / isFlat] --> EP[PositionEpisodePolicy]
  PL --> PG[PositionGuard]
  PL --> RS[ReferenceStep]
  RL[ReferenceLegs.of] --> EP
  RL --> RS
```

`LedgerEpisodeStatus`의 경계 변환:

```mermaid
flowchart LR
  DB[(account_position_episode.status<br/>'OPEN' / 'CLOSED')] -->|valueOf| R[JdbcAccountPnlLedgerReader]
  R --> D[LedgerEpisode.status: LedgerEpisodeStatus]
  D -->|status.name| F[AccountPnlLedgerFacade]
  F --> J[API JSON status: "OPEN" / "CLOSED"]
```

## 5. 주요 결정과 버린 대안
- **쿨다운은 `MarketAlertState`의 메서드로 둔다.** 세 정책이 모두 `MarketAlertState`를 받으므로 상태에 붙이는 것이 호출부가 가장 짧다. 별도 `object`(예: `Cooldown.passed`)는 상태를 꺼내 넘기는 코드만 늘려서 버렸다.
- **정시 버킷은 `common/time/HourBucket` object로 둔다.** ownermarket과 accountpnl 두 패키지가 쓰므로 한쪽 패키지에 두면 반대쪽이 엉뚱한 패키지를 import한다. 정수 오프셋 zone에서만 "zone 정시 = UTC 정시"가 성립한다는 점은 KDoc에 남겼다.
- **`ReferenceLegs.of(position)`은 정규화 전 스냅샷 원값을 쓴다.** 예전 `ReferenceStep.holding`이 그렇게 했다. `of(legs)`로 통일하면 dust 수량이 0으로 바뀌어 기준 leg가 달라지므로 overload를 둘로 유지했다. 두 overload 모두 바이낸스 수량은 절댓값이다.
- **`LedgerEpisodeStatus.valueOf`는 대문자 정확 일치만 받는다.** 유일한 writer(`JdbcAccountPositionHistoryStore`)는 `'OPEN'`·`'CLOSED'` 리터럴만 쓴다. 예상 밖 값은 조용히 다른 상태로 읽지 않고 예외로 드러난다(아래 7절 보류 참고).
- **테스트 빌더는 `LedgerFixtures.kt`에 이름 인자 함수로 둔다.** 파일마다 원래 기본값을 인자로 넘기고, 변형은 data class `copy`로 만든다. `copy`는 `init`의 `require`를 다시 돌리므로 검증 실패 테스트도 그대로 동작한다. 루트 `DomainTestFixtures`는 ticker·premium 전용이라 쓰지 않았다.
- **`ForeignPerpAccountSnapshot`의 기본 출처(EXCHANGE_API) 테스트는 생성자를 직접 부른다.** 공용 빌더도 같은 기본값을 갖고 있어, 빌더로 만들면 프로덕션 기본값이 아니라 픽스처 기본값을 검사하게 된다.

## 6. 동작 확인 방법

```bash
# 전체 (AC1)
./gradlew test architectureTest :infrastructure:common:integrationTest :apps:api:integrationTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon
# Domain coverage 85% (AC2)
./gradlew test jacocoTestReport jacocoDomainCoverageVerification --offline --no-daemon
# 통합 헬퍼 경계 (AC4~AC7)
./gradlew :domain:test --tests '*MarketAlertModelTest' --tests '*HourBucketTest' --tests '*AccountAlertStateTest' --tests '*PositionEpisodePolicyTest' --tests '*LiquidationProximityContentTest' --offline --no-daemon
# 삭제 심볼 (AC3) — 둘 다 0줄
git grep -nwE 'TickerAggregationReadPort|TickerAggregationWritePort|PremiumAggregationWritePort|TickerWritePort|PremiumWritePort|DeliveryStatus|calculateRate|findLatestKorea|findLatestForeign|ExchangeRateService|validateBeforeWrite' -- '*.kt'
git grep -nE 'fun guard\(|guard\(\)' -- 'domain/**/*.kt'
```

AC8(enum 읽기)은 `JdbcAccountPnlLedgerReaderIntegrationTest`(Testcontainers MySQL)와 `AccountPnlLedgerContractTest`가 확인한다.

## 7. 후속·리스크·함정
- **소문자 status 행(리뷰 보류).** `status` 컬럼은 `utf8mb4_unicode_ci`라 CHECK가 `'open'`도 통과시킨다. 그런 행이 생기면 예전에는 문자열로 실려 와 CLOSED가 아닌 것으로 잘못 분류됐고, 지금은 매핑 단계에서 예외가 난다. writer는 대문자만 쓰므로 정상 경로에서는 생기지 않는다. 정규화나 migration은 스키마·infra 변경이라 이 이슈 범위 밖이다.
- **지운 테스트 2건의 방어선(리뷰 보류).** `OwnerAlertRoutingTest`의 전 종류 순회 테스트 2개는 이슈 결정대로 지웠다. 종류별 테스트는 27종 중 14종만 돈다. `resolve`와 `EMAIL_ONLY` 구성에 종류 분기가 없다는 것이 남은 근거다. `PremiumPairContractTest`의 리플렉션 테스트는 "pair 조회 메서드에 default 구현이 없다"와 "symbol 전용 메서드가 다시 생기지 않는다"를 단언했는데, 이것도 이슈 결정대로 지웠다. 되살릴지는 코디네이터 판단에 맡긴다.
- **`HourBucket.start`는 분 단위 오프셋 zone에서 UTC 정시와 다르다.** 지금 쓰는 zone은 모두 Asia/Seoul이다.
- **공용 빌더 기본값.** `koreaSpot`·`foreignPerp` 기본값을 바꾸면 그 값에 기대는 테스트가 조용히 달라질 수 있다. 단언에 쓰이는 값은 파일마다 인자로 명시했다.
