# 박스 진입·정리·근접 신호 (#161, 2-B) — 설계

- 상위 설계(정본): `docs/work/kimp-box-alarm/design.md` (브랜치 `docs/kimp-box-range-analysis`) D8~D12·D17~D19. 이 문서는 그 결정을 현행 코드에 붙이는 방법만 정한다.
- 트랙: L (D19 이동 금액 계산 = 금액 계산 로직)
- 착수 시 S6~S8·S16 재확인(dev 697d38c): 모두 그대로다. 시장 신호 Job 은 30초 주기 기본 쌍 하나(S6), `AccountPnlLatestStore` 를 이미 읽는다(S7), 임계값 H2(S8), `MarketAlertState.zone` 은 임계값 전용(S16). #159 로 `PremiumBoxStore.find(pair, date)`(KST 박스 날짜), #160 으로 `AccountPnlLatest.cash`(빗썸 원화·Binance 사용 가능 USDT·빗썸 USDT/KRW)가 들어와 있다.

## 결정

| ID | 결정 | 근거 |
|---|---|---|
| B1 | **상태 저장은 기존 `owner_market_alert_state` 를 그대로 쓴다. 새 migration 없음(V34 미사용).** 신호 3개 = 행 3개: `market.{pairKey}.box-entry`(BOX_ENTRY), `.box-exit`(BOX_EXIT), `.box-approach`(BOX_APPROACH). **무장 여부 = `lastNotifiedAt == null`**. 알림을 보내면 `lastNotifiedAt = now`(해제), 재무장 조건을 만나면 `lastNotifiedAt = null`(무장). 행이 없으면(version 0) 무장 상태다 | 필요한 상태가 무장 1비트뿐이고 기존 열로 표현된다. `zone`·`summaryDate` 는 쓰지 않는다(S16 제약 유지). 상태·outbox 는 기존 `OwnerMarketAlertStore.enqueue` 의 version 조건부 한 트랜잭션 |
| B2 | 판정 값 = **직전 완성 분봉 close**. 이번 회차 분 창(`MarketWindows.minutes`, `[.., floorMinute(now))`)의 마지막 분봉이 **정확히 `observedAt == floorMinute(now) − 1분`** 일 때만 쓴다. 없음·읽기 실패·그보다 오래됨(예: 10:03 회차에 10:02 없이 10:01 만 있음)이면 박스 판정 전체 보류 | D8. 분 집계(매분 0초)보다 먼저 돈 회차는 보류되고 30초 뒤 회차가 판정한다 — 최대 지연 30초. codex 스펙 #2 |
| B3 | 박스 = `PremiumBoxStore.find(pair, today(KST))`. 없거나 읽기 실패면 보류(상태 미기록). 전날 박스로 대체하지 않는다 | D7·D10. 박스 날짜 기준은 `PremiumBoxBaselineJob.BOX_ZONE`(KST 고정) |
| B4 | 포지션 = `AccountPnlLatestStore.find()`. 행 없음·읽기 실패·`now − calculatedAt > position-max-age(5m)` 이면 '모름' → 진입·정리·근접 판정과 재무장 갱신 모두 보류(상태 미기록) | D10 |
| B5 | 구역(c = close, 경계 비교는 compareTo): 진입 `c < P30`, 근접 `P30 ≤ c < P30 + approach-margin`, 정리 `c ≥ P80`. 재무장: 진입·근접은 `c ≥ P50`, 정리는 `c ≤ P50` | 상위 설계 전략(김프 < P30 진입, ≥ P80 정리), D9 |
| B6 | 한 회차 판정 순서(신호별 독립, 포지션 알려짐 전제): ① 해제 상태이고 재무장 조건이면 무장으로 바꾼다(포지션 무관). ② 무장 상태이고 구역 + 포지션 조건(진입·근접 = 포지션 없음, 정리 = 보유)이면 알림 + 해제. ③ 진입 알림이 나간 회차에 근접이 무장이면 근접도 해제한다(진입 뒤 근접 알림은 무의미) | D9·D10·D11. 행이 없으면 무장이라 박스 저장 직후 첫 회차에 이미 진입 구역이면 알린다(D11) |
| B7 | 신호가 바뀐 행만 `next` 로 낸다. 알림 eventKey = `market.{pairKey}.box-{entry,exit,approach}.{분봉 observedAt epochSecond}` — 같은 분봉의 중복 enqueue 는 outbox 유일로 막힌다 | 기존 시장 알림 eventKey 패턴 |
| B8 | 이동 금액은 domain 순수 계산 `BoxTransferPlanner.plan(cash, K, F, settings)` → `BoxTransferPlan`(`ToBinance`·`ToBithumb`·`NotNeeded`·`Unavailable`) + 이동 뒤 진입 금액 N(원). r = F/(K·L). **방향은 수수료를 빼기 전 불균형 d = KRW·r − USDT 로 정한다**: d > 0 이면 빗썸→Binance, d < 0 이면 Binance→빗썸, d = 0 이면 이동 불필요. 금액은 정해진 방향에서만 수수료를 받는 쪽에서 빼고 균형식을 푼다: `x = (d + fee) / (1/U + r)`, `y = (−d + fee·U·r) / (1 + U·r)`. 받는 금액(x/U − fee 또는 y − fee)이 0 이하이거나 이동액(원 환산: x 또는 y·U)이 N 의 0.5% 미만이면 `NotNeeded`(잔고 그대로, N = KRW). 중간 계산 `MathContext.DECIMAL64`, 결과는 원 scale 0·USDT scale 2 HALF_UP | D19. fee=0 이면 상위 수식과 같다. codex 스펙 #1 — 균형 상태에서 수수료만큼 송금을 권하지 않는다 |
| B9 | K = 현재 김프 스냅샷의 `koreaPrice`, F = `foreignPrice`(1초 현재값 — 표시·이동 계산용, 판정에는 쓰지 않음). U = `cash.bithumbUsdtPriceKrw`. **K·F·U 는 0 보다 커야 하고 두 잔고는 0 이상이어야 한다.** 하나라도 없거나 범위를 벗어나거나 현재값이 10초보다 오래되면 `Unavailable`("잔고 확인 불가") — 계산하지 않고 예외도 내지 않으며 알림은 보낸다. 잔고 나이는 B4 의 position-max-age 를 통과한 같은 관측이라 따로 보지 않는다 | D18. codex 스펙 #3 |
| B10 | 예약 손절 표시 = Binance 현재가 F × (1 + 0.95 / L), 진입가 대비 `+95/L %`. 유지증거금을 무시한 근사라 "약"을 붙인다. 실제 95% 경계 알림은 기존 LIQUIDATION_PROXIMITY(거래소 청산가 기준)가 한다 | D17·D19. 진입 전에는 거래소 청산가가 없다 |
| B11 | 새 종류 3개는 `OwnerAlertKind` **행 추가만**: BOX_ENTRY(MARKET·HERE)·BOX_EXIT(PNL·HERE)·BOX_APPROACH(MARKET·SILENT), 모두 email=false. `application.yml` routes 에 종류별 세 줄 추가 | D12 |
| B12 | 설정: `owner-alert.market.box.` 아래 `leverage`(env `OWNER_ALERT_BOX_LEVERAGE`, 기본 3, > 0), `approach-margin`(기본 0.10 %p, > 0), `position-max-age`(기본 5m, > 0), `transfer-fee-usdt`(기본 0, ≥ 0)를 `OwnerMarketBoxProperties` 에 더하고 domain `BoxSignalSettings` 로 넘긴다. 잘못된 값은 바인딩 시 기동 실패 | D17·D19 |
| B13 | 배선: `OwnerMarketSignalJob` 에 nullable `boxSignal: BoxSignalSource?`(PremiumBoxStore + BoxSignalSettings) 를 더한다. `owner-alert.market.box.enabled=false` 면 null → 박스 판정 없음. 박스 판정 실패는 다른 시장 신호 판정에 영향이 없다 | 박스 기능 on/off 를 #159 와 같은 키로 |
| B14 | 정리 알림 본문에 최신 순수익률·순손익(보유 중 관측값)을 함께 보인다. 근접 알림 본문은 박스 값과 현재 close 만 | 정리 판단 재료. 잔고·이동 금액은 진입 알림에만(D18) |

