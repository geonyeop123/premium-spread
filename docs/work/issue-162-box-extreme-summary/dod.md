---
feature: 30일 박스 밖 극단 알림과 일일 요약 박스 정보 (2-C)
slug: issue-162-box-extreme-summary
status: FROZEN
frozen_at: 2026-12-02 (승인: cubing 세션 위임 회신)
verdict_commit: 20baadb
source: https://github.com/geonyeop123/premium-spread/issues/162 · 상위 설계 docs/work/kimp-box-alarm/design.md D13·D16·D17 · 이 디렉터리 design.md C1~C11
---

## 범위

**포함**

- domain: `OwnerAlertKind.PREMIUM_BOX_EXTREME` 행 추가, `MarketKeys.boxExtreme(pairKey, direction)`, 극단 판정 정책 `BoxExtremePolicy`(순수), 박스 내 위치 계산 `PremiumBoxPosition`(순수), `MarketNotice.BoxExtreme` 와 본문, `MarketNotice.DailySummary`·`DailySummaryInput` 박스·현재 김프·opened_at 필드와 요약 본문, `BoxSignalSettings.extremeCooldown`
- apps:batch: `OwnerMarketSignalJob` 극단 판정·요약 입력 추가(박스 읽기 1회), `AccountOpenEpisodeReadPort` 배선, `OwnerMarketBoxProperties.extremeCooldown`, `application.yml`(설정 키 1개·route override 1종)
- 문서: `docs/work/alert-message-template/message-spec.md` 극단 문구·요약 추가 줄, `docs/runbooks/owner-market-alert.md` 극단·요약 절

**제외** *(명시적으로 하지 않는 것)*

