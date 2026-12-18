---
feature: 인프라 정지 구간 김프 시세 자동 백필 (분봉·시간봉·일봉·박스)
slug: issue-195-premium-outage-backfill
status: FROZEN
frozen_at: 2026-12-18 (사용자가 계약 승인 질문 msg_531deb233ec9에 "이대로 승인" — msg_13059db48897로 전달. D1-A·D2-A·D3-A 확정, V36 미사용)
verdict_commit: 1ba17fb9
source: https://github.com/geonyeop123/premium-spread/issues/195 , docs/work/issue-195-premium-outage-backfill/design.md
---

## 범위

**포함**

- 분봉 공백 탐지(D4): 앞뒤가 실제 분봉으로 막힌 결측, lookback 7일
- 3원천(빗썸 1분봉·바이낸스 선물 1분봉·Twelve Data USD/KRW 1min) 과거 시세 adapter, 페이지·3일 분할·재시도, 실패 시 예외(D2)
- 백필 분봉 계산(F3·D5·D6): 4쌍 김프, count=4, 빗썸 평탄 채움 5분 상한, 환율 as-of
- `premium_minute` insert-if-absent + Redis 분봉(25시간 이내) 쓰기(D7)
- 끝난 시간봉·일봉 재계산(DB+Redis), 지난 날짜 박스 saveIfAbsent(F6·D7)
- `PremiumBackfillJob`·Scheduler·JobId·설정, 기동 게이트(D3)와 두 알림 Job의 게이트 확인
- DB count=4 표식 기반 정합 점검(시간봉·일봉·박스·Redis 분봉)과 rollup-settle로 정규 집계 Job보다 늦게 쓰기(D7)

**제외** *(명시적으로 하지 않는 것)*

