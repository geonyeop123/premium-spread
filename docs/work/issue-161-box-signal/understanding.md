# 박스 진입·정리·근접 신호 (#161) — 개발자 이해문서

- 브랜치: `feat/issue-161-box-signal` · 베이스: `dev` · 이슈: #161 (상위 #156, 선행 #159·#160)
- 계약: [design.md](design.md) · [dod.md](dod.md) · [plan.md](plan.md)

## 1. TL;DR

- 시장 신호 Job(30초)이 30일 김프 박스(#159)를 기준으로 **진입(<P30)·근접(P30~P30+0.10)·정리(≥P80)** 알림을 낸다. 판정 값은 직전 완성 분봉 close다.
- 알림은 포지션을 보고 나간다. 포지션이 없으면 진입·근접만, 보유 중이면 정리만 보낸다. 같은 신호는 **P50을 지나야** 다시 알린다. 포지션 상태를 모르거나 그날 박스가 없으면 판정과 상태 기록을 모두 쉰다.
- 진입 알림에는 빗썸 원화와 Binance USDT 잔고(#160)로 계산한 **거래소 간 이동 방향·금액**, 이동 뒤 진입 금액, 예약 손절 근사치가 들어간다. 새 migration은 없다.

## 2. 왜

- 30일 박스 전략(BTC, 3배)의 진입·정리 시점을 사람이 놓치지 않게 하려는 것이다. 근거 분석은 `docs/work/kimp-box-range-analysis/`에 있다. 분봉 김프가 P30 근처에서 계속 흔들려서, 경계 히스테리시스만 쓰면 연 806회가 울린다. P50 재무장과 포지션 인지를 함께 쓰면 연 33회로 줄어든다.
- 포지션 상태를 모르는데 알림을 보내면 반대 행동(보유 중 진입)을 유도하고 재무장 상태도 잘못 전진한다. 그래서 모를 때는 판정을 보류한다. 계좌 모니터 장애는 기존 MONITORING_OUTAGE가 알린다.
- 진입하려면 두 거래소에 같은 BTC 수량 q만큼의 자금이 있어야 한다. 빗썸에는 q·K 원, Binance에는 q·F/L USDT가 필요하다. 진입 순간 "어디서 어디로 얼마를 옮겨야 하는지"가 필요한 정보라 본문에 넣었다.

## 3. 무엇을 바꿨나

| 모듈 | 파일 | 내용 |
|---|---|---|
| domain | `ownermarket/BoxSignalPolicy.kt` | 순수 판정. 무장 상태는 `lastNotifiedAt == null`, 재무장 → 발사 → (진입이 나가면) 근접 해제 순서다 |
| domain | `ownermarket/BoxTransferPlanner.kt` | 순수 이동 금액 계산. 결과는 `ToBinance`·`ToBithumb`·`NotNeeded`·`Unavailable` 중 하나다 |
| domain | `ownermarket/BoxSignalAlertContent.kt`, `MarketNotice.kt`, `OwnerMarketAlertContent.kt` | 박스 notice 3종과 본문 |
| domain | `ownermarket/BoxSignalSettings.kt` | leverage·approachMargin·positionMaxAge·transferFeeUsdt |
| domain | `owneralert/OwnerAlertRouting.kt` | BOX_ENTRY(MARKET·HERE)·BOX_EXIT(PNL·HERE)·BOX_APPROACH(MARKET·SILENT)를 **행 추가만** 했다. 모두 email=false |
| apps:batch | `OwnerMarketSignalJob.kt` | `BoxSignalSource`(nullable) 배선과 보류 조건, 진입 notice에 현재가·이동 계획 붙이기 |
| apps:batch | `OwnerMarketAlertConfiguration.kt`, `OwnerMarketBoxProperties.kt`, `application.yml` | `owner-alert.market.box.enabled=false`면 박스 판정이 꺼진다. 새 키 4개와 route override 3종 |
| 문서 | `message-spec.md`, `runbooks/owner-market-alert.md`, `account-pnl-alert.md` | 문구 정본, 운영 절, 종류 목록 |

## 4. 설계

```mermaid
flowchart TD
    R[30초 회차] --> B{직전 분봉<br/>observedAt == floorMinute-1분?}
    B -- 아니오 --> H[박스 판정 보류<br/>상태 미기록]
    B -- 예 --> X{그날 KST 박스 행?}
    X -- 없음/읽기 실패 --> H
    X -- 있음 --> P{AccountPnlLatest<br/>있고 5분 이내?}
    P -- 아니오 '모름' --> H
    P -- 예 --> D[BoxSignalPolicy.decide]
    D --> E[진입 notice에 현재가·BoxTransferPlanner.plan 부착]
    E --> S[store.enqueue — 상태+outbox 한 트랜잭션, version 조건부]
```

```mermaid
stateDiagram-v2
    [*] --> 무장: 행 없음(version 0)
    무장 --> 해제: 구역 진입 + 포지션 조건 → 알림, lastNotifiedAt=now
    해제 --> 무장: 재무장 조건(진입·근접 c≥P50, 정리 c≤P50) + 자기 구역 밖 → lastNotifiedAt=null
```

이동 금액(r = F/(K·L), d = KRW·r − USDT, 수수료 fee는 받는 쪽에서 뺀다):
- d > 0 이면 빗썸 → Binance로 x = (d + fee)/(1/U + r) 원을 USDT로 바꿔 보낸다.
- d < 0 이면 Binance → 빗썸으로 y = (−d + fee·U·r)/(1 + U·r) USDT를 보낸다.
- 받는 금액이 0 이하이거나, 보유 잔고를 넘거나, 진입 금액의 0.5% 미만이면 `NotNeeded`다.

## 5. 결정과 버린 대안

| 결정 | 버린 대안 | 이유 |
|---|---|---|
| 기존 `owner_market_alert_state` 재사용, 무장 = `lastNotifiedAt == null` | 박스 전용 상태 테이블(V34) | 필요한 상태가 1비트다. migration이 생기면 #163(V33)과 머지 순서 제약도 생긴다 |
| 직전 분봉이 정확히 floorMinute−1분일 때만 판정 | 2분 여유 허용(초안) | codex 스펙 리뷰 지적이다. 직전 분봉이 빠지면 두 분 전 close로 판정하게 된다. 정확히 맞추면 집계보다 먼저 돈 회차가 쉬어 최대 30초 늦어진다 |
| 이동 방향을 수수료 전 불균형 d로 결정 | 수수료를 넣은 x부터 계산(초안) | codex 스펙 리뷰 지적이다. 정확히 균형일 때도 수수료만큼 송금을 권하게 된다 |
| 재무장은 자기 발사 구역 밖에서만 | B5 문자 그대로 | P50이 근접 구역과 겹치는 좁은 박스에서 재무장과 발사가 매 회차 번갈아 일어난다 |
| eventKey `owner-market.{pair}.box-*.{분봉 epochSecond}` | 상태 key와 같은 `market.` 접두 | 기존 시장 알림 eventKey 패턴을 따랐다. 같은 분봉의 중복은 outbox 유일키가 막는다 |
| 예약 손절 = F×(1+0.95/L), "약" 표기 | 상위 문서의 +31.2% 고정 | 진입 전에는 거래소 청산가가 없다. 유지증거금을 무시한 근사라 3배면 +31.7%다. 실제 95% 경보는 기존 LIQUIDATION_PROXIMITY가 맡는다 |

## 6. 동작 확인 방법

```bash
./gradlew :domain:test --tests 'io.premiumspread.domain.ownermarket.Box*' --offline
./gradlew :apps:batch:test --tests io.premiumspread.config.OwnerMarketBoxPropertiesTest --offline
./gradlew :apps:batch:integrationTest --tests io.premiumspread.application.job.OwnerMarketBoxSignalIntegrationTest --offline   # Docker 필요
./gradlew test architectureTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon   # 전체 게이트
```

운영에서 상태를 보려면 아래를 실행한다. `last_notified_at IS NULL`이면 무장 상태다.

```sql
SELECT signal_key, alert_kind, last_notified_at, version FROM owner_market_alert_state WHERE signal_key LIKE 'market.%.box-%';
```

## 7. 후속·리스크·함정

- **dev의 `application.yml`은 CRLF와 LF가 섞여 있다.** 에디터가 줄바꿈을 정규화하면 diff가 100줄 넘게 부풀어 다른 브랜치와 충돌하기 쉽다. 이 PR은 추가 줄만 남겼다.
- #163이 먼저 머지되면 `OwnerAlertKind`와 `application.yml` routes에서 충돌이 난다. 양쪽 행 추가만 남기면 된다.
- 포지션 '모름'이 길어지면 박스 알림이 조용히 멈춘다. 장애 신호는 MONITORING_OUTAGE에 맡긴다.
- 수동 모드(MANUAL_ENV)에서는 Binance 잔고가 null이라 진입 알림이 항상 "잔고 확인 불가"로 나간다.
- 2-C(#162)도 같은 Job 파일을 고친다. 이 PR이 먼저 들어가야 한다.