## 구현 중 보정 (AC 변경 없음)

- B5 재무장은 "P50 조건 + 그 신호의 발사 구역 밖"일 때만 한다. P50 이 근접 구역과 겹치는 좁은 박스(또는 P50 = P80)에서 재무장·발사가 매 회차 번갈아 일어나는 것을 막는다. 일반 박스에서는 B5 와 같다.
- B7 eventKey 접두는 기존 시장 알림과 같은 `owner-market.{pairKey}.box-*.{epochSecond}` 로 한다(상태 key 는 `market.` 그대로).
- B8 보낼 금액이 보유 잔고보다 크면(수수료가 아주 큰 경우) `NotNeeded` 로 둔다.

## 리뷰 이력

| 차수 | 지적 | 판정 | 반영 |
|---|---|---|---|
| codex 스펙 #1 (high) | fee>0 이면 정확한 균형에서도 x>0 이라 수수료만큼 송금을 권한다 | ACCEPT | B8 방향을 수수료 전 불균형으로, AC5 에 fee>0 균형·컷오프 경계 |
| codex 스펙 #2 (high) | 2분 여유가 직전 분봉 결손 시 두 분 전 close 로 판정하게 한다 | ACCEPT | B2 정확히 floorMinute−1분, AC4 에 결손 케이스 |
| codex 스펙 #3 (medium) | 0·음수 가격·잔고 계약 없음(U=0 이면 0 나눗셈) | ACCEPT | B9 범위 조건 → Unavailable, AC5 에 0·음수 |

## 기각

| 대안 | 기각 사유 |
|---|---|
| 박스 전용 상태 테이블(V34) | 필요한 상태가 무장 1비트이고 기존 `last_notified_at` 로 표현된다. migration 이 생기면 #163 머지 순서 제약도 생긴다 |
| 무장 여부를 매 회차 분봉 이력에서 계산(무상태) | 마지막 알림 이후 분봉을 날짜 경계(박스 교체)를 넘어 다시 읽어야 하고 '모름' 회차 보류 의미(상태 불변)를 표현할 수 없다 |
| 1초 현재값으로 판정 | D8 |

## 외부 계약

없음. 새 env 키 4개와 route override 3종(`OWNER_ALERT_BOX_ENTRY_*`·`_EXIT_*`·`_APPROACH_*`)은 runbook 에 적는다.
