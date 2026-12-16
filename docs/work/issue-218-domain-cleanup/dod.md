---
feature: domain 쓰지 않는 포트·메서드·분기 제거, 중복 헬퍼 통합
slug: issue-218-domain-cleanup
status: FROZEN
frozen_at: 2026-12-16 (Orca 코디네이터 승인 msg_f04dc3b0dadf — 조건: 다른 모듈은 design.md 영향 밖의 컴파일 추종 줄만, 먼저 머지된 PR과 충돌하면 dev rebase 후 재검증)
verdict_commit: d1aafbdc
source: https://github.com/geonyeop123/premium-spread/issues/218
---

## 범위

**포함**

- 참조 0인 port 5개, `DeliveryStatus`, `PremiumPolicy.calculateRate`, `TickerRepository.findLatestKorea`·`findLatestForeign`, 주입 0인 `ExchangeRateService`(+테스트·boundary 목록 줄) 삭제 (design D1~D5)
- 도달 불가 분기 2개 삭제: `BaseEntity.guard`·`validateBeforeWrite`, `AccountLiveSeriesWindow.of`의 음수 분기 (D6·D7)
- 단순화 6건: registerTarget `at` 제거, `ExactTransfer.krwAfter` 제거, `nextWarned` 식, PremiumPolicy scale·normalize 통합, HedgeQuote private 래퍼 3개 제거, `AccountAlertPolicy.decide` 기본값 제거 (D8~D13)
- 중복 통합 5건: 쿨다운, 정시 버킷, leg 상태·`ReferenceLegs` 생성, `REARM_WIDTH` 문구, `LedgerEpisodeStatus` enum (D14~D18)
- 테스트 정리: 무의미·중복 테스트 4개 삭제, accountpnl private 빌더를 `LedgerFixtures.kt`로 통합 (D19~D21)
- 위 변경을 컴파일하는 데 필요한 `apps:api`·`apps:batch`·`infrastructure:common` 최소 수정

**제외** *(명시적으로 하지 않는 것 — scope creep 차단선)*

