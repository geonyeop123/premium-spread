---
feature: 박스 정시 보고 '현재 김프 확인 불가' 방지 — current 대기·TTL 연장·기동 지연
slug: issue-187-box-hourly-current
status: FROZEN
frozen_at: 2026-12-04 (승인: 사용자 계약 승인 회신 "이대로 승인" — codex 스펙 리뷰 3건 반영·ISSUE-1 반박 수용 후)
verdict_commit: 5ae6dcb7
source: https://github.com/geonyeop123/premium-spread/issues/187 · 이 디렉터리 design.md E1~E8
---

## 범위

**포함**

- domain: `BoxHourlyPolicy.ready`가 current 유무를 보게 한다(design E1·E2)
- apps:batch: `OwnerMarketSignalJob.hourlyDecision` — current를 ready에 넘기고, 보류·결측 로그를 남긴다(E7). `BatchSchedulingProperties.ownerMarketSignal`에 `startupDelay`(기본 10초), `OwnerMarketSignalScheduler` `initialDelayString`, `application.yml` env `OWNER_MARKET_SIGNAL_STARTUP_DELAY`(E6)
- modules:redis: `RedisTtl.PREMIUM` 15초(E4)
- infrastructure:common: TTL 계약 테스트(E5)
- 문서: `docs/runbooks/redis-contract.md`, `docs/runbooks/owner-market-alert.md`(박스 시간당 보고 절·스케줄 env), `.ai/PROJECT_STATUS.md`

**제외** *(명시적으로 하지 않는 것)*

- WSL 시계 점프 수정, 빗썸 ticker 누락 원인 조사
- `RedisTtl.TICKER`·`PREMIUM_LEGACY_READ_WINDOW` 변경
- `MarketEvidence.CURRENT_MAX_AGE`(10초) 변경
- 정시 보고 본문 형식, 다른 시장 신호(급변·기준선·박스 신호·극단·요약) 판정 변경
- 거래 준비 평가·API의 current 사용 방식 변경(design E8)
- migration

## 기존 gate 조사

| 찾아본 것 | 있었나 | 쓸 수 있나 |
|---|---|---|
| architecture test | 있음 — root `architectureTest`(모듈 의존·import·bytecode 경계) | 예 — 회귀(R1) |
| lint 규칙 | 있음 — ktlint·detekt(CI `quality-gate.yml`) | 회귀로만 |
| custom gradle task | 있음 — `verifyMigrations`, `verifyTestIsolationPolicy`, `harnessCheck` | migration·하네스를 건드리지 않아 대상 아님 |
| CI job | 있음 — `.github/workflows/quality-gate.yml` | 회귀로 사용 |
| 기존 계약 테스트 | 있음 — `FxCacheTtlContractTest`(캐시 TTL ≥ 신선도 판정 + 여유), `FxIngestionScheduleContractTest`(startup-delay 기본값·yml), `OwnerMarketJobConfigTest`(시장 신호 yml 바인딩) | 앞의 것은 같은 형태로 premium 판을 새로 만든다. 뒤의 둘은 메서드를 추가한다 |
| 기존 테스트 클래스 | 있음 — `BoxHourlyPolicyTest`(ready 6단언), `OwnerMarketSignalJobTest`(fake 저장소·정시 보고 케이스), `OwnerMarketBoxHourlyIntegrationTest`(실제 MySQL outbox), `OwnerOpsSignalJobTest`(`OutputCaptureExtension` 로그 단언 선례) | 예 — 메서드 추가 |
| 문서 검사 | 있음 — `docs/check-documentation.sh`(정본 문서·runbook) | 예 — 회귀(R3) |

## 수용기준

공통 표본: zone `Asia/Seoul`, pair `btc-bithumb-binance`, 정시 14:00 KST, `READY_GRACE` 5분.

