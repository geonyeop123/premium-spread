# #163 구현 계획 (결정 수준)

설계: `design.md` L1~L13 · 계약: `dod.md`(FROZEN). 순서는 T1 → T2 → T3 → T4 (뒤 태스크가 앞 태스크의 타입을 쓴다).
모든 테스트는 RED 를 먼저 확인하고 `dod.md` 증거 로그에 RED/GREEN 을 append 한다.

## T1 — domain (AC1·AC2·AC7·AC8)

**파일**
- 새 `domain/.../accountpnl/PositionGuard.kt`: `PositionGuardState`, `OpenEpisodeRef`, `PositionGuardDecision`, `PositionGuardPolicy`
- 새 `domain/.../accountpnl/AccountOpenEpisodeReadPort.kt`
- 새 `domain/.../accountpnl/PositionGuardContent.kt` (문구·eventKey)
- 수정 `AccountAlert.kt`(두 하위 타입), `AccountAlertContent.kt`(eventKey·message 분기 위임), `AccountAlertState.kt`(`guard` 필드, `AccountAlertSettings.maxHoldDays`), `AccountAlertPolicy.kt`(`episode` 인자), `owneralert/OwnerAlertRouting.kt`(행 2개 **추가만**)

**공개 시그니처**
- `data class PositionGuardState(val episodeId: Long?, val unhedgedRounds: Int, val hedgeBrokenSent: Boolean, val boxTimeoutSent: Boolean, val closedObservedAt: Instant?)` — `init` 에서 `unhedgedRounds >= 0`. `companion INITIAL`.
- `data class OpenEpisodeRef(val id: Long, val openedAt: Instant)`
- `fun interface AccountOpenEpisodeReadPort { fun findOpenEpisode(): OpenEpisodeRef? }` — KDoc: OPEN 건 하나, 잠금 없음.
- `data class PositionGuardDecision(val next: PositionGuardState, val alerts: List<AccountAlert>)`
- `object PositionGuardPolicy { const val HEDGE_BROKEN_ROUNDS = 2; fun decide(state, round: AccountRound?, episode: OpenEpisodeRef?, maxHold: Duration): PositionGuardDecision }` — 규칙은 design L3·L4·L12 그대로. 알림 순서 HEDGE_BROKEN → BOX_TIMEOUT.
- `AccountAlert.HedgeBroken(legs: PositionLegs, unhedgedRounds: Int, episodeId: Long?, observedAt: Instant)` — kind `HEDGE_BROKEN`. `remaining`(KOREA_ONLY·FOREIGN_ONLY) 파생. toString 에 수량·가격 금지.
- `AccountAlert.BoxTimeout(episodeId: Long, deadlineStart: Instant, maxHold: Duration, observedAt: Instant)` — kind `BOX_TIMEOUT`. `heldDays = Duration.between(deadlineStart, observedAt).toDays()`.
- `OwnerAlertKind.HEDGE_BROKEN(email=false, PNL·HERE)`, `BOX_TIMEOUT(email=false, PNL·SOUND)`
- `AccountAlertSettings.maxHoldDays: Duration = Duration.ofDays(60)` (양수 require)
- `AccountAlertState.guard: PositionGuardState = PositionGuardState.INITIAL` (마지막 인자, 기본값으로 기존 생성자 호환)
- `AccountAlertPolicy.decide(..., gap: ReferenceGap? = null, episode: OpenEpisodeRef? = null)` — guard 를 청산 근접 뒤에 붙인다.

**문구** (design L10, 형식은 `LiquidationProximityContent` 와 같은 Frame/rows 방식)
- HEDGE_BROKEN: 제목 `🚨 헤지 풀림 · 빗썸 현물 즉시 매도 필요`(빗썸만) / `🚨 헤지 풀림 · 바이낸스 선물 정리 필요`(바이낸스만), 메일 제목은 `[실계정] ` 접두. 칸: 빗썸 현물 · 바이낸스 선물 · 연속 회차. color `0xE74C3C`.
- BOX_TIMEOUT: 제목 `⏰ 보유 {maxHold일}일 경과 · 정리 검토`. 칸: 진입 시각(기한 시작, zone) · 보유 일수 · 보유 기한. color `0xE67E22`.
- eventKey: `account-pnl-hedge-broken-{observedAt ms}`, `account-pnl-box-timeout-{episodeId}-{deadlineStart ms}`.

