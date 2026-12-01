# #161 박스 신호 — 구현 계획 (결정 수준)

결정 근거는 `design.md` B1~B14, 완료 기준은 `dod.md` AC1~AC8. 코드는 구현자가 관용적으로 쓴다.
패키지: domain = `io.premiumspread.domain.ownermarket`(종류는 `...owneralert`), batch = `io.premiumspread.application.job.ownermarket`·`io.premiumspread.config`.

## T1 — 종류 3개 + 박스 key (AC8)

- 파일: `domain/.../owneralert/OwnerAlertRouting.kt`(enum 끝, BOX_UNAVAILABLE 뒤에 행 추가만), `MarketAlertModel.kt`(`MarketKeys.boxEntry/boxExit/boxApproach(pairKey)` = `market.{pairKey}.box-entry|box-exit|box-approach`)
- `application.yml` `owner-alert.routes` 에 `box-entry`·`box-exit`·`box-approach` 세 줄 블록(`OWNER_ALERT_BOX_ENTRY_EMAIL` 등)
- 테스트: `OwnerAlertRoutingTest` 에 기본 경로 3종·`fromKey` 단정 메서드 추가
- 검증: `./gradlew :domain:test --tests io.premiumspread.domain.owneralert.OwnerAlertRoutingTest --offline`
- 주의: 라우팅 env 전수 검사 테스트가 있으면(application.yml routes ↔ enum) 같이 통과해야 한다

## T2 — 설정 (AC7)

- domain `BoxSignalSettings(leverage: BigDecimal = 3, approachMargin: BigDecimal = 0.10, positionMaxAge: Duration = 5m, transferFeeUsdt: BigDecimal = 0)` — init 검증: leverage > 0, approachMargin > 0, positionMaxAge > 0, transferFeeUsdt ≥ 0. 상수 `MIN_TRANSFER_RATIO = 0.005`, `RESERVED_STOP_RATIO = 0.95`(= `LiquidationProximityPolicy.RESERVED_STOP_LEVEL`/100 과 같은 값)
- `OwnerMarketBoxProperties` 에 같은 이름 4필드 + `toSignalSettings()`, init 에서 호출(잘못된 값 기동 실패)
- `application.yml` box 아래 `leverage: ${OWNER_ALERT_BOX_LEVERAGE:3}`, `approach-margin: ${OWNER_ALERT_BOX_APPROACH_MARGIN:0.10}`, `position-max-age: ${OWNER_ALERT_BOX_POSITION_MAX_AGE:5m}`, `transfer-fee-usdt: ${OWNER_ALERT_BOX_TRANSFER_FEE_USDT:0}`
- 테스트: `OwnerMarketBoxPropertiesTest` — 기본 3, env 5 반영(application.yml 실제 placeholder 경유), 0·음수 기동 실패, 나머지 3키 경계 실패
- 검증: `./gradlew :apps:batch:test --tests io.premiumspread.config.OwnerMarketBoxPropertiesTest --offline`

## T3 — 이동 금액 계산 (AC5)

- `BoxTransferPlanner.plan(cash: AccountCash, koreaPrice: BigDecimal?, foreignPrice: BigDecimal?, settings: BoxSignalSettings): BoxTransferPlan`
- `BoxTransferPlan` sealed: `ToBinance(krw, usdtReceived, entryKrw)`, `ToBithumb(usdt, krwReceived, entryKrw)`, `NotNeeded(entryKrw)`, `Unavailable`. 모두 잔고를 함께 담아(`bithumbKrw`, `binanceUsdt`) 본문이 쓰게 한다. toString 에 금액 금지
- 수식(B8): 입력 검증 먼저 — K·F·U 가 null 이거나 ≤ 0, 잔고 null 이거나 < 0 이면 Unavailable(예외 없음). r = F/(K·L), d = KRW·r − USDT. d > 0 → x = (d + fee)/(1/U + r), ToBinance(krw=x, usdtReceived = x/U − fee, entryKrw = KRW − x). d < 0 → y = (−d + fee·U·r)/(1 + U·r), ToBithumb(usdt=y, krwReceived=(y − fee)·U, entryKrw = KRW + (y − fee)·U). d = 0 → NotNeeded(KRW). 받는 금액 ≤ 0 이거나 이동액(원 환산: x 또는 y·U) < entryKrw × 0.005 이면 NotNeeded(KRW)
- 계산 `MathContext.DECIMAL64`, 결과 반올림: 원 scale 0 HALF_UP, USDT scale 2 HALF_UP(표시 직전이 아니라 plan 결과에서)
- 테스트 `BoxTransferPlannerTest`: 손계산 3경우(fee 0), fee>0 1경우, fee>0·정확한 균형 → NotNeeded, 0.5% 컷오프 바로 아래·위, 항등식(반올림 전 값을 위한 internal 함수 또는 허용오차 1원/0.01USDT), null 4종·0/음수 → Unavailable

## T4 — 판정 정책 (AC1·AC2)