| # | 수용기준 (관찰 가능) | 근거 | 출처 | 티어 | 검증 수단 | 검증 명령 | 통과 조건 |
|---|---|---|---|---|---|---|---|
| AC1 | `BoxHourlyPolicy.ready(minutes, current, now, zone)`가 — 13:59 분봉 있음·current 있음·14:00:10 → 참. 13:59 분봉 있음·current null·14:00:10 → 거짓, 14:04:59 → 거짓, 14:05:00 → 참. 13:59 분봉 없음·current 있음·14:04:59 → 거짓, 14:05:00 → 참. minutes null·current null·14:05:00 → 참 | design E1·E2, 이슈 "current 없으면 재시도, 유예 후에만 '확인 불가'" | `요구` | T1 | `신규테스트` `io.premiumspread.domain.ownermarket.BoxHourlyPolicyTest` (기존 클래스 메서드 수정·추가) | `./gradlew :domain:test --tests io.premiumspread.domain.ownermarket.BoxHourlyPolicyTest --offline` | exit 0 |
| AC2 | `OwnerMarketSignalJob`(fake, 박스 기능 켬, 13:59 분봉·박스·손익 있음)을 — (a) current null로 14:00:30에 돌리면 `box-hourly` 행 0건·`box-hourly` 상태 미기록. (b) 관측 14:00:15인 current(now 14:00:30, 15초 경과)로 돌려도 (a)와 같다. (c) 이어서 같은 시간 14:01:00에 관측 14:00:58인 current를 주고 돌리면 행 1건이고 `현재 김프` 필드가 값(`확인 불가` 아님)이며 `box-hourly` 상태 lastNotifiedAt = 14:01:00이다. (d) 이어서 14:01:30에 다시 돌리면 `box-hourly` 행은 여전히 1건이다. (e) 별도 시나리오: current null로 14:05:00에 돌리면 행 1건이고 `현재 김프` 필드가 `확인 불가`다 | design E1·E2·E3·반목표(10초 넘은 값 미사용·시간당 1건), 이슈 AC 1~4, codex 스펙 리뷰 ISSUE-3(재실행 중복) | `요구` | T1 | `신규테스트` `io.premiumspread.application.job.ownermarket.OwnerMarketSignalJobTest` (기존 클래스에 메서드 추가) | `./gradlew :apps:batch:test --tests io.premiumspread.application.job.ownermarket.OwnerMarketSignalJobTest --offline` | exit 0 |
| AC3 | 보류 회차에 `Box hourly deferred` INFO 로그가 reason과 함께 1줄 남는다 — 포트가 null → `reason=unavailable`, 15초 지난 값 → `reason=stale`(ageMs 포함). 유예 뒤 current 없이 보낸 회차에는 `Box hourly sent without current premium` WARN 1줄이 남는다 | design E7, 이슈 "current 를 못 읽었을 때 원인 로그", codex 스펙 리뷰 ISSUE-2(reason 축소) | `요구` | T1 | `신규테스트` `io.premiumspread.application.job.ownermarket.OwnerMarketSignalJobTest` (`OutputCaptureExtension`) | AC2와 같은 명령 | exit 0 |
| AC4 | `RedisTtl.PREMIUM`이 15초이고 `RedisTtl.PREMIUM − MarketEvidence.CURRENT_MAX_AGE ≥ 5초`다 | design E4·E5, 이슈 "TTL을 신선도 기준 10초보다 길게" | `요구` | T1 | `신규테스트` `io.premiumspread.infrastructure.common.cache.premium.PremiumCacheTtlContractTest` | `./gradlew :infrastructure:common:test --tests io.premiumspread.infrastructure.common.cache.premium.PremiumCacheTtlContractTest --offline` | exit 0 |
| AC5 | `BatchSchedulingProperties()` 기본 `ownerMarketSignal.startupDelay`가 10초이고, `application.yml` 바인딩 결과도 10초(`fixedRate` 30초 유지)다. `startupDelay`가 음수면 생성이 `IllegalArgumentException`으로 거부된다. `OwnerMarketSignalScheduler.evaluate`의 `@Scheduled.initialDelayString`이 `${batch.scheduling.owner-market-signal.startup-delay:10000}`이다 | design E6, 이슈 "기동 후 initial delay 를 지나서 첫 실행" | `요구` | T1 | `신규테스트` `io.premiumspread.config.OwnerMarketJobConfigTest` (기존 클래스에 메서드 추가) | `./gradlew :apps:batch:test --tests io.premiumspread.config.OwnerMarketJobConfigTest --offline` | exit 0 |
| AC6 | 실제 MySQL 통합 회차에서 14:00:30(current 없음) 뒤 `BOX_HOURLY` outbox 행 0개, 같은 시간 14:01:00(current 있음) 뒤 DISCORD 행 1개이고 본문에 `현재 김프: 확인 불가`가 없다. 14:01:30 회차 뒤에도 `BOX_HOURLY` 행은 1개다 | design E1·E3, 이슈 AC "다음 회차에서 current 가 생기면 값이 채워진 1건", codex 스펙 리뷰 ISSUE-3 | `요구` | T1 | `신규테스트` `io.premiumspread.application.job.OwnerMarketBoxHourlyIntegrationTest` (기존 클래스에 메서드 추가) | `./gradlew :apps:batch:integrationTest --tests io.premiumspread.application.job.OwnerMarketBoxHourlyIntegrationTest --offline` | exit 0 |
| AC7 | `docs/runbooks/redis-contract.md`의 `premium:{korea}:{foreign}:{symbol}` TTL 칸이 `15초`이고, `docs/runbooks/owner-market-alert.md`의 박스 시간당 보고 절에 current 대기 규칙과 `OWNER_MARKET_SIGNAL_STARTUP_DELAY`가 있다 | 아키텍처 규칙 "Redis TTL 변경은 runbook 동시 변경", 이슈 AC "runbook 표기가 코드와 일치" | `요구` | T1 | `신규테스트` `io.premiumspread.infrastructure.common.cache.premium.PremiumCacheTtlContractTest` (runbook 파일을 읽어 표 행 단언) · `io.premiumspread.config.OwnerMarketJobConfigTest` (runbook env 단언) | AC4·AC5와 같은 명령 | exit 0 |