**테스트**
- `PositionGuardHedgeBrokenTest` — AC1 전 항목 (1/2/3회차, 재무장, 닫힘 INITIAL+closedObservedAt, null·MANUAL_ENV 불변, 롱=flat, null→id 회차 유지, id 변경 리셋)
- `PositionGuardBoxTimeoutTest` — AC2 (경계 −1ms/정각, 같은 에피소드 0건, 새 id 재판정, episode null 불변, 오래된 에피소드 → 기한 시작 = closedObservedAt)
- `owneralert/PositionGuardRoutingTest` — AC7 (`fromKey` 로 조회해 RED 가 assertion 실패가 되게)
- `PositionGuardContentTest` — AC8

**검증**: `./gradlew :domain:test --offline`

## T2 — infrastructure:common (AC4·AC5·AC6)

**파일**
- 새 `infrastructure/common/src/main/resources/db/migration/V33__add_position_guard_state.sql` — design L1 5열, `CHECK (unhedged_rounds >= 0)`
- 수정 `JdbcAccountPnlAlertStore.kt` — load SELECT·insert·update·`accountArguments`·`toAccountState` 에 5열
- 수정 `JdbcAccountPositionHistoryStore.kt` — `AccountOpenEpisodeReadPort` 구현(`SELECT id, opened_at FROM account_position_episode WHERE status='OPEN'`, 잠금·트랜잭션 없음)

**테스트**
- `migration/V33PositionGuardStateMigrationIntegrationTest` — 기존 V2x 마이그레이션 테스트 패턴(V32 까지 적용 → 행 삽입 → V33)
- `persistence/jdbc/accountpnl/JdbcAccountPnlAlertStorePositionGuardIntegrationTest` — 5필드 왕복, version 충돌 시 상태 열·outbox 행 수 불변
- `persistence/jdbc/accountpnl/JdbcAccountOpenEpisodeReadIntegrationTest`

**검증**: `./gradlew :infrastructure:common:integrationTest :infrastructure:common:verifyMigrations --offline`

## T3 — apps:batch (AC3·AC9·AC10)

**파일**
- 수정 `AccountPnlMonitorJob.kt` — 생성자 끝에 `openEpisodes: AccountOpenEpisodeReadPort? = null`. 성공 회차(`observed.round != null`)에서만 읽고, 예외는 `readBootstrap` 과 같은 처리(취소면 interrupt, 아니면 WARN 후 null). `AccountAlertPolicy.decide(..., episode = …)`.
- 수정 `config/AccountPnlMonitorConfiguration.kt` — `accountAlertSettings` 에 `@Value("\${owner-alert.market.box.max-hold-days:60}") maxHoldDays: Long`(0 이하면 `AccountAlertSettings` require 로 기동 실패), Job 에 `openEpisodes = if (positionHistoryEnabled) … else null`, 비활성이면 WARN `BOX_TIMEOUT disabled: position history is off`.
- 수정 `application.yml` — `owner-alert.market.box.max-hold-days: ${OWNER_ALERT_BOX_MAX_HOLD_DAYS:60}`, routes `hedge-broken`·`box-timeout` 3줄씩
- 수정 `src/integrationTest/resources/batch-schema.sql` — V33 열을 fixture 에도 (`AccountPnlFixtureSchemaIntegrationTest` 가 대조)

**테스트**
- `application/job/accountpnl/AccountPnlMonitorJobPositionGuardTest` — AC9 (fake store·fake port)
- `config/AccountPnlMonitorPositionGuardWiringTest` — AC10 (`AccountPnlMonitorReferenceStepWiringTest` 패턴)
- `integrationTest/.../application/job/PositionGuardAlertIntegrationTest` — AC3 (`OwnerAccountAlertIntegrationTest` 패턴, 실 `JdbcAccountPositionHistoryStore` 주입, (d) 는 한 회차만 예외를 던지는 이력 store 래퍼)

**검증**: `./gradlew :apps:batch:test :apps:batch:integrationTest --offline`

## T4 — 문서

- runbook `docs/runbooks/account-pnl-alert.md`: 종류 목록·기본 경로 표·routes env·`OWNER_ALERT_BOX_MAX_HOLD_DAYS`·L13 제약·배포 체크(V33)·롤백
- 문구 정본 `docs/work/alert-message-template/message-spec.md`: "헤지 풀림 알림"·"보유 기한 알림" 절
- `.ai/PROJECT_STATUS.md` Flyway 표 V33, `.ai/architecture/ARCHITECTURE_DESIGN.md` 계좌 알림 단락

**검증**: `bash docs/check-documentation.sh`

## 최종 게이트

`./gradlew test architectureTest :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon`
