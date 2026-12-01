---
feature: 박스 진입·정리·근접 신호 — 포지션 인지, 잔고·이동 금액 포함 (2-B)
slug: issue-161-box-signal
status: FROZEN
frozen_at: 2026-12-01 (승인: cubing 세션 위임 회신)
verdict_commit: 3acbf2d
source: https://github.com/geonyeop123/premium-spread/issues/161 · 상위 설계 docs/work/kimp-box-alarm/design.md D8~D12·D17~D19 · 이 디렉터리 design.md B1~B14
---

## 범위

**포함**

- domain: `BoxSignalPolicy`(순수 판정), `BoxSignalSettings`, `BoxTransferPlanner`·`BoxTransferPlan`(이동 금액 순수 계산), `MarketNotice` 박스 3종과 본문(`OwnerMarketAlertContent`), `MarketKeys` 박스 key, `OwnerAlertKind` 행 추가 3개(BOX_ENTRY·BOX_EXIT·BOX_APPROACH)
- apps:batch: `OwnerMarketSignalJob` 박스 판정 추가, `OwnerMarketBoxProperties` 설정 키 4개(leverage·approach-margin·position-max-age·transfer-fee-usdt), `OwnerMarketAlertConfiguration` 배선, `application.yml`(설정·route override 3종)
- 문서: `docs/work/alert-message-template/message-spec.md` 박스 3종 문구, `docs/runbooks/owner-market-alert.md` 박스 신호 절

**제외** *(명시적으로 하지 않는 것)*

