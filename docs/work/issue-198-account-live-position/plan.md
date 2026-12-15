# #198 plan (결정 수준)

design.md·dod.md(FROZEN) 기준. 구현은 메인 세션이 태스크 순서대로 TDD, 태스크마다 커밋한다.
위임: 없음 — 태스크가 순차 의존(domain → 저장 → 조회 → API)이고 8개 미만이다.

## T1. Domain — 저장할 분해 값 (`PositionObservationBreakdown`)

- 파일: `domain/.../accountpnl/PositionObservationBreakdown.kt`(신규), 테스트 `PositionObservationBreakdownTest`
- 시그니처: `data class PositionObservationBreakdown(koreaQuantity, koreaAveragePrice, foreignQuantity, foreignEntryPrice,
  koreaPnlKrw, foreignPnlUsdt, koreaEntryFeeKrw?, foreignEntryFeeUsdt?, koreaExitFeeKrw, foreignExitFeeUsdt, fundingUsdt?)`,
  `companion fun of(pnl: AccountNetPnl): PositionObservationBreakdown` — `AccountPnlBreakdown.of(pnl)` 의 leg 값을 그대로 옮긴다.
  toString 은 타입명만.
- 테스트: 분해 합 == `pnl.netKrw`(compareTo 0, 반올림 전), 미확보 수수료·펀딩 null 보존, 수량·평단이 스냅샷 값.
- DoD: AC5 · 검증 `./gradlew :domain:test --tests '*PositionObservationBreakdownTest' --offline`

## T2. V34 + 저장 adapter + 보존

- 파일: `infrastructure/common/src/main/resources/db/migration/V34__create_account_pnl_observation_breakdown.sql`,
  `JdbcAccountPositionHistoryStore`(HOLDING 관측 INSERT 뒤 `insertBreakdown`), `JdbcAccountObservationRetentionStore`(breakdown DELETE 를 레그 DELETE 옆에),
  batch fixture `apps/batch/src/integrationTest/resources/batch-schema.sql` + `BatchTestConfig` 정리 테이블 목록 + `AccountPositionHistoryFixtureSchemaIntegrationTest` 목록 주석,
  api 계약 테스트 base 정리 목록.
- SQL: design D3 그대로. 쓰기는 `INSERT ... ON DUPLICATE KEY UPDATE episode_id = episode_id`.
- 테스트: `V34AccountPnlObservationBreakdownMigrationIntegrationTest`(빈 DB·V33→최신), `JdbcAccountPositionHistoryBreakdownIntegrationTest`
  (HOLDING 1행·값(round-trip = 도메인값.setScale(열 scale, HALF_UP)), FLAT 0행, pnl null 0행, 재호출 1행, 범위 초과 값으로 INSERT 실패 → 관측·사건 롤백),
  `JdbcAccountObservationRetentionStoreIntegrationTest` 에 breakdown 있는 관측 삭제 메서드.
- DoD: AC3·AC4·AC7·AC8 · 검증 `./gradlew :infrastructure:common:integrationTest --tests '*V34*' --tests '*HistoryBreakdown*' --tests '*RetentionStore*' --offline`, `:infrastructure:common:verifyMigrations`

## T3. batch 통합 — 실 Job 회차가 breakdown 을 쓴다

- 파일: `apps/batch/src/integrationTest/.../application/job/AccountObservationBreakdownIntegrationTest.kt`(PositionGuardAlertIntegrationTest 의 fake 패턴)
- 단언: 보유 중 회차 1회 → 관측 1·breakdown 1, `account_pnl_latest.net_krw` == 관측 `net_krw`.
- batch main 코드는 바꾸지 않는다.
- DoD: AC11 · 검증 `./gradlew :apps:batch:integrationTest --tests '*AccountObservationBreakdownIntegrationTest' --offline`

## T4. Domain — 조회 모델과 순수 계산 (`AccountLivePosition`)

- 파일: `domain/.../accountpnl/AccountLivePosition.kt`(신규): port `AccountLivePositionReadPort`, `AccountLiveSnapshot`(조합 결과),
  `HedgeStatus`, 계산 `AccountLivePosition.of(snapshot, now)` → 표시 모델(D4 반올림·잔차, D5 진행률·다음 단계·헤지, stale 180초).
- port: `fun live(): AccountLiveSnapshot`, `fun series(episodeId: Long, from: Instant, to: Instant, bucketSeconds: Long): List<AccountLivePoint>`.
- 테스트 `AccountLivePositionTest`: dod AC6 (a)~(e).
- DoD: AC6 · 검증 `./gradlew :domain:test --tests '*AccountLivePositionTest' --offline`

## T5. 조회 adapter (`JdbcAccountLivePositionReader`)

- 파일: `infrastructure/common/.../jdbc/accountpnl/JdbcAccountLivePositionReader.kt`, `CommonJdbcConfiguration` import 한 줄.
- `live()`: `TransactionTemplate(readOnly = true)` 안에서 열린 건 → 최신 HOLDING 관측(+breakdown·레그 LEFT JOIN) → event 목록 → monitor state → latest.
  열린 건이 없으면 같은 트랜잭션에서 최신 FLAT 관측과 마지막 CLOSED 건(`closed_at DESC, id DESC`, 장부 열 → `LedgerEpisode`).
- `series`: 버킷마다 마지막 한 점 —

  ```sql
  SELECT observed_at, net_krw, net_percent, premium_gap_percent_point FROM (
    SELECT o.*, ROW_NUMBER() OVER (
      PARTITION BY FLOOR(TIMESTAMPDIFF(SECOND, ?from, o.observed_at) / ?bucket)
      ORDER BY o.observed_at DESC) AS rn
    FROM account_pnl_observation o
    WHERE o.episode_id = ? AND o.kind = 'HOLDING' AND o.observed_at >= ? AND o.observed_at < ?
  ) t WHERE rn = 1 ORDER BY observed_at
  ```
- 테스트 `JdbcAccountLivePositionReaderIntegrationTest`: dod AC9.
- DoD: AC9 · 검증 `./gradlew :infrastructure:common:integrationTest --tests '*JdbcAccountLivePositionReaderIntegrationTest' --offline`

## T6. Application + API

- 파일(apps/api): `AccountLivePositionCriteria`(`Live(memberId)`, `Series(memberId, from?, to?)`), `AccountLivePositionResult`,
  `AccountLivePositionFacade`(owner 판정 첫 줄 → 입력 검증 → port 한 번), `AccountLivePositionController`(`/api/v1/account-pnl/live`, `/live/series`),
  `AccountLivePositionResponse`. `infrastructure/api` `AccountPnlEndpointNotPublicTest` 두 메서드.
- Facade 테스트 `AccountLivePositionFacadeTest`(unit, fake port): 비 owner 는 port 를 읽지 않고 404, series 기본 범위·교집합·버킷 계산, `to<=from` 400.
- 계약 테스트 `AccountLivePositionAuthContractTest`(AC1), `AccountLivePositionContractTest`(AC10).
- DoD: AC1·AC2·AC10 · 검증 `./gradlew :apps:api:test --tests '*AccountLivePosition*' --offline`, `./gradlew :apps:api:integrationTest --tests '*AccountLivePosition*' --offline`

## T7. 문서

- `http/api/account-pnl.http` 두 요청, `.ai/PROJECT_STATUS.md`(#198 줄·Flyway V34 행), runbook `docs/runbooks/account-pnl-alert.md` V34 배포 순서(API 먼저)·체크리스트, ARCHITECTURE 데이터 흐름 한 줄 — tech-docs 에이전트.
- DoD: AC12