- `BoxSignalInput(pair, box: PremiumBox, close: BigDecimal, barAt: Instant, position: Boolean)` (position 은 알려진 경우만 — 모름이면 정책을 부르지 않는다)
- `BoxStates(entry, exit, approach: MarketAlertState)`
- `BoxSignalPolicy.decide(input, states, settings, now): MarketDecision` — B5·B6 순서. 무장 = `lastNotifiedAt == null`. 바뀐 상태만 next. notice = `MarketNotice.BoxEntry/BoxExit/BoxApproach`(T5) — 정책은 cash/plan 을 모른다. 진입 notice 의 잔고·plan 은 Job 이 붙인다(`BoxEntry.transfer` 필드를 Job 이 채우도록 정책은 `BoxTransferPlan.Unavailable` 기본값을 넣고 Job 이 `copy`)
- key 검사 `MarketKeys.requireKey`
- 테스트 `BoxSignalPolicyTest`: DoD AC1 시퀀스 그대로(상태를 회차마다 이어 붙이는 헬퍼), AC2 포지션 분기, 진입 시 근접 해제, 경계값(c == P30 은 근접, c == P80 은 정리, c == P50 은 둘 다 재무장)

## T5 — 알림 내용 (AC6)

- `MarketNotice.BoxEntry(pair, at, box, close, barAt, current: PremiumSnapshot?, transfer: BoxTransferPlan, leverage)`, `BoxExit(pair, at, box, close, barAt, current, pnl: AccountPnlLatest)`, `BoxApproach(pair, at, box, close, barAt, current, margin)`. kind = BOX_ENTRY/EXIT/APPROACH
- `OwnerMarketAlertContent.eventKey` 에 `market.{pairKey}.box-entry.{barAt.epochSecond}` 등, `message` 에 3분기. 본문 조립은 새 `BoxSignalAlertContent`(파일 분리, OwnerMarketAlertContent 가 위임)
- 문구 정본 `docs/work/alert-message-template/message-spec.md` `## 시장 알림` 아래 "박스 진입 신호"·"박스 정리 신호"·"박스 진입선 근접" 3절 추가(Discord author/title/color/footer/rows + 메일). 코드 문구는 이 절과 같게
- 예약 손절: F × (1 + 0.95/L) USDT, `+{95/L}%` 표기, "약" 접두
- 테스트 `BoxSignalAlertContentTest`: ToBinance·ToBithumb·NotNeeded·Unavailable 각각의 메일·Discord 본문 문자열 포함 단정, 정리·근접 본문

## T6 — Job 배선 (AC3·AC4)

- `BoxSignalSource(boxes: PremiumBoxStore, settings: BoxSignalSettings)` (batch 쪽 또는 domain data class) — `OwnerMarketSignalJob` 생성자 끝에 `boxSignal: BoxSignalSource? = null`
- evaluate(): boxSignal 이 있으면 박스 key 3개를 load 목록에 더하고, 관측 단계에서 `box = observe("box") { boxes.find(pair, today KST) }`, `latest = observe("pnl-latest") { pnlLatest.find() }`. 판정: 분 창 마지막 분봉의 observedAt 이 정확히 floorMinute(now)−1분이 아니거나(B2) box null 이거나 latest 모름(B4) 이면 박스 decision 없음. 아니면 `BoxSignalPolicy.decide`, 진입 notice 에 `BoxTransferPlanner.plan(latest.cash, current?.koreaPrice, current?.foreignPrice, settings)` 붙임. 정리 notice 에 latest. 나머지 흐름(rows·enqueue·version 충돌)은 기존 그대로
- `OwnerMarketAlertConfiguration`: `ObjectProvider<OwnerMarketBoxProperties>`·`ObjectProvider<PremiumBoxStore>` 로 둘 다 있을 때만 BoxSignalSource 생성
- 단위 테스트 `OwnerMarketSignalJobTest` 에 박스 메서드 몇 개(fake): 모름 → enqueue 의 박스 상태 0, 박스 없음 → 0, 직전 분봉 결손(그 전 분봉만 있음) → 0
- 통합 테스트 `io.premiumspread.application.job.OwnerMarketBoxSignalIntegrationTest`(BatchIntegrationTestBase): 실제 MySQL 에 premium_minute·premium_box_baseline·account_pnl_latest 를 넣고 MutableClock 으로 `job.run()` — DoD AC3·AC4 시나리오. 상태 version 은 `owner_market_alert_state` 직접 조회. 기존 `OwnerMarketAlertIntegrationTest` 의 MutableClock·AlwaysLock 재사용
- 검증: `./gradlew :apps:batch:integrationTest --tests io.premiumspread.application.job.OwnerMarketBoxSignalIntegrationTest --offline`

## T7 — 문서

- `docs/runbooks/owner-market-alert.md` 에 "박스 진입·정리·근접 신호" 절: 판정 규칙, 보류 조건, 이동 금액 해석, 설정 표 4키 + route override 3종
- `.ai/PROJECT_STATUS.md` 는 tech-docs 서브에이전트가 마무리 단계에서 갱신
- 검증: `bash docs/check-documentation.sh`

## 순서

T1 → T2 → T3 → T4 → T5 → T6 → T7. T3 은 T2 의 설정에 의존. 전체 게이트 R1 은 마지막에 한 번.