- 화면의 count=4 봉 구분, 초 단위 김프·호가·실계정 관측 복구
- 기본 pair 외 MarketPair, 운영자 수동 엔드포인트
- 7일보다 긴 정지, 이력 없는 새 환경 채움
- `ticker_*` 집계(#239), Flyway migration(V36 미사용)
- Redis key·TTL·payload 계약 변경

## 기존 gate 조사

| 찾아본 것 | 있었나 | 쓸 수 있나 |
|---|---|---|
| architecture test | 있음 — root `architectureTest` (모듈 의존, Domain 금지 import, 앱의 infrastructure import 금지) | 쓴다 — 새 포트·adapter 경계(D8)를 그대로 검사한다. 회귀 방어선 R2 |
| lint 규칙 | 있음 — CI `ktlint` (`.ci-tools/ktlint.jar`) | CI에서 돈다. 수용기준이 아니라 회귀 방어선 |
| custom gradle task | 있음 — `verifyTestIsolationPolicy`, `verifyCoverageExclusions`, `:infrastructure:common:verifyMigrations`, `harnessCheck` | migration을 추가하지 않으므로 `verifyMigrations`는 회귀 방어선 R3 |
| CI job | 있음 — `.github/workflows/quality-gate.yml` (compile·architectureTest·unit+jacoco·api/batch integrationTest·ktlint) | PR에서 돈다. 로컬 최종 검증은 `.ai/rules/testing.md` 전체 명령 |
| 기존 테스트 | `PremiumBoxBaselineJobTest`, `OwnerMarketSignalJobTest`, `PremiumAggregationJobIntegrationTest`, `PremiumBoxBaselineIntegrationTest`, `ExchangeRateClientTest`(MockWebServer) | 패턴을 따라 새 테스트를 만든다. 기존 테스트는 회귀 방어선 R1 |

## 수용기준

| # | 수용기준 (관찰 가능) | 근거 | 출처 | 티어 | 검증 수단 | 검증 명령 | 통과 조건 |
|---|---|---|---|---|---|---|---|
| AC1 | 분봉 시각 목록과 스캔 구간이 주어지면 `MinuteGaps.find`가 앞뒤 모두 실제 분봉이 있는 연속 결측만 `[첫 결측, 뒤쪽 첫 분봉)`으로 돌려주고, 마지막 분봉 뒤 결측과 구간 시작 쪽이 막히지 않은 결측은 돌려주지 않는다 | F7, D4 | `요구` | T1 | `신규테스트` `io.premiumspread.domain.premium.backfill.MinuteGapsTest` | `./gradlew :domain:test --tests io.premiumspread.domain.premium.backfill.MinuteGapsTest --offline` | exit 0 |
| AC2 | 3원천 분봉이 주어지면 `BackfillMinuteBars.build`가 분마다 open=시가 쌍·close=종가 쌍·high/low=4쌍 최대·최소·avg=4쌍 평균(4자리 HALF_UP)·count=4·fx=as-of 환율 4자리인 봉을 만들고, 빗썸 연속 결측 5분 이하는 직전 종가로 채우며 6분 이상 연속 결측과 바이낸스 결측 분은 봉을 만들지 않는다 | F3, F4, D5, D6 | `요구` | T1 | `신규테스트` `io.premiumspread.domain.premium.backfill.BackfillMinuteBarsTest` | `./gradlew :domain:test --tests io.premiumspread.domain.premium.backfill.BackfillMinuteBarsTest --offline` | exit 0 |
| AC3 | 하위 봉 목록이 주어지면 `PremiumRollup.of`가 high=max·low=min·open=첫 봉·close=마지막 봉·avg=Σ(avg·count)/Σcount 4자리 HALF_UP·count=Σcount·fx=마지막 봉 fx인 상위 봉을 돌려준다 | F6, D7 (`aggregateData`와 같은 공식) | `요구` | T1 | `신규테스트` `io.premiumspread.domain.premium.backfill.PremiumRollupTest` | `./gradlew :domain:test --tests io.premiumspread.domain.premium.backfill.PremiumRollupTest --offline` | exit 0 |
| AC4 | MockWebServer 원천에 대해 `PremiumSourceHistoryAdapter.load`가 빗썸을 `to` 커서로 거꾸로 페이지 받고, 바이낸스를 1500개씩, Twelve Data를 3일 단위로 나눠 받아 구간 전체를 돌려주며, 재시도 뒤에도 실패한 요청·`status != ok`·기본 외 pair에서는 결과 없이 예외를 던진다 | F1, F2, D2-A, D8 | `요구` | T1 | `신규테스트` `io.premiumspread.infrastructure.batch.backfill.PremiumSourceHistoryAdapterTest` | `./gradlew :infrastructure:batch:test --tests io.premiumspread.infrastructure.batch.backfill.PremiumSourceHistoryAdapterTest --offline` | exit 0 |
| AC5 | 실제 MySQL에서 `insertMinutesIfAbsent`가 이미 있는 분 행의 값을 바꾸지 않고 없는 분만 넣으며, 실제로 넣은 분 시각만 돌려준다 | D7, architecture.md "DB가 정본" | `추론` | T1 | `신규테스트` `io.premiumspread.infrastructure.common.persistence.jdbc.premium.PremiumMinuteInsertIfAbsentIntegrationTest` | `./gradlew :infrastructure:common:integrationTest --tests io.premiumspread.infrastructure.common.persistence.jdbc.premium.PremiumMinuteInsertIfAbsentIntegrationTest --offline` | exit 0 |
| AC6 | `PremiumBackfillJob`이 (a) 기동 뒤 실시간 분봉이 없으면 `Skipped(awaiting-realtime-minute)`로 아무것도 쓰지 않고 게이트를 닫아 두며, (b) 원천 load가 예외면 그 공백에 아무것도 쓰지 않고 `Failure`를 돌려주고 게이트를 닫아 둔 채 다음 실행에서 다시 load하며, (c) DB 분봉을 넣은 뒤 Redis 분봉·시간봉·일봉 쓰기가 실패하면 새 Job 인스턴스(재기동)의 다음 실행이 load 없이 DB의 count=4 분봉에서 Redis 분봉 재쓰기와 시간봉·일봉 재계산을 다시 하고, count 합이 맞는 시간봉은 다시 쓰지 않으며, (d) 끝난 지 rollup-settle(2분)이 안 된 시간봉·일봉은 그 실행에서 쓰지 않고 다음 실행에서 쓰며, (e) 일 창을 `aggregation.zone`으로 만들고(UTC로 설정하면 UTC 자정), (f) 게이트가 열린 뒤 rollup-settle 대기가 없으면 scan-interval 전에 스캔하지 않는다 | D1-A, D2-A, D3-A, D4, D7 | `요구` (c·d·e는 `리뷰`) | T1 | `신규테스트` `io.premiumspread.application.job.premium.PremiumBackfillJobTest` | `./gradlew :apps:batch:test --tests io.premiumspread.application.job.premium.PremiumBackfillJobTest --offline` | exit 0 |
| AC7 | 백필 게이트가 닫혀 있으면 `OwnerMarketSignalJob`은 일일 요약·BOX_HOURLY 알림 행을 만들지 않고 그 상태를 바꾸지 않으며, `PremiumBoxBaselineJob`은 마감 뒤 BOX_UNAVAILABLE 행을 만들지 않는다. 게이트가 열린 다음 회차에는 둘 다 기존대로 나간다. 게이트는 성공 정리에서만 열리고, 실패만 있었다면 기동 후 gate-max-wait(30분)이 지나야 degraded 모드로 열린다 | F8, D3-A | `요구` (성공 정리 조건은 `리뷰`) | T1 | `신규테스트` `io.premiumspread.application.job.ownermarket.BackfillGateAlertTest` | `./gradlew :apps:batch:test --tests io.premiumspread.application.job.ownermarket.BackfillGateAlertTest --offline` | exit 0 |
| AC8 | MySQL·Redis Testcontainers와 MockWebServer 원천으로 2일에 걸친 공백을 만들면 한 번의 Job 실행 뒤 (a) `premium_minute`에 count=4 분봉이 들어가고 기존 실시간 분봉은 그대로이며, (b) Redis `...:minutes`에는 25시간 이내 백필 분만 있고 키 TTL이 다시 걸리며, (c) 끝난 시간봉·일봉이 DB와 Redis `...:hours`/`...:days`(일봉 score=KST 자정)에 있고, (d) 행이 없던 지난 날짜 박스가 생기고 이미 있던 박스 행은 값이 그대로다 | F5, F6, D7 | `요구` | T1 | `신규테스트` `io.premiumspread.application.job.PremiumBackfillJobIntegrationTest` | `./gradlew :apps:batch:integrationTest --tests io.premiumspread.application.job.PremiumBackfillJobIntegrationTest --offline` | exit 0 |

**기준 개수**: 8개

**분할하지 않는 이유**: (8개 이하라 필수 아님)

**티어 강등 사유**: 없음 (전부 T1)

## 검사 산출물

신규스크립트 없음.

## 회귀 방어선

| # | 지켜야 할 동작 | 검증 명령 |
|---|---|---|
| R1 | 기존 unit·integration 테스트(집계 Job·박스 Job·시장 알림 Job 포함) 통과 | `./gradlew test architectureTest :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest :apps:api:integrationTest :apps:batch:integrationTest :infrastructure:api:integrationTest --parallel --continue --offline --no-daemon` |
| R2 | 모듈·계층 경계 (앱의 infrastructure import 금지, Domain 금지 의존) | `./gradlew architectureTest --offline` (R1에 포함) |
| R3 | migration 무변경 (V1~V34 불변, V36 미사용) | `./gradlew :infrastructure:common:verifyMigrations --offline` (R1에 포함) |

## 증거 로그

> 구현 중 append only. 지우거나 고쳐 쓰지 말 것.
> RED는 각 신규 테스트 클래스를 처음 작성한 직후(구현 전) 실행해 기대한 assertion 실패로 남긴다.
> 작성 시점(Gate 1)에는 테스트 클래스가 아직 없어 위 명령은 "No tests found"로 실패한다 — 이것은 RED가 아니다.

| 시각 | 기준 | 단계 | 명령 | 결과 |
|---|---|---|---|---|
| 2026-12-18 | AC1 | RED | `./gradlew :domain:test --tests 'io.premiumspread.domain.premium.backfill.*' --offline` | MinuteGapsTest 6건 중 4건 실패: `Expecting actual: [] to contain exactly [MinuteGap(from=2026-…` (스텁이 빈 목록을 돌려줌) |
| 2026-12-18 | AC2 | RED | 같음 | BackfillMinuteBarsTest 10건 중 9건 실패: `Expected size: 1 but was: 0`, `Expecting actual: [] to contain exactly [1000.0000, …` (빈 결과를 기대하는 1건만 통과) |
| 2026-12-18 | AC3 | RED | `./gradlew :domain:test --tests 'io.premiumspread.domain.premium.backfill.PremiumRollupTest' --offline` | 4건 중 3건 실패: `Expecting actual not to be null` |
| 2026-12-18 | AC1·AC2·AC3 | GREEN | `./gradlew :domain:test --tests 'io.premiumspread.domain.premium.backfill.*' --offline` | MinuteGapsTest 6/6, BackfillMinuteBarsTest 10/10, PremiumRollupTest 4/4 통과. `:domain:test` 전체 통과 |
| 2026-12-18 | AC5 | RED | `./gradlew :infrastructure:common:integrationTest --tests '*PremiumMinuteInsertIfAbsentIntegrationTest' --offline` | 4건 중 4건 실패: `Expecting actual: [] to contain exactly [2026-12-10T00:00:00Z, 2026-12-10T00:02:00Z]` (스텁이 아무것도 넣지 않음) |
| 2026-12-18 | AC5 | GREEN | 같음 | 4/4 통과. `:infrastructure:common:test` 통과 |
| 2026-12-18 | AC4 | RED | `./gradlew :infrastructure:batch:test --tests io.premiumspread.infrastructure.batch.backfill.PremiumSourceHistoryAdapterTest --offline` | 7건 중 7건 assertion 실패(스텁이 빈 결과·supports=false): `Expecting actual: [] to contain exactly [2026-12-10T00:00:00Z, ...]`, `Expecting code to raise a throwable` 등 |
| 2026-12-18 | AC4 | GREEN | 같음 | 7/7 통과. `:infrastructure:batch:test` 통과(exit 0) |
| 2026-12-18 | AC6 | RED | `./gradlew :apps:batch:test --tests '*PremiumBackfillJobTest' --tests '*BackfillGateAlertTest' --offline` | PremiumBackfillJobTest 8건 중 8건 assertion 실패(스캔 스텁이 늘 Success): `expected: Skipped(reason=awaiting-realtime-minute) but was: Success`, `Success to be an instance of: JobResult.Failure`, `Expected size: 89 but was: 0`, `Expected size: 1 but was: 0` 등 |
| 2026-12-18 | AC7 | RED | 같음 | BackfillGateAlertTest 6건 중 2건 실패(두 Job에 게이트 미적용): `Expecting empty but was: [AccountPnlMail(eventKey=owner-market.btc-bithumb-binance.daily-summary.2026-10-28, …`, `Expecting empty but was: [[AccountPnlMail(eventKey=box-unavailable.btc-bithumb-binance.2026-12-01, …`. 게이트 자체 규칙 2건과 게이트가 열린 경우 2건은 통과(기존 동작) |
| 2026-12-18 | AC6·AC7 | GREEN | 같음 | PremiumBackfillJobTest 8/8, BackfillGateAlertTest 6/6 통과 |
| 2026-12-18 | AC8 | RED | `./gradlew :apps:batch:integrationTest --tests io.premiumspread.application.job.PremiumBackfillJobIntegrationTest --offline` | Job이 T5에서 이미 구현돼 있어 뮤테이션으로 RED를 확인했다. `PremiumBackfillJob.fillBatch`의 원천 결과에서 빗썸 캔들을 비우자(`.copy(korea = emptyList())`) exit 1, 1건 중 1건 실패: `AssertionFailedError: expected: 2880L but was: 0L` (count=4 분봉 수). 뮤테이션은 되돌렸다 |
| 2026-12-18 | AC8 | GREEN | 같음 | exit 0, 1/1 통과. (a) count=4 분봉 2880행·실시간 분봉 지문 그대로, (b) Redis minutes 869개(25시간 이내 백필 분)·count "4"·TTL 1~25h, (c) 시간봉 49행·Redis hours 49개, 일봉 3일·Redis days score KST 자정, (d) 박스 05-09·05-11 생성(sample_count 4320), 기존 05-10 행 값 그대로. 05-09/05-11 일봉 count는 DB 시간봉 합이라 존재만 단언했다 |
| 2026-12-18 | AC4 | RED | `./gradlew :infrastructure:batch:test --tests io.premiumspread.infrastructure.batch.backfill.PremiumSourceHistoryAdapterTest --offline` | 리뷰(codex 집중 ISSUE-1) 수정 전 새 테스트 2건 실패: 빗썸 페이지가 구간 시작 전에 비는 경우·바이낸스 페이지가 startTime보다 진행하지 않는 경우 `Expecting code to raise a throwable` |
| 2026-12-18 | AC4 | GREEN | 같음 | 빈·비진행 빗썸 페이지와 비진행 바이낸스 페이지를 원천 예외로 처리한 뒤 통과(exit 0) |
| 2026-12-18 | AC6 | RED | `./gradlew :apps:batch:test --tests io.premiumspread.application.job.premium.PremiumBackfillJobTest --offline` | 리뷰(Claude medium) 수정 전 새 테스트 `분봉 insert 가 중간에 끊기면 …` 실패: 1차 실행에서 commit된 22:00~22:29 분봉이 Redis에 없음 |
| 2026-12-18 | AC6 | GREEN | 같음 | 묶음 실패 시 분봉을 다시 읽고 Redis 재쓰기를 표시한 뒤 통과(exit 0) |
| 2026-12-18 | R1·R2·R3 | GREEN | R1 명령 (HEAD 1ba17fb9, #239 머지된 dev 로 rebase 뒤) | BUILD SUCCESSFUL, exit 0. 실행된 테스트 2762개 실패 0·skip 0, `:domain:test`는 UP-TO-DATE(911개 통과 결과 유지). `architectureTest`·`verifyMigrations` 통과 |

## 사람 확인 (T4)

없음.

## 변경 요청

| 대상 | 변경 전 | 변경 후 | 사유 | 승인 |
|---|---|---|---|---|

## 최종 판정

```
DoD VERDICT: issue-195-premium-outage-backfill @ 1ba17fb9
  수용기준 표:     8개  (T1 8 · T2 0 · T3 0 · T4 0)
  T1/T2 자동:      8개 중 8개 PASS
  T3 기록 제출:    0개 중 0건
  T4 사람 확인:    0개 중 0건 완료, 0건 대기
  변경 요청:       0건
  => VERIFIED
```

1ba17fb9 뒤의 커밋은 `docs/work/issue-195-premium-outage-backfill/`(dod·understanding·run.json)만 바꾼다. gate 결과에 영향이 없다.
