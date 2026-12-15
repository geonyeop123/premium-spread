---
feature: 포지션 기록(Tracking) 기능 완전 삭제 — 거래 준비 의존 포함
slug: issue-197-remove-tracking
status: FROZEN
frozen_at: 2026-12-15 (사용자 승인 — 코디네이터 msg_b5ee661d67a4 "이대로 승인", AC3 T2 강등 포함)
verdict_commit: c457eae0
source: https://github.com/geonyeop123/premium-spread/issues/197
---

## 범위

**포함**

- Tracking domain·JPA adapter·Facade·Controller·DTO·http 샘플·unit/integration 테스트·web 화면/훅/컴포넌트 삭제
- 거래 준비의 Tracking 의존 제거: `ACTIVE_TRACKING_EXISTS` 거부, prepare 응답 `previousTracking`, tracking 사건 무효화
- tracking 오류 코드 4개 삭제, Header 의 `/trackings` 메뉴 항목 삭제
- 문서(README·`.ai/*`·runbook·http README·swagger skill)의 tracking 서술 정리

**제외**

- `position` 테이블 DROP·Flyway migration, V12 `position` 행 수 검사 변경
- `TRACKING_EVENT` enum 값 삭제
- `/trackings`→`/stats` 리다이렉트(#202), `components/ui/tabs.tsx` 삭제, 메뉴 재구성
- registerTarget 의 member 행 잠금 제거(design D2)

## 기존 gate 조사

| 찾아본 것 | 있었나 | 쓸 수 있나 |
|---|---|---|
| architecture test | 있음 `./gradlew architectureTest` (`VerifiedBalanceNoCacheArchitectureTest` 가 `TradePreparationFacade.kt` 경로 고정) | 회귀 방어선 R1 |
| lint 규칙 | ktlint/detekt(`check`), web `npm run lint` | R1(gradle check 경로는 CI), R4 |
| custom gradle task | `:infrastructure:common:verifyMigrations`(DROP TABLE 차단, `MigrationResourcePolicyTest`), `harnessCheck`·`harnessCheckTest`, `docs/check-documentation.sh` | R1, R5 |
| CI job | `.github/workflows/quality-gate.yml` (compile·architectureTest·harnessCheck·문서 검사·test·integrationTest) | PR 에서 같은 task 를 돈다 |
| 응답 키 집합 계약 | 있음 `TradePreparationContractTest.PREPARATION_KEYS` (키 집합 통째 비교) | AC1 의 검증 수단 |

## 수용기준

| # | 수용기준 (관찰 가능) | 근거 | 출처 | 티어 | 검증 수단 | 검증 명령 | 통과 조건 |
|---|---|---|---|---|---|---|---|
| AC1 | 인증된 owner 의 `POST /api/v1/trade-preparations` 201·422 응답 키 집합이 `previousTracking` 을 포함하지 않는 기존 키 집합과 정확히 같다 | 이슈 "응답 필드 `previousTracking` 이 빠진다" | `요구` | T1 | `기존` `io.premiumspread.interfaces.api.tradeprep.TradePreparationContractTest` (`PREPARATION_KEYS` 에서 `previousTracking` 제거) | `./gradlew :apps:api:integrationTest --tests io.premiumspread.interfaces.api.tradeprep.TradePreparationContractTest --offline` | exit 0 |
| AC2 | 로그인·owner 상태에서 렌더한 `Header` 에 `href="/trackings"` 링크가 없다 | 이슈 "`/trackings` 링크가 메뉴에 없음" | `요구` | T1 | `신규테스트` `apps/web/src/components/Header.test.tsx` (케이스 추가) | `npx vitest run src/components/Header.test.tsx` (`apps/web`, Node 24) | exit 0 |
| AC3 | `git grep -il tracking -- ':!docs/work'` 출력이 design D8 허용 목록(아래 `## 허용 잔여`)과 정확히 같다 | 이슈 완료 기준 "`grep -ri tracking` 결과가 남겨 둔 것뿐" | `요구` | T2 | 재현 명령 | `git grep -il tracking -- ':!docs/work'` | 출력 줄 집합 = `## 허용 잔여` 목록 |

**기준 개수**: 3개

**분할하지 않는 이유**: 해당 없음(8개 이하)

**티어 강등 사유**

- AC3 → T2: 저장소 전체에서 한 단어의 부재를 보는 일회성 정리 확인이다. 영구 검사 스크립트를 만들면 Tailwind `tracking-*`·과거 기록 예외를 담은
  허용 목록을 계속 관리해야 하고, 그 스크립트 자체가 검증 대상이 된다. 이슈가 완료 기준을 grep 으로 정했다. 사람이 출력을 허용 목록과 대조한다.

## 허용 잔여 (AC3)

```text
apps/api/docs/instructions.md                       # Phase 0 초기 지침 원문(과거 기록)
apps/web/src/components/Header.tsx                  # Tailwind tracking-tight (자간)
docs/harness-changelog.md                           # 과거 변경 기록(행이 tracking 을 언급하면)
docs/superpowers/plans/2026-05-12-issue-27-premium-threshold-notification.md   # "checkbox syntax for tracking"
docs/superpowers/plans/2026-05-12-ws-phase1-infra.md
docs/superpowers/plans/2026-05-12-ws-phase2-binance.md
docs/superpowers/plans/2026-05-12-ws-phase3-bithumb.md
docs/superpowers/plans/2026-05-20-binance-bookticker.md
domain/src/main/kotlin/io/premiumspread/domain/tradeprep/TradePreparationInvalidationReason.kt   # TRACKING_EVENT
domain/src/test/kotlin/io/premiumspread/domain/tradeprep/TradePreparationInvalidationTest.kt     # TRACKING_EVENT 보존 회귀 테스트
apps/web/src/components/Header.test.tsx             # (CR1) AC2 테스트의 /trackings 부재 단언
.ai/PROJECT_STATUS.md                               # (CR1) #96 과거 설계 링크 경로
```

## 검사 산출물

해당 없음.

## 회귀 방어선

| # | 지켜야 할 동작 | 검증 명령 |
|---|---|---|
| R1 | 이슈 완료 기준 gradle 명령 전체(unit·architecture·migration DROP 차단·api/batch/common 통합) | `./gradlew test architectureTest :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest :apps:api:integrationTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon` |
| R2 | `TradePreparationInvalidationReason.valueOf("TRACKING_EVENT")` 가 그 값을 돌려준다(저장된 행 로딩 보존) | `./gradlew :domain:test --tests io.premiumspread.domain.tradeprep.TradePreparationInvalidationTest --offline` |
| R3 | registerTarget 이 member 행 잠금 → 계획 조회 순서를 지킨다(design D2) | `./gradlew :apps:api:test --tests io.premiumspread.application.tradeprep.TradePreparationFacadeTest --offline` |
| R4 | web lint·test·build 통과 | `npm run lint`, `npm test`, `npm run build` (`apps/web`, Node 24) |
| R5 | 하네스·정본 문서 검사 통과 | `./gradlew harnessCheck harnessCheckTest --offline`, `bash docs/check-documentation.sh` |

## 증거 로그

### 작성 시점 기준선

- AC3: `git grep -il tracking -- ':!docs/work' ':!docs/harness-changelog.md' | wc -l` → 80 (2026-12-15, `31f1686d`)

### RED (구현 전)

- AC1 (`ab31cc17`, 테스트만 바꾼 상태): `./gradlew :apps:api:integrationTest --tests io.premiumspread.interfaces.api.tradeprep.TradePreparationContractTest --offline`
  → `9 tests completed, 3 failed`, exit 1. 실패 3건 모두 `AssertionFailedError` 키 집합 불일치(실제 응답에 `previousTracking` 초과) — 예상한 이유.
- AC2 (`ab31cc17`): `npx vitest run src/components/Header.test.tsx` (Node 24.23.0)
  → `1 failed | 3 passed`, `expected <a …> to have a length of +0 but got 1` — 예상한 이유.

### GREEN·회귀 (구현 뒤)

- R1 전체 (`1edd794c` 리뷰 반영 커밋, 이후 커밋은 문서만):
  `./gradlew test architectureTest :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest :apps:api:integrationTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon`
  → BUILD FAILED, 실패 1건뿐: `:infrastructure:api:test` `RedisRefreshSessionStoreIntegrationTest > initializationError`
  (`ContainerLaunchException: Timed out waiting for container port to open` — 병렬 실행 부하 중 Redis 컨테이너 기동 실패, 이 변경이 건드리지 않은 모듈).
  나머지 task 결과(테스트 수 / 실패): domain:test 861/0, apps:api:test 170/0, apps:api:integrationTest 145/0, apps:batch:test 508/0,
  apps:batch:integrationTest 146/0, infrastructure:common:test 64/0, infrastructure:common:integrationTest 202/0, infrastructure:batch:test 298/0,
  architectureTest 36/0, modules·supports 62/0, verifyMigrations 통과.
- R1 실패 task 단독 재실행: `./gradlew :infrastructure:api:test --offline --no-daemon` → BUILD SUCCESSFUL, 34 tests / 0 failed.
- AC1 GREEN: 위 R1 실행의 `TradePreparationContractTest` 9 tests / 0 failed.
- AC2 GREEN: `npx vitest run src/components/Header.test.tsx` → 4 passed.
- R2: `TradePreparationInvalidationTest` 13 tests / 0 failed (R1 실행). R3: `TradePreparationFacadeTest` 25 tests / 0 failed (R1 실행).
- R4 (Node 24.23.0): `npm run lint` exit 0, `npm test` 32 files / 227 tests passed, `npm run build` 성공 — 경로 `/`, `/_not-found`, `/box`, `/login`, `/pnl`, `/register` (`/trackings` 없음).
- R4 재확인 (origin/dev `8cfe183c`(#200 머지)로 rebase 뒤): lint exit 0, `npm test` 34 files / 267 tests passed, build 경로 동일(`/trackings` 없음). dev 쪽 변경은 web·문서뿐이라 R1 백엔드 결과는 유효하다.
- R5: `./gradlew harnessCheck harnessCheckTest --offline` "모든 케이스 통과", `bash docs/check-documentation.sh` "documentation check passed (20 files, 15 required paths)".
- AC3 (`c457eae0`): `git grep -il tracking -- ':!docs/work'` → 11줄, `## 허용 잔여` 목록(CR1 포함)과 같다(`docs/harness-changelog.md` 는 이번 행이 단어를 쓰지 않아 나오지 않음).
- 실행 못 함: ktlint·detekt — `ci/bootstrap-quality-tools.sh` 가 로컬 네트워크 다운로드를 막는다(CI 전용). CI 5번 잡이 판정한다.

### 판정

```
DoD VERDICT: issue-197-remove-tracking @ c457eae0
  수용기준 표:     3개  (T1 2 · T2 1 · T3 0 · T4 0)
  T1/T2 자동:      3개 중 3개 PASS
  T3 기록 제출:    0개 중 0건
  T4 사람 확인:    0개 중 0건 완료, 0건 대기
  변경 요청:       1건 (CR1, 사용자 승인)
  => VERIFIED
```

## 변경 요청

### CR1 — AC3 허용 잔여에 2건 추가 (2026-12-15, 사용자 승인 — 코디네이터 msg_a2d408157271)

구현 뒤 AC3 명령 출력에 목록 밖 파일 2개가 나왔다. 둘 다 승인된 결정의 직접 결과이고 기능 참조가 아니다.

| 파일 | 줄 | 이유 |
|---|---|---|
| `apps/web/src/components/Header.test.tsx` | 39, 43 | AC2 테스트 자체가 `a[href="/trackings"]` 부재를 단언한다. 단어를 피하면 AC2 가 href 를 직접 보지 못한다 |
| `.ai/PROJECT_STATUS.md` | 159 | 완료된 #96 항목의 설계 링크 `docs/work/issue-96-trackings-fetch/design.md` — `docs/work/**` 과거 기록을 가리키는 경로다 |

AC3 의 통과 조건(출력 = 허용 목록)은 그대로 두고 허용 목록에 이 2줄을 더한다.
