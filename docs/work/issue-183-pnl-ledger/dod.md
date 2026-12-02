---
feature: 확정 손익 장부 — owner 전용 조회 API·웹 /pnl·정산 확정 알림
slug: issue-183-pnl-ledger
status: FROZEN
frozen_at: 2026-12-02 (계약 승인 — MANUAL 합계 제외 권장안)
verdict_commit: 943f182
source: https://github.com/geonyeop123/premium-spread/issues/183
---

## 범위

**포함**

- owner 전용 조회 API 2개: `GET /api/v1/account-pnl/episodes`, `GET /api/v1/account-pnl/summary` (design D1~D6)
- 웹 `/pnl` 화면과 owner 전용 내비 '손익' (design D8)
- 정산 확정 Discord 알림, 건·settled_seq 당 1회 (design D7)
- `http/api` 샘플, runbook·deployment 문서 (design D9)

**제외**

- 이체 비용 수동 보정 입력, 정산 로직(#130) 변경, PENDING 재정산 트리거, 박스 차트 겹치기
- 새 Flyway migration (design D7 — 필요 없음)

## 기존 gate 조사

| 찾아본 것 | 있었나 | 쓸 수 있나 |
|---|---|---|
| architecture test | 있음 — root `architectureTest` (모듈·레이어·import 경계) | 예 — 회귀 방어선 R1 |
| lint 규칙 | 있음 — ktlint(CI `quality-gate.yml`), web `eslint`, `noHexColors.test.ts`·`noPaletteColors.test.ts`(색 토큰 강제) | 예 — R2·R3 |
| custom gradle/npm task | 있음 — `verifyTestIsolationPolicy`, `harnessCheck`, `:infrastructure:common:verifyMigrations`, `docs/check-documentation.sh` | 예 — R1·R4 |
| CI job | 있음 — `.github/workflows/quality-gate.yml` | 최종 증거 |
| 알림 문구 적합성 | 있음 — `io.premiumspread.domain.alertmessage.AlertMessageSpecConformanceTest` | 예 — AC8 에 행 추가 |
| 공개 endpoint 정책 테스트 | 있음 — `io.premiumspread.infrastructure.api.security.PublicEndpointPolicyTest` | AC2 는 새 클래스로 둔다(경로 단정만) |

## 수용기준

| # | 수용기준 (관찰 가능) | 근거 | 출처 | 티어 | 검증 수단 | 검증 명령 | 통과 조건 |
|---|---|---|---|---|---|---|---|
| AC1 | 두 endpoint 에 대해 토큰 없이 요청하면 401, 허가 목록 밖 회원이면 404 `ACCOUNT_PNL_NOT_FOUND`, 허가 목록이 비면 owner 이메일 회원도 404, 허가 목록에 그 이메일만 넣으면 같은 회원이 200 을 받는다 | D1·D2 | `요구` | T1 | `신규테스트` `io.premiumspread.interfaces.api.accountpnl.AccountPnlLedgerAuthContractTest` | `./gradlew :apps:api:integrationTest --tests io.premiumspread.interfaces.api.accountpnl.AccountPnlLedgerAuthContractTest --offline` | exit 0 |
| AC2 | `PublicEndpointPolicy.isPublic(GET, /api/v1/account-pnl/episodes)` 와 `.../summary` 가 false 다 | 공개 노출 방지 | `요구` | T1 | `신규테스트` `io.premiumspread.infrastructure.api.security.AccountPnlEndpointNotPublicTest` | `./gradlew :infrastructure:api:test --tests io.premiumspread.infrastructure.api.security.AccountPnlEndpointNotPublicTest --offline` | exit 0 |
| AC3 | 장부 정책이 CONFIRMED·MANUAL·PENDING·NONE 혼합 픽스처에서 `confirmedTotalKrw`·월별·곡선을 CONFIRMED 건 `total` 로만 내고, MANUAL·PENDING 은 건수로만 내며 쪽 값(`koreaRealizedKrw` 등)은 어떤 합계에도 쓰지 않는다(MANUAL 건의 korea 값을 바꿔도 합계 불변). 합계가 NULL 인 건을 0 으로 더하지 않는다(MANUAL 건 total 을 0 으로 바꾸면 `counts.manual` 이 갈림을 단정). 확정 뒤 새 사건이 PENDING 인 건은 confirmed 와 pending 둘 다에 센다 | D4 | `요구` | T1 | `신규테스트` `io.premiumspread.domain.accountpnl.AccountPnlLedgerPolicyTest` | `./gradlew :domain:test --tests io.premiumspread.domain.accountpnl.AccountPnlLedgerPolicyTest --offline` | exit 0 |
| AC4 | `settled_at` 이 `2026-01-31T15:00:00Z`(KST 2/1 00:00)인 건은 `2026-02`, `14:59:59.999999Z` 인 건은 `2026-01` 로 집계되고, JVM 기본 시간대를 UTC·America/New_York 로 바꿔도 결과가 같다. 곡선 점은 `settled_at ASC, id ASC` 누적이다 | D5 | `요구` | T1 | `신규테스트` `io.premiumspread.domain.accountpnl.AccountPnlLedgerMonthTest` | `./gradlew :domain:test --tests io.premiumspread.domain.accountpnl.AccountPnlLedgerMonthTest --offline` | exit 0 |
| AC5 | 시드가 null 이면 `returnPercent` 가 null, 시드 10,000,000 과 합계 123,456 이면 `1.23`, 시드 0 이하는 생성 시 예외다 | D5 | `요구` | T1 | `신규테스트` `io.premiumspread.domain.accountpnl.AccountPnlLedgerReturnTest` | `./gradlew :domain:test --tests io.premiumspread.domain.accountpnl.AccountPnlLedgerReturnTest --offline` | exit 0 |
| AC6 | 조회 adapter 가 MySQL 에서 `opened_at` `[from,to)` 경계(from 포함·to 제외), `opened_at DESC, id DESC` 정렬, size 만큼 읽고 keyset 커서로 이어 읽을 때 같은 `opened_at` 의 행이 빠지거나 겹치지 않으며 마지막 페이지에서 다음 커서가 없다, NULL 열을 null 로 매핑한다. `settled()` 는 NONE 건을 돌려주지 않는다 | D3·D6 | `요구` | T1 | `신규테스트` `io.premiumspread.infrastructure.common.persistence.jdbc.accountpnl.JdbcAccountPnlLedgerReaderIntegrationTest` | `./gradlew :infrastructure:common:integrationTest --tests io.premiumspread.infrastructure.common.persistence.jdbc.accountpnl.JdbcAccountPnlLedgerReaderIntegrationTest --offline` | exit 0 |
| AC7 | 정산 Job 이 건을 확정(CONFIRMED·MANUAL)하면 `account_pnl_mail` 에 event key `account-realized-pnl-settled-{id}-{seq}` DISCORD 행이 1개 생기고(enqueue 기준 — 전달은 기존 at-least-once) EMAIL 행은 없다. 같은 seq 를 다시 돌리거나(새 Job 인스턴스 = 재기동) 단조 조건에 막히면 행 수가 늘지 않는다. 미확정 회차는 행을 만들지 않는다. 새 seq 로 재정산되면 그 seq 키로 1개 더 생긴다 | D7 | `요구` | T1 | `신규테스트` `io.premiumspread.application.job.AccountRealizedPnlSettledAlertIntegrationTest` | `./gradlew :apps:batch:integrationTest --tests io.premiumspread.application.job.AccountRealizedPnlSettledAlertIntegrationTest --offline` | exit 0 |
| AC8 | 확정 알림 문구: CONFIRMED 는 제목 `확정 손익 +N원` 과 빗썸·바이낸스(USDT)·환율 칸, MANUAL 은 `확정 손익(빗썸)` 제목과 "합계 제외" 문구를 내며, 둘 다 footer 에 `건 #{id} · 정산 {seq}` 가 있다. 적합성 표에 두 행이 더해져 통과한다 | D7 | `요구` | T1 | `신규테스트` `io.premiumspread.domain.accountpnl.RealizedPnlSettledContentTest` | `./gradlew :domain:test --tests io.premiumspread.domain.accountpnl.RealizedPnlSettledContentTest --offline` | exit 0 |
| AC9 | API 응답 shape: summary 가 `confirmedTotalKrw, counts{confirmed,manual,pending}, months[], curve[], seedKrw, returnPercent` 를 내고 시드 미설정이면 `seedKrw`·`returnPercent` 가 JSON null, episodes 가 NULL 금액을 JSON null 로 내고 `nextCursor` 를 낸다. `to <= from`·size 범위 밖·잘못된 cursor 면 400 | D3 | `추론` | T1 | `신규테스트` `io.premiumspread.interfaces.api.accountpnl.AccountPnlLedgerContractTest` | `./gradlew :apps:api:integrationTest --tests io.premiumspread.interfaces.api.accountpnl.AccountPnlLedgerContractTest --offline` | exit 0 |
| AC10 | 웹 변환: 타일 문구(누적·시드 %·이번 달 KST·미확정 건수, 시드 없음이면 "시드 미설정"), 월별 행, 곡선 점(초 단위 time·누적값), 정산 배지 라벨이 픽스처대로 나온다 | D8 | `요구` | T1 | `신규테스트` `apps/web/src/lib/pnl/pnlView.test.ts` | `npm --prefix apps/web run test -- src/lib/pnl/pnlView.test.ts` | exit 0 |
| AC11 | 웹 화면 상태: 비로그인이면 로그인 안내, API 404 면 "볼 수 없는 화면" 문구를 보이고 금액 요소를 렌더하지 않는다 | D8 | `요구` | T1 | `신규테스트` `apps/web/src/components/pnl/PnlScreen.test.tsx` | `npm --prefix apps/web run test -- src/components/pnl/PnlScreen.test.tsx` | exit 0 |
| AC12 | 헤더 내비 '손익'은 access 판별이 owner 일 때만 보이고, 비로그인·비owner 면 없다 | D8 | `요구` | T1 | `신규테스트` `apps/web/src/components/Header.test.tsx` | `npm --prefix apps/web run test -- src/components/Header.test.tsx` | exit 0 |
| AC13 | `/pnl` 다크·라이트 캡처를 사람이 보고 승인한다(픽스처 데이터, 실제 금액 없음) | D8 | `요구` | T4 | PR 코멘트 첨부 캡처 | — | 사람 승인 |
| AC14 | settled 기록에서 outbox INSERT 가 예외를 던지면 `settled_seq`·`total_realized_krw` 가 이전 값 그대로이고 outbox 행도 없다(같은 트랜잭션 롤백). 단조 조건에 막힌 기록은 outbox 행을 만들지 않는다 | D7 | `리뷰` | T1 | `신규테스트` `io.premiumspread.infrastructure.common.persistence.jdbc.accountpnl.JdbcAccountRealizedPnlStoreAlertIntegrationTest` | `./gradlew :infrastructure:common:integrationTest --tests io.premiumspread.infrastructure.common.persistence.jdbc.accountpnl.JdbcAccountRealizedPnlStoreAlertIntegrationTest --offline` | exit 0 |

**기준 개수**: 14개

**분할하지 않는 이유**: 이슈 #183 하나가 API·화면·알림을 한 기능(장부)으로 정의했고, 화면은 API 계약 없이는 검증할 수 없으며 알림은 장부 분류(D4)와 같은 상태 정의를 쓴다. 기준이 많은 것은 계층(domain·adapter·api·batch·web)마다 판정 수단이 달라서다.

**티어 강등 사유**

- AC13 → T4: 시각 디자인(대비·배치)의 판정은 사람 몫이다. 색 토큰 강제는 R3 이 자동으로 맡는다.

## 회귀 방어선

| # | 지켜야 할 동작 | 검증 명령 |
|---|---|---|
| R1 | 전체 unit·architecture·통합·migration | `./gradlew test architectureTest :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest :apps:api:integrationTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon` |
| R2 | 웹 lint | `npm --prefix apps/web run lint` |
| R3 | 웹 전체 vitest (색 토큰 강제 포함) | `npm --prefix apps/web run test` |
| R4 | 하네스·문서 검사 | `./gradlew harnessCheck --offline` |

## 증거 로그

> 구현 중 append only. RED/GREEN 원문은 태스크 보고서(로컬 `.superpowers/sdd/plan/task-N-report.md`)에 있고 여기에는 요약을 남긴다.

```
[RED] 2026-12-02 — 태스크별 (assertion 수준, 신규 타입 컴파일 실패만 있던 Task 1 제외)
AC3·AC4·AC5  Task 1: 신규 타입 부재 컴파일 실패 후 GREEN (21 tests)
AC8          Task 2: RealizedPnlSettledContent 부재 → OwnerAlertRoutingTest 2건 assertion 실패 → GREEN
AC6          Task 3: 변이 RED (tie-break 제거·to 포함) → 7 tests 중 3 failed → 복원 GREEN 7/7
AC7·AC14     Task 4: alerts 무시 상태로 실행 → 행 수 단언 실패 → GREEN 5/5·5/5
AC1·AC9      Task 5: owner 판정 제거 변이 → expected 404 but was 200 / NON_NULL 변이 → 필드 누락 → GREEN
AC2          Task 5: 회귀 가드(처음부터 통과 — 공개 목록에 넣은 적 없음)
AC10~AC12    Task 6: 테스트 파일별 assertion 실패 후 GREEN, 최종 리뷰 수정(KST 시각·순손익) 4건 RED 후 GREEN

[GREEN] 2026-12-02 @ 943f182 (이후 커밋은 문서만)
R1 ./gradlew test architectureTest :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest :apps:api:integrationTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon
   BUILD SUCCESSFUL in 5m 53s, 실패 0
   AccountPnlLedgerAuthContractTest 3+1(EmptyAllowList) · AccountPnlEndpointNotPublicTest 2 · AccountPnlLedgerPolicyTest 13
   AccountPnlLedgerMonthTest 4 · AccountPnlLedgerReturnTest 4 · JdbcAccountPnlLedgerReaderIntegrationTest 7
   AccountRealizedPnlSettledAlertIntegrationTest 5 · RealizedPnlSettledContentTest 5 · AccountPnlLedgerContractTest 12
   JdbcAccountRealizedPnlStoreAlertIntegrationTest 5 — 모두 failures=0 errors=0
R2 npm --prefix apps/web run lint → exit 0
R3 npm --prefix apps/web run test (Node 24.23.0) → Test Files 34 passed, Tests 251 passed (pnlView·PnlScreen·Header 포함)
R4 ./gradlew harnessCheck --offline → 하네스 검사 통과: 파일 22개 · docs/check-documentation.sh → passed
ktlint 1.8.0 (로컬 캐시 jar) → 위반 0
```

## 사람 확인 (T4)

| # | 확인 사항 | 확인자 | 날짜 | 앵커 |
|---|---|---|---|---|
| AC13 | `/pnl` 다크·라이트 캡처 | | | |

## codex 스펙 리뷰 반영 (1라운드, 4건 수용)

- Discord 1회 → outbox 행 1회로 계약 정정, footer 에 건·seq (AC7·AC8)
- `manualKoreaTotalKrw` 삭제 — 쪽 값은 덮일 수 있음 (AC3)
- 정산 UPDATE·outbox INSERT 단일 트랜잭션 소유자 명시 + 롤백 테스트 (AC14, 출처 `리뷰`)
- 500행 잘림 → keyset 커서 (AC6·AC9)

## 변경 요청

| 대상 | 변경 전 | 변경 후 | 사유 | 승인 |
|---|---|---|---|---|
| AC9 | summary 필드 목록에 `manualKoreaTotalKrw` | 해당 필드 삭제 | codex 스펙 리뷰 반영(삭제)이 AC3·design D3 에만 적용되고 AC9 문구에 남은 정합 누락. 새 기준이 아니라 승인된 결정과 맞추는 정정 | 2026-12-02 계약 승인(MANUAL 합계 제외·manualKoreaTotalKrw 삭제안) 범위 |

## 최종 판정

```
DoD VERDICT: issue-183-pnl-ledger @ 943f182 (코드 최종, 이후 문서만)
  수용기준 표:     14개  (T1 13 · T2 0 · T3 0 · T4 1)
  T1/T2 자동:      13개 중 13개 PASS
  T3 기록 제출:    0개 중 0건
  T4 사람 확인:    1개 중 0건 완료, 1건 대기
  변경 요청:       1건
  => AWAITING_HUMAN
```

**사람 확인이 필요한 항목**

- AC13: `/pnl` 다크·라이트 캡처(픽스처 데이터, 실제 금액 없음)를 PR 코멘트에 첨부하고 승인