- `premium/PremiumService.kt`, `PremiumSnapshot`·`PremiumAggregationSnapshot` 보조 생성자, `NotificationSubscription` symbol 진입점 (#219)
- 다른 모듈의 리팩터링(#219~#223 소관). 컴파일 추종 외 수정 없음
- `AccountPnlAlertContent.hourly`의 정시 계산(이슈 목록 밖)
- API 응답·DB 스키마·Redis·알림 문구 변경

## 기존 gate 조사

| 찾아본 것 | 있었나 | 쓸 수 있나 |
|---|---|---|
| architecture test | 있음 — root `architectureTest` | 회귀 방어선(R1). domain에 framework 의존을 새로 넣지 않았는지 본다 |
| lint 규칙 | 있음 — ktlint·detekt (`quality-gate.yml`) | 회귀 방어선(R2) |
| custom gradle task | 있음 — `jacocoDomainCoverageVerification`(Domain line 85%), 모듈별 `integrationTest` | AC2 수단. AC1은 이슈 검증 명령 그대로 |
| CI job | 있음 — `quality-gate.yml`(test·jacoco·architectureTest·integrationTest·harness·문서 검사) | PR에서 같은 gate가 다시 돈다 |

## 수용기준

| # | 수용기준 (관찰 가능) | 근거 | 출처 | 티어 | 검증 수단 | 검증 명령 | 통과 조건 |
|---|---|---|---|---|---|---|---|
| AC1 | 이슈 검증 명령이 통과한다 | 이슈 완료 기준 1 | `요구` | T1 | `기존` gradle task 조합(단일 호출) | `./gradlew test architectureTest :infrastructure:common:integrationTest :apps:api:integrationTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon` | exit 0 |
| AC2 | Domain line coverage가 85% 이상이다 | 이슈 완료 기준 2 | `요구` | T1 | `기존` `jacocoDomainCoverageVerification` | `./gradlew test jacocoTestReport jacocoDomainCoverageVerification --offline --no-daemon` | exit 0, 측정 비율을 PR 본문에 기록 |
| AC3 | design D1~D5의 삭제 대상 심볼(`TickerAggregationReadPort`, `TickerAggregationWritePort`, `PremiumAggregationWritePort`, `TickerWritePort`, `PremiumWritePort`, `DeliveryStatus`, `calculateRate`, `findLatestKorea`, `findLatestForeign`, `ExchangeRateService`)과 D6의 `guard`/`validateBeforeWrite`가 `*.kt` 파일 어디에도 없다 | 이슈 완료 기준 3 "PR 본문에 삭제 항목별 grep 0건 증거" | `요구` | T1 | `기존` grep | `git grep -nwE 'TickerAggregationReadPort\|TickerAggregationWritePort\|PremiumAggregationWritePort\|TickerWritePort\|PremiumWritePort\|DeliveryStatus\|calculateRate\|findLatestKorea\|findLatestForeign\|ExchangeRateService\|validateBeforeWrite' -- '*.kt'` 과 `git grep -nE 'fun guard\\(\|guard\\(\\)' -- 'domain/**/*.kt'` | 둘 다 출력 0줄(exit 1). 항목별 결과를 PR 본문에 기록 |
| AC4 | `MarketAlertState.cooledDown(cooldown, now)`가 `lastNotifiedAt == null`이면 true, 경과 시간이 cooldown과 같으면 true(경계 포함), 1ns 모자라면 false이다. 세 정책 파일에 private `cooledDown`이 없다 | D14 — 통합한 판정의 경계를 한 곳에서 고정 | `요구` | T1 | `신규테스트` `io.premiumspread.domain.ownermarket.MarketAlertModelTest`(기존 클래스에 cooledDown 테스트 추가) | `./gradlew :domain:test --tests '*MarketAlertModelTest' --offline --no-daemon` | exit 0 |
| AC5 | `HourBucket.start(at, zone)`이 Asia/Seoul에서 `01:59:59.999Z`→`01:00Z`, `02:00:00Z`→`02:00Z`이고, 기존 `NetPercentSwingPolicyTest`의 bucketStart 단언을 모두 옮겨 통과한다. `BoxHourlyPolicy`·`NetPercentSwingPolicy`에 정시 내림 식(`truncatedTo(ChronoUnit.HOURS)`)이 없다 | D15 | `요구` | T1 | `신규테스트` `io.premiumspread.domain.common.time.HourBucketTest` | `./gradlew :domain:test --tests '*HourBucketTest' --offline --no-daemon` | exit 0 |
| AC6 | `PositionLegs.isOpen`·`hedged`·`isFlat`이 (korea 비었음/있음 × foreign flat/아님) 4조합에서 기존 식과 같은 값을 낸다. `ReferenceLegs.of(legs)`·`of(position)`이 foreign 수량을 절댓값으로 넣는다(short·long 둘 다) | D16 | `요구` | T1 | `신규테스트` `io.premiumspread.domain.accountpnl.AccountAlertStateTest`(PositionLegs 상태), `PositionEpisodePolicyTest`(ReferenceLegs.of) | `./gradlew :domain:test --tests '*AccountAlertStateTest' --tests '*PositionEpisodePolicyTest' --offline --no-daemon` | exit 0 |
| AC7 | `LiquidationProximityContent`가 렌더링한 footer·rearm 안내 문자열이 변경 전과 같고(`10%p` 포함), 소스에 `"10%p"` 리터럴이 없다 | D17 — 문구 불변 | `요구` | T1 | `기존` `LiquidationProximityContentTest`(문구 단언) + grep | `./gradlew :domain:test --tests '*LiquidationProximityContentTest' --offline --no-daemon` 과 `git grep -n '10%p' -- domain/src/main` | test exit 0, grep 0줄 |
| AC8 | 실제 MySQL에서 `JdbcAccountPnlLedgerReader`가 OPEN·CLOSED episode를 `LedgerEpisodeStatus.OPEN`·`CLOSED`로 읽는다. api ledger 응답의 `status` JSON 값은 `"OPEN"`·`"CLOSED"` 문자열 그대로다 | D18 — 타입은 바꾸고 외부 계약은 유지 | `요구` | T1 | `기존` `JdbcAccountPnlLedgerReaderIntegrationTest`(enum 단언으로 갱신), `AccountPnlLedgerContractTest` | AC1 명령에 포함 | exit 0 |
| AC9 | 지운 테스트 4개(D19·D20)가 없고, accountpnl 테스트 파일들에 `private fun korea(`·`private fun foreign(` 정의가 없다. 옮긴 테스트의 기대값 숫자는 바뀌지 않는다 | D19~D21 | `요구` | T1 | `기존` grep + `git diff` 검토 | `git grep -nE 'private fun (korea\|foreign)\\(' -- 'domain/src/test/kotlin/io/premiumspread/domain/accountpnl/'` | 0줄. diff에서 `isEqualByComparingTo`·`isEqualTo` 기대 리터럴 변경 0건 |

**기준 개수**: 9개

**분할하지 않는 이유**: 이슈 하나가 "domain 정리"라는 한 결정 묶음이고, 기준 대부분이 같은 검증 명령(AC1)으로 닫힌다. 사용자가 이슈 단위를 정했다.

**티어 강등 사유**: 없음 (전부 T1)

## 회귀 방어선

| # | 지켜야 할 동작 | 검증 명령 |
|---|---|---|
| R1 | 모듈 경계·domain 허용 의존 | `./gradlew architectureTest --offline --no-daemon` (AC1에 포함) |
| R2 | ktlint·detekt | `.github/workflows/quality-gate.yml`의 ktlint·detekt 명령 |
| R3 | 정리한 정책의 기존 단위 테스트(쿨다운 3정책, BoxHourly, NetPercentSwing, PositionEpisode·Guard·ReferenceStep, PositionChange, BoxTransferPlanner, AccountLivePosition, PremiumPolicy, AccountAlertPolicy)가 단언 변경 없이 통과 | `./gradlew :domain:test --offline --no-daemon` (AC1에 포함) |

## 증거 로그 (append only)

| 시각 | 기준 | 명령 | 결과 |
|---|---|---|---|
| 2026-12-16 | 스펙 리뷰 | codex adversarial-review (design.md·dod.md, 작업 트리) | approve, ISSUES 없음. codex가 리뷰 중 dev 기준선으로 AC1 명령을 실행해 exit 0 |
| 2026-12-16 | AC1·R1·R3 | `./gradlew test architectureTest :infrastructure:common:integrationTest :apps:api:integrationTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon` (d1aafbdc) | exit 0, BUILD SUCCESSFUL 6m25s. 2,604 tests / 실패 0 / skip 0 (domain 884, architectureTest 36, api test 177·integration 154, batch test 516·integration 151, infra common test 62·integration 217, infra api 37, infra batch 303, modules·supports 67) |
| 2026-12-16 | AC2 | `./gradlew test jacocoTestReport jacocoDomainCoverageVerification --offline --no-daemon` | exit 0. domain jacocoTestReport LINE 4,329/4,551 = 95.12% |
| 2026-12-16 | AC3 | 두 `git grep` 명령 | 둘 다 0줄 |
| 2026-12-16 | AC4 | AC1 결과 `MarketAlertModelTest` | 20 tests / 실패 0 (`cooledDown 은 보낸 적이 없거나 cooldown 이 다 지났을 때만 참이다` 포함) |
| 2026-12-16 | AC5 | AC1 결과 `HourBucketTest` | 1 test / 실패 0 (`정시 버킷 경계는 zone 정시로 내림한다`) |
| 2026-12-16 | AC6 | AC1 결과 `AccountAlertStateTest`·`PositionEpisodePolicyTest` | 14·18 tests / 실패 0 (`PositionLegs 는 두 leg 조합으로 열림·헤지·flat 을 판정한다`, `ReferenceLegs of(legs) ...`, `ReferenceLegs of(position) ...`) |
| 2026-12-16 | AC7 | `LiquidationProximityContentTest` + `git grep -n '10%p' -- domain/src/main` | 6 tests / 실패 0, grep 0줄 |
| 2026-12-16 | AC8 | AC1 결과 `JdbcAccountPnlLedgerReaderIntegrationTest`·`AccountPnlLedgerContractTest` | 7·12 tests / 실패 0 |
| 2026-12-16 | AC9 | `git grep -nE 'private fun (korea\|foreign)\(' -- 'domain/src/test/kotlin/io/premiumspread/domain/accountpnl/'` + diff 검토 | 0줄. 기대 리터럴 변경 0건 |
| 2026-12-16 | R2 | quality-gate.yml 의 ktlint·detekt 명령 | 둘 다 exit 0 (detekt MaxLineLength 1건은 d1aafbdc 에서 수정) |
| 2026-12-16 | Gate 2 | 위 전부 | **PASS** |