**기준 개수**: 7개

**분할하지 않는 이유**: 해당 없음(8개 이하)

**티어 강등 사유**: 없음 (전부 T1)

## 회귀 방어선

| # | 지켜야 할 동작 | 검증 명령 |
|---|---|---|
| R1 | 기존 시장 신호·박스 신호·극단·요약·정시 보고(#185 AC1~AC5)와 모듈 경계 | `./gradlew test architectureTest :infrastructure:common:integrationTest :apps:api:integrationTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon` |
| R2 | premium cache cutover·legacy read window 5초 계약 | `./gradlew :infrastructure:common:test --tests io.premiumspread.infrastructure.common.cache.premium.PremiumCacheCutoverTest --offline` |
| R3 | 정본 문서 검사(runbook 변경) | `bash docs/check-documentation.sh` |

## 증거 로그

> 구현 중 append only. 지우거나 고쳐 쓰지 말 것.

### 기준선 (Gate 1 작성 시점, 구현 전)

```
[BASELINE] 2026-12-04 f6538fb
$ ./gradlew :domain:test --tests io.premiumspread.domain.ownermarket.BoxHourlyPolicyTest :apps:batch:test --tests io.premiumspread.application.job.ownermarket.OwnerMarketSignalJobTest --tests io.premiumspread.config.OwnerMarketJobConfigTest :infrastructure:common:test --tests io.premiumspread.infrastructure.common.cache.premium.PremiumCacheCutoverTest --offline -q
exit 0
$ bash docs/check-documentation.sh
documentation check passed (20 files, 15 required paths)
exit 0
(PremiumCacheTtlContractTest 는 아직 없다. 각 AC 의 RED 는 테스트 작성 직후, 기대한 단언 실패로 기록한다)
```

### AC1·AC2·AC3·AC6 (Task 1)

RED (기대한 단언 실패, 컴파일 오류 아님)
- AC2·AC3: `./gradlew :apps:batch:test --tests io.premiumspread.application.job.ownermarket.OwnerMarketSignalJobTest --offline` -> `54 tests completed, 3 failed`. `시간당 - current 가 없으면 ... 0건`(OwnerMarketSignalJobTest.kt:909, current 없이도 1건 발송), `시간당 - 15초 지난 current 는 없는 것과 같아 보류한다`(:931), `시간당 - 보류와 결측 발송은 reason 로그를 남긴다`(:953, 문구 없음) 모두 AssertionError. 현재 코드는 current 없이도 보내기 때문이다.
- AC6: `./gradlew :apps:batch:integrationTest --tests io.premiumspread.application.job.OwnerMarketBoxHourlyIntegrationTest --offline` -> `2 tests completed, 1 failed`. `current 가 없는 14시 0분 30초는 행이 없고 ...` 가 첫 단언(hourlyRows 0건, OwnerMarketBoxHourlyIntegrationTest.kt:125)에서 AssertionFailedError.
- AC1: `./gradlew :domain:test --tests io.premiumspread.domain.ownermarket.BoxHourlyPolicyTest --offline` -> `11 tests completed, 1 failed`. `ready 는 13시 59분 봉이 있어도 current 가 없으면 유예 5분 전까지 거짓이다`(BoxHourlyPolicyTest.kt:75) AssertionFailedError (정책이 current 를 아직 무시해 true).

GREEN (같은 명령, 구현 후)
- 위 세 명령 모두 `BUILD SUCCESSFUL`.
- 모듈 명령 `./gradlew :domain:test :apps:batch:test --offline` -> `BUILD SUCCESSFUL`.

### AC4·AC7(redis-contract) (Task 2)

- RED: `PremiumCacheTtlContractTest` 3건 실패 — `expected: 15S but was: 5S`, margin `-5S` < `5S`, runbook 에 `| `premium:{korea}:{foreign}:{symbol}` | 15초 |` 행 없음.
- GREEN: 같은 명령 `BUILD SUCCESSFUL`. R2 `PremiumCacheCutoverTest` `BUILD SUCCESSFUL`. 모듈 명령 `:modules:redis:test :infrastructure:common:test` `BUILD SUCCESSFUL`.

### AC5·AC7(owner-market-alert) (Task 3)

- RED (startupDelay 기본 ZERO 로 컴파일 후): `./gradlew :apps:batch:test --tests io.premiumspread.config.OwnerMarketJobConfigTest --offline` -> 4건 실패(기본값 10초 단언 `시장 신호 기동 지연 기본값은 10초다`, yml 바인딩 startupDelay, `@Scheduled.initialDelayString` 단언, runbook 에 `OWNER_MARKET_SIGNAL_STARTUP_DELAY`·`Box hourly deferred` 없음). 모두 단언 실패.
- GREEN: 같은 명령 `BUILD SUCCESSFUL`. 모듈 `./gradlew :apps:batch:test --offline` `BUILD SUCCESSFUL`. R3 `bash docs/check-documentation.sh` -> `documentation check passed (20 files, 15 required paths)`.

### 최종 검증 (리뷰 수정 반영 후)

```
[FINAL] 2026-12-04 0d8c9120 (이후 5ae6dcb7 은 .ai/PROJECT_STATUS.md 만 변경)
리뷰: sdd 최종(opus) Important 2·Minor 6 → 수정 커밋 0d8c9120(runbook 결측·한계 정정, 통합 테스트 양성 단언, design 영향 보강), 재리뷰 Clean
      codex 표준 지적 없음 · codex 집중 high 1(시간 경계 유실) → 반박, codex ACCEPTED
$ ./gradlew test architectureTest :infrastructure:common:integrationTest :apps:api:integrationTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon   (R1, AC1~AC6 테스트·R2 PremiumCacheCutoverTest 포함)
BUILD SUCCESSFUL in 4m 39s
75 actionable tasks: 52 executed, 23 up-to-date
exit=0
$ bash docs/check-documentation.sh   (R3, AC7 runbook)
documentation check passed (20 files, 15 required paths)
exit=0
```

## 사람 확인 (T4)

해당 없음 (T4 기준 없음)

## 변경 요청

| 대상 | 변경 전 | 변경 후 | 사유 | 승인 |
|---|---|---|---|---|

## 최종 판정

```
DoD VERDICT: issue-187-box-hourly-current @ 5ae6dcb7
  수용기준 표:     7개  (T1 7 · T2 0 · T3 0 · T4 0)
  T1/T2 자동:      7개 중 7개 PASS
  T3 기록 제출:    0개 중 0건
  T4 사람 확인:    0개 중 0건 완료, 0건 대기
  변경 요청:       0건
  => VERIFIED
```