- 새 Flyway migration — 상태는 기존 `owner_market_alert_state` 재사용(design C4). 예약 번호 V34 는 비워 둔다
- 기존 `PREMIUM_NEW_EXTREME`·1h/24h 신고저 판정 변경, 기존 `OwnerAlertKind` 행 수정
- 박스 기준선 계산(#159)·박스 신호(#161)·60일 기한(#163) 동작 변경
- 그날 갱신된 최고·최저 반영(design C3 에서 하지 않기로 정함)

## 기존 gate 조사

| 찾아본 것 | 있었나 | 쓸 수 있나 |
|---|---|---|
| architecture test | 있음 — root `architectureTest`(모듈 의존·import·bytecode 경계) | 예 — Job 이 infrastructure 타입을 import 하지 않는지 회귀로 사용 |
| lint 규칙 | 있음 — ktlint·detekt 는 CI `quality-gate.yml` 에서만. ktlint 1.8.0 은 로컬 jar 조합으로도 실행 가능 | 회귀로만 사용 |
| custom gradle task | 있음 — `:infrastructure:common:verifyMigrations`, `verifyTestIsolationPolicy`, `harnessCheck` | migration·하네스를 건드리지 않아 대상 아님 |
| CI job | 있음 — `.github/workflows/quality-gate.yml` | 회귀로 사용 |
| 기존 테스트 클래스 | 있음 — `OwnerAlertRoutingTest`, `OwnerMarketBoxPropertiesTest`, `OwnerMarketAlertContentTest`, `OwnerMarketSignalJobTest`(fake), `OwnerMarketBoxSignalIntegrationTest`(실제 MySQL·outbox) | 앞의 넷은 메서드 추가로 사용, 통합은 같은 base 로 새 클래스 |

## 수용기준

| # | 수용기준 (관찰 가능) | 근거 | 출처 | 티어 | 검증 수단 | 검증 명령 | 통과 조건 |
|---|---|---|---|---|---|---|---|
| AC1 | 박스(low=0.5, high=2.5)·쿨다운 1d 에서 `BoxExtremePolicy` 를 회차마다 상태를 이어 부를 때: 1일차 10:00 close 2.6 → 위쪽 극단 1건(기준값 2.5), 같은 날 15:00 close 3.0 → 0건, 2일차 09:59 close 3.1 → 0건, 2일차 10:00 close 3.1 → 1건. close == 2.5 는 0건. 위쪽이 쿨다운 중이어도 close 0.4 는 아래쪽 극단 1건(기준값 0.5) | D13 수용 기준 "1건·같은 날 0건·다음 날 1건", C2·C3·C4 | `요구` | T1 | `신규테스트` `io.premiumspread.domain.ownermarket.BoxExtremePolicyTest` | `./gradlew :domain:test --tests io.premiumspread.domain.ownermarket.BoxExtremePolicyTest --offline` | exit 0 |
| AC2 | 실제 MySQL 통합 회차에서 그날(KST) 박스 high=2.5 이고 직전 완성 분봉 close 2.6 이면 `PREMIUM_BOX_EXTREME` outbox 행이 켜진 채널당 1개 생기고 같은 분봉의 다음 회차에 늘지 않는다. `AccountPnlLatest` 행이 없어도 같다. 그날 박스 행이 없고 전날 행만 있으면 극단 outbox 행 0개·`box-extreme-*` 상태 행 0개다 | D13 "박스 없음 → 보류", C5 | `요구` | T1 | `신규테스트` `io.premiumspread.application.job.OwnerMarketBoxExtremeIntegrationTest` | `./gradlew :apps:batch:integrationTest --tests io.premiumspread.application.job.OwnerMarketBoxExtremeIntegrationTest --offline` | exit 0 |
| AC3 | `PremiumBoxPosition.of(box, rate)` 가 박스(low 0.0·P30 1.0·P50 1.5·P80 2.0·high 3.0)에서 1.0→30, 1.25→40, 1.75→65, 2.5→90, 0.5→15, 3.0→100, 0.0→0, 1.26→40(HALF_UP), 3.01→`AboveHigh`, −0.01→`BelowLow` 를 낸다 | C8 | `상위` | T1 | `신규테스트` `io.premiumspread.domain.ownermarket.PremiumBoxPositionTest` | `./gradlew :domain:test --tests io.premiumspread.domain.ownermarket.PremiumBoxPositionTest --offline` | exit 0 |
| AC4 | 일일 요약 메일·Discord 본문에 박스가 있으면 P30·P80·폭(P80−P30)·위치("약 P40" 형식, 박스 밖이면 "30일 최고 위"/"30일 최저 아래", 현재 김프 없으면 "위치 확인 불가")가 나오고, 박스가 없으면 "박스 없음"이 나온다. 실계정이 보유 중이면 보유 일수("12일 (11/20 진입)"), opened_at 이 없으면 "확인 불가"가 나오고, 포지션 없음이면 보유 일수 줄이 없다. 극단 알림 본문에 방향·close·30일 최고(최저) 기준값·P30·P80 이 나온다 | D16 수용 기준, C6·C7·C9 | `요구` | T1 | `신규테스트` `io.premiumspread.domain.ownermarket.OwnerMarketAlertContentTest` (기존 클래스에 메서드 추가) | `./gradlew :domain:test --tests io.premiumspread.domain.ownermarket.OwnerMarketAlertContentTest --offline` | exit 0 |
| AC5 | `OwnerMarketSignalJob` 요약 회차(09:00 이후, fake 저장소)에서 요약 notice 가 그날 박스·현재 김프·열린 에피소드 opened_at 을 담는다. 박스 읽기나 에피소드 읽기가 예외면 그 회차 요약 notice 0건·요약 상태 미기록이고, 다음 회차(읽기 정상)에 요약 1건이 나온다. 에피소드 포트가 null 이면 opened_at 없이 요약이 나온다 | C9·C10·C11 | `상위` | T1 | `신규테스트` `io.premiumspread.application.job.ownermarket.OwnerMarketSignalJobTest` (기존 클래스에 메서드 추가) | `./gradlew :apps:batch:test --tests io.premiumspread.application.job.ownermarket.OwnerMarketSignalJobTest --offline` | exit 0 |
| AC6 | `OwnerAlertKind.PREMIUM_BOX_EXTREME` 기본 경로가 email=false·MARKET·SILENT 이고 `fromKey("premium-box-extreme")` 가 그 종류를 돌려준다 | D13·C1 | `상위` | T1 | `신규테스트` `io.premiumspread.domain.owneralert.OwnerAlertRoutingTest` (기존 클래스에 메서드 추가) | `./gradlew :domain:test --tests io.premiumspread.domain.owneralert.OwnerAlertRoutingTest --offline` | exit 0 |
| AC7 | `owner-alert.market.box.extreme-cooldown` 이 없으면 1일, `OWNER_ALERT_BOX_EXTREME_COOLDOWN=12h` 면 12시간으로 바인딩되고, 0 이면 batch context 기동이 실패한다 | D17·C4 | `상위` | T1 | `신규테스트` `io.premiumspread.config.OwnerMarketBoxPropertiesTest` (기존 클래스에 메서드 추가) | `./gradlew :apps:batch:test --tests io.premiumspread.config.OwnerMarketBoxPropertiesTest --offline` | exit 0 |

**기준 개수**: 7개

**분할하지 않는 이유**: 해당 없음(8개 이하). 이슈 자체가 상위 설계 7개 child 분할의 결과다.

**티어 강등 사유**: 없음 (전부 T1)

## 회귀 방어선

| # | 지켜야 할 동작 | 검증 명령 |
|---|---|---|
| R1 | 이슈 수용 기준의 전체 gate(기존 시장 신호·박스 신호·요약 포함) | `./gradlew test architectureTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon` |
| R2 | 정본 문서 검사(runbook 변경) | `bash docs/check-documentation.sh` |

## 증거 로그

| AC | RED | GREEN |
|---|---|---|
| AC1 | `BoxExtremePolicy.decide` 를 `NONE` 스텁으로 두고 `BoxExtremePolicyTest`+`PremiumBoxPositionTest` 17건 중 14건 실패(알림 건수·백분위 기대 불일치) | `:domain:test --tests …BoxExtremePolicyTest` 통과 |
| AC2 | 통합 테스트를 구현 뒤에 작성 — 변이(극단 판정을 포지션 관측이 있을 때만 하도록)로 1건 실패 확인 후 원복 | `OwnerMarketBoxExtremeIntegrationTest` 2/2 |
| AC3 | `PremiumBoxPosition.of` 를 `Within(0)` 스텁으로 — AC1 과 같은 실행에서 실패 | `:domain:test --tests …PremiumBoxPositionTest` 통과 |
| AC4 | notice 필드만 추가하고 본문 미구현 상태에서 `OwnerMarketAlertContentTest` 16건 중 6건 실패(요약 golden·박스 없음·위치·보유 기간). 극단 본문 2건은 본문을 먼저 써서 RED 없음 | `:domain:test --tests …OwnerMarketAlertContentTest` 통과 |
| AC5 | 테스트와 구현을 같은 단계에 작성 — 변이(요약 보류 조건에서 박스·에피소드 읽기 제외, opened_at 미전달)로 3건 실패 확인 후 원복 | `:apps:batch:test --tests …OwnerMarketSignalJobTest` 통과 |
| AC6 | 종류 행 추가 뒤 key 목록 단정 1건 실패(`premium-box-extreme` 누락) — 테스트 기대값 보정 | `:domain:test --tests …OwnerAlertRoutingTest` 통과 |
| AC7 | `OwnerMarketBoxProperties.extremeCooldown` 없이 실행 → 1건 실패(env 12h 미반영) | `:apps:batch:test --tests …OwnerMarketBoxPropertiesTest` 통과 |

R1: `./gradlew test architectureTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon` @ 20baadb → BUILD SUCCESSFUL (71 tasks, 34 executed), exit 0. R2: `bash docs/check-documentation.sh` → passed (20 files), exit 0. 이후 커밋은 문서만 바꾼다. 로컬 ktlint 1.8.0 위반 0건.

RED 주의: AC2·AC5 는 변이 RED, AC4 의 극단 본문 단정은 RED 없이 작성됐다. AC6 의 RED 는 기존 단정이 깨진 것이라 새 메서드 자체의 RED 는 아니다.

```
DoD VERDICT: issue-162-box-extreme-summary @ 20baadb
  수용기준 표:     7개  (T1 7 · T2 0 · T3 0 · T4 0)
  T1/T2 자동:      7개 중 7개 PASS
  T3 기록 제출:    0개 중 0건
  T4 사람 확인:    0개 중 0건 완료, 0건 대기
  변경 요청:       0건
  => VERIFIED
```

## 변경 요청

없음