- 새 Flyway migration — 상태는 기존 `owner_market_alert_state` 재사용(design B1). 예약 번호 V34 는 비워 둔다
- 30일 박스 밖 극단·일일 요약 박스 정보(2-C #162), 헤지 풀림·60일 기한(2-D #163)
- 기존 `OwnerAlertKind` 행 수정, 박스 기준선 계산(#159)·잔고 기록(#160) 변경
- 자동 주문·송금 실행(알림 표시만)

## 기존 gate 조사

| 찾아본 것 | 있었나 | 쓸 수 있나 |
|---|---|---|
| architecture test | 있음 — root `architectureTest`(모듈 의존·import·bytecode 경계) | 예 — Job·domain 이 infrastructure 타입을 import 하지 않는지 회귀로 사용 |
| lint 규칙 | 있음 — ktlint·detekt 는 CI `quality-gate.yml` 에서만 실행(Gradle task 아님) | 회귀로만 사용. CI 결과가 증거 |
| custom gradle task | 있음 — `:infrastructure:common:verifyMigrations`, `verifyTestIsolationPolicy`, `harnessCheck` | migration·하네스를 건드리지 않아 대상 아님 |
| CI job | 있음 — `.github/workflows/quality-gate.yml` (test·integrationTest·문서 검사) | 회귀로 사용 |
| 기존 테스트 클래스 | 있음 — `OwnerAlertRoutingTest`, `OwnerMarketBoxPropertiesTest`, `OwnerMarketSignalJobTest`(fake store), `OwnerMarketAlertIntegrationTest` | 앞의 둘은 메서드 추가로 사용 |

## 수용기준

| # | 수용기준 (관찰 가능) | 근거 | 출처 | 티어 | 검증 수단 | 검증 명령 | 통과 조건 |
|---|---|---|---|---|---|---|---|
| AC1 | 박스(P30=1.0, P50=1.5, P80=2.0)·포지션 없음에서 close 시퀀스 0.9→1.1→0.9→1.4→0.8 은 진입 알림 1건(첫 0.9)만 내고, 0.9→1.6→0.9 는 2건을 낸다. 정리도 대칭: 보유 중 2.1→1.9→2.1 은 1건, 2.1→1.4→2.1 은 2건. 근접(P30 ≤ c < P30+0.10)은 포지션 없음에서 1.05→1.6→1.05 가 2건, 1.05→1.4→1.05 가 1건 | D9 판별력 | `요구` | T1 | `신규테스트` `io.premiumspread.domain.ownermarket.BoxSignalPolicyTest` | `./gradlew :domain:test --tests io.premiumspread.domain.ownermarket.BoxSignalPolicyTest --offline` | exit 0 |
| AC2 | 같은 close 에서 포지션 없음이면 진입(c<P30)·근접만 나오고 정리(c≥P80) 는 0건, 보유 중이면 정리만 나오고 진입·근접은 0건이다. 진입 알림이 나간 회차에 근접 신호도 해제되어 이후 근접 구역 close 에서 근접 알림이 나오지 않는다 | D10·design B6 | `요구` | T1 | `신규테스트` `io.premiumspread.domain.ownermarket.BoxSignalPolicyTest` (AC1 과 같은 클래스) | AC1 과 같은 명령 | exit 0 |
| AC3 | `OwnerMarketSignalJob` 회차에서 `AccountPnlLatest` 가 없거나 `calculatedAt` 이 now−5분 보다 이전이면(5분 0초는 알려짐, 5분 1초는 모름) 박스 알림 0건이고 박스 상태 3개 행의 version 이 그대로다. 같은 분봉에서 최신 관측을 새로 넣은 다음 회차에는 진입 알림 outbox 행이 생긴다 | D10 | `요구` | T1 | `신규테스트` `io.premiumspread.application.job.OwnerMarketBoxSignalIntegrationTest` | `./gradlew :apps:batch:integrationTest --tests io.premiumspread.application.job.OwnerMarketBoxSignalIntegrationTest --offline` | exit 0 |
| AC4 | 그날(KST) `premium_box_baseline` 행이 없으면 전날 행이 있어도 박스 알림 0건·상태 행 0개이고, 그날 행을 저장한 직후 회차에 직전 분봉 close 가 P30 미만이면 BOX_ENTRY outbox 행이 켜진 채널당 1개이며 다음 회차(같은 분봉)에도 늘지 않는다. 직전 완성 분봉(observedAt = floorMinute(now)−1분)이 없고 그 전 분봉만 진입 구역이면 알림 0건·상태 행 0개다 | D7·D8·D11 | `요구` | T1 | `신규테스트` `io.premiumspread.application.job.OwnerMarketBoxSignalIntegrationTest` (AC3 과 같은 클래스) | AC3 과 같은 명령 | exit 0 |
| AC5 | `BoxTransferPlanner.plan` 이 (a) 빗썸 쪽이 많은 경우 x(원) (b) Binance 쪽이 많은 경우 y(USDT) (c) 이동액이 진입 금액의 0.5% 미만인 경우 `NotNeeded` 를 손계산 값과 원 1원·USDT 0.01 단위로 일치시켜 내고, (a)(b) 에서 이동 뒤 `빗썸 원화 = q·K` 와 `Binance USDT = q·F/L` (q = N/K) 이 상대오차 1e-9 안에서 성립한다. fee>0 에서도 받는 쪽에서 fee 를 뺀 균형식이 성립하고, fee>0·정확한 균형(KRW·r = USDT)이면 `NotNeeded` 다. 이동액이 N 의 0.5% 바로 아래·바로 위에서 `NotNeeded`·이동으로 갈린다. 잔고·U·K·F 중 하나가 null 이거나, K·F·U 가 0·음수이거나, 잔고가 음수이면 예외 없이 `Unavailable` | D19 | `요구` | T1 | `신규테스트` `io.premiumspread.domain.ownermarket.BoxTransferPlannerTest` | `./gradlew :domain:test --tests io.premiumspread.domain.ownermarket.BoxTransferPlannerTest --offline` | exit 0 |
| AC6 | 진입 알림 본문(메일·Discord)에 빗썸 원화 잔고·Binance 사용 가능 USDT·이동 방향과 금액·이동 뒤 진입 금액·예약 손절(F×(1+0.95/L))이 나오고, `Unavailable` 이면 "잔고 확인 불가" 문구가 나오며 알림 자체는 생성된다. 정리·근접 본문은 박스 값과 close 를 담는다 | D18·D12 | `요구` | T1 | `신규테스트` `io.premiumspread.domain.ownermarket.BoxSignalAlertContentTest` | `./gradlew :domain:test --tests io.premiumspread.domain.ownermarket.BoxSignalAlertContentTest --offline` | exit 0 |
| AC7 | `owner-alert.market.box.leverage` 가 없으면 3, `OWNER_ALERT_BOX_LEVERAGE=5` 면 5 로 바인딩되고, 0 또는 음수면 batch context 기동이 실패한다. approach-margin ≤ 0, position-max-age ≤ 0, transfer-fee-usdt < 0 도 기동 실패다 | D19·D17 | `요구` | T1 | `신규테스트` `io.premiumspread.config.OwnerMarketBoxPropertiesTest` (기존 클래스에 메서드 추가) | `./gradlew :apps:batch:test --tests io.premiumspread.config.OwnerMarketBoxPropertiesTest --offline` | exit 0 |
| AC8 | `OwnerAlertKind.BOX_ENTRY` = email=false·MARKET·HERE, `BOX_EXIT` = email=false·PNL·HERE, `BOX_APPROACH` = email=false·MARKET·SILENT 이고 `fromKey("box-entry"|"box-exit"|"box-approach")` 가 각 종류를 돌려준다 | D12 | `상위` | T1 | `신규테스트` `io.premiumspread.domain.owneralert.OwnerAlertRoutingTest` (기존 클래스에 메서드 추가) | `./gradlew :domain:test --tests io.premiumspread.domain.owneralert.OwnerAlertRoutingTest --offline` | exit 0 |

**기준 개수**: 8개

**분할하지 않는 이유**: 해당 없음(8개 이하). 이슈 자체가 상위 설계 7개 child 분할의 결과다.

**티어 강등 사유**: 없음 (전부 T1)

## 회귀 방어선

| # | 지켜야 할 동작 | 검증 명령 |
|---|---|---|
| R1 | 이슈 수용 기준의 전체 gate(기존 시장 신호·임계값·요약 포함) | `./gradlew test architectureTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon` |
| R2 | 정본 문서 검사(runbook 변경) | `bash docs/check-documentation.sh` |

## 증거 로그

| AC | RED | GREEN |
|---|---|---|
| AC1·AC2 | `BoxSignalPolicy.decide` 를 `NONE` 스텁으로 두고 17건 중 15건 실패(알림 건수 기대 불일치) | `:domain:test` 통과 |
| AC3 | 통합 테스트를 구현과 같은 단계에 작성 — 변이(`> positionMaxAge` → `>=`)로 실패 확인 후 원복 | `OwnerMarketBoxSignalIntegrationTest` 4/4 |
| AC4 | 같은 클래스. 직전 분봉 결손 케이스는 2분 허용 구현을 잡는다(리뷰 확인) | 같음 |
| AC5 | `plan` 을 `Unavailable` 스텁으로 두고 14건 중 11건 실패(손계산 값 불일치) | `:domain:test` 통과 |
| AC6 | 구현이 먼저 작성됨 — 변이(Unavailable 문구 변경)로 실패 확인 후 원복 | `:domain:test` 통과 |
| AC7 | `toSignalSettings` 미존재 컴파일 실패(assertion RED 없음) | `:apps:batch:test` 통과 |
| AC8 | enum 행 없음 컴파일 실패(assertion RED 없음) | `:domain:test` 통과 |

R1: `./gradlew test architectureTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon` @ 3acbf2d → BUILD SUCCESSFUL (71 tasks, 42 executed), exit 0. R2: `bash docs/check-documentation.sh` → passed (20 files), exit 0. 이후 커밋은 문서만 바꾼다.

RED 주의: AC3·AC6 은 정상 RED 대신 변이 RED, AC7·AC8 은 컴파일 RED 다. 판별력은 Claude 리뷰가 AC 별로 확인했다.

```
DoD VERDICT: issue-161-box-signal @ 3acbf2d
  수용기준 표:     8개  (T1 8 · T2 0 · T3 0 · T4 0)
  T1/T2 자동:      8개 중 8개 PASS
  T3 기록 제출:    0개 중 0건
  T4 사람 확인:    0개 중 0건 완료, 0건 대기
  변경 요청:       0건
  => VERIFIED
```

## 변경 요청

없음
