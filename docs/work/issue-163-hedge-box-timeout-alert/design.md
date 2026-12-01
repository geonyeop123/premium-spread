# #163 헤지 풀림·60일 보유 기한 알림 — 설계 (2-D)

- 상위 설계 정본: `kimp-box-alarm/design.md` (브랜치 `docs/kimp-box-range-analysis`) D12·D14·D15·D17·D20. 이 문서는 그 결정을 코드에 놓는 **국소 결정**만 적는다.
- 트랙: L (domain·infrastructure:common·apps:batch 3모듈)
- 착수 시 S13·S14 재확인: 그대로다 — `PositionEpisodePolicy.kt:16-17` 열림/hedged 분리 계산, `AccountPositionHistoryStore` 는 `record` 만, `account_position_episode.opened_at` 존재(V24).

## 관찰 사실 (구현 위치 근거)

| # | 사실 | 근거 |
|---|---|---|
| F1 | 계좌 알림 상태는 `account_pnl_monitor_state` 단일 행이고, `save(expectedVersion, state, rows)` 가 상태 UPDATE(version 조건) → outbox INSERT 를 한 트랜잭션으로 한다. version 불일치면 둘 다 안 쓴다 | `JdbcAccountPnlAlertStore.kt:88-100` |
| F2 | 청산 근접(#141)이 같은 패턴으로 상태를 이 행의 nullable 열(V27)에 두고 `AccountAlertState` 필드로 다룬다 | `V27__add_liquidation_proximity_state.sql`, `AccountAlertState.kt` |
| F3 | 포지션 이력(에피소드)은 상태 저장 **뒤** 별도 트랜잭션으로 기록된다. 그래서 회차 판정 시점에 읽는 열린 에피소드는 직전 회차까지의 기록이다 | `AccountPnlMonitorJob.kt` `monitor()` — `save` 뒤 `recordHistory` |
| F4 | 실패 회차는 `round == null`, 수동 모드는 `round.source == MANUAL_ENV` | `AccountAlertState.kt` `AccountRound`, `LiquidationProximityPolicy.decide` |
| F5 | 마지막 Flyway 는 V32. 이번 예약 번호 V33 | migration 디렉터리, 병렬 실행 정보 |
| F6 | batch 통합 테스트는 Flyway 가 아니라 `batch-schema.sql` fixture 를 쓴다 | `apps/batch/src/integrationTest/resources/batch-schema.sql` |

## 결정

| ID | 결정 | 근거 |
|---|---|---|
| L1 | 상태는 새 테이블이 아니라 `account_pnl_monitor_state` 에 V33 으로 5열을 더한다: `guard_episode_id BIGINT NULL`, `unhedged_rounds INT NOT NULL DEFAULT 0`(CHECK ≥ 0), `hedge_broken_sent BOOLEAN NOT NULL DEFAULT FALSE`, `box_timeout_sent BOOLEAN NOT NULL DEFAULT FALSE`, `guard_closed_observed_at DATETIME(6) NULL`(L12). 기존 행은 기본값으로 채워진다(변환 없음) | D20 "기존 계좌 알림과 같은 version 조건부 한 트랜잭션" — F1 의 행에 두면 기존 `save` 가 그대로 원자성을 준다. 별도 테이블이면 version 을 두 곳에서 맞춰야 한다 |
| L2 | 도메인 상태 `PositionGuardState(episodeId: Long?, unhedgedRounds: Int, hedgeBrokenSent: Boolean, boxTimeoutSent: Boolean, closedObservedAt: Instant?)` 를 `AccountAlertState.guard`(기본 INITIAL)로 둔다 | F2 와 같은 모양 |
| L3 | 정책 `PositionGuardPolicy.decide(state, round, episode: OpenEpisodeRef?, maxHold: Duration)` — 순수 함수. ① `round == null` 또는 `MANUAL_ENV` → 상태 그대로·알림 없음. ② 정규화 leg(`PositionEpisodePolicy.normalize`)가 닫힘이면 INITIAL 에 `closedObservedAt = observedAt` 만 남긴다. ③ `episode` 와 `state.episodeId` 가 둘 다 있고 다르면 INITIAL 에서 다시 시작(놓친 닫힘). ④ hedged 면 회차 0·HEDGE_BROKEN 재무장. ⑤ 미헤지면 회차+1, 2 이상이고 미발송이면 HEDGE_BROKEN 1건. ⑥ `episode != null`·미발송·`observedAt ≥ 기한 시작(L12) + maxHold` 면 BOX_TIMEOUT 1건. episodeId 는 `episode?.id ?: state.episodeId` | D14·D15. 열림/hedged 판정은 S13 과 같은 식을 쓴다 |
| L4 | 미헤지 회차는 leg 로 센다 — 에피소드 기록을 기다리지 않는다. F3 때문에 포지션이 열린 첫 회차엔 `episode` 가 null 이고, 다음 회차에 id 가 생기는 null→id 는 에피소드 변경으로 보지 않는다 | 첫 회차를 잃으면 "2회차 → 1건" 이 3회차로 밀린다 |
| L5 | 읽기 포트 `AccountOpenEpisodeReadPort.findOpenEpisode(): OpenEpisodeRef?`(id, openedAt) 를 새 fun interface 로 두고 `JdbcAccountPositionHistoryStore` 가 구현한다(`status='OPEN'` 단일 SELECT, 잠금 없음) | S14. 기존 `AccountReferencePositionReadPort` 에 메서드를 더하면 그 fun interface 람다를 쓰는 기존 테스트가 깨진다 |
| L6 | 읽기 실패(예외)는 `episode = null` 로 넘긴다 — 그 회차는 BOX_TIMEOUT 판정만 빠지고 HEDGE_BROKEN 은 판정한다. 취소 예외는 interrupt 로 되돌린다(기존 `readBootstrap` 과 같은 처리). `position-history.enabled=false` 면 포트가 null 이라 BOX_TIMEOUT 이 나가지 않는다 — runbook 에 적는다 | 기존 강제청산 규칙(판정 못 하는 것만 보류) |
| L7 | 기한은 `owner-alert.market.box.max-hold-days`(env `OWNER_ALERT_BOX_MAX_HOLD_DAYS`, 기본 60, 0 이하면 기동 실패)를 `AccountAlertSettings.maxHoldDays: Duration` 로 받는다 | D17 키 이름 |
| L8 | 새 종류 `HEDGE_BROKEN(email=false, PNL·HERE)`, `BOX_TIMEOUT(email=false, PNL·SOUND)` 행만 `OwnerAlertKind` 에 **추가**한다. routes yml 3줄씩과 runbook 종류 목록도 더한다 | D12. 병렬 #161 과 겹쳐도 행 추가만 남긴다 |
| L9 | eventKey: HEDGE_BROKEN `account-pnl-hedge-broken-{observedAt ms}`(같은 에피소드에서 재무장 뒤 다시 나갈 수 있어 시각 기반), BOX_TIMEOUT `account-pnl-box-timeout-{episodeId}-{기한 시작 ms}`(에피소드·기한 시작당 한 번 — L12 의 오래된 에피소드 재사용에서 이전 발송 행에 막히지 않게). 중복 방지의 주체는 상태(L1)이고 eventKey UNIQUE 는 2차 방어다 | 기존 eventKey 형식 |
| L10 | 문구. HEDGE_BROKEN 제목은 남은 레그로 정한다: 빗썸만 남음 → `헤지 풀림 · 빗썸 현물 즉시 매도 필요`(이슈 문구), 바이낸스만 남음 → `헤지 풀림 · 바이낸스 선물 정리 필요`. 칸: 빗썸 현물(수량·평단 또는 없음)·바이낸스 선물(숏 수량·진입가 또는 없음)·연속 회차. BOX_TIMEOUT 제목 `보유 60일 경과 · 정리 검토`(일수는 설정값), 칸: 진입 시각·보유 일수·보유 기한. 정본 `docs/work/alert-message-template/message-spec.md` 에 두 절을 더한다 | 이슈 "문구 정본". 바이낸스만 남는 경우에 "빗썸 매도" 를 보내면 반대 행동을 유도한다 |
| L12 | **이력 기록 실패 뒤 재진입 방어**(codex 스펙 리뷰 ISSUE-1). guard 상태는 이력보다 먼저 커밋되므로, 닫힘 회차의 이력 기록이 실패하고 다음 성공 회차에 재진입하면 이력 store 는 새 포지션을 기존 OPEN 건 A 의 연속으로 기록한다. 그래서 guard 가 직접 본 닫힘 시각 `closedObservedAt` 을 저장하고, 기한 시작 = `episode.openedAt > closedObservedAt` 이면(또는 `closedObservedAt == null` — 배포 직후 이미 보유) `episode.openedAt`, 아니면(그 에피소드는 guard 가 닫힘을 본 뒤에도 OPEN 인 오래된 건) `closedObservedAt` 이다. 재진입 시각은 (closedObservedAt, 첫 열림 관측] 안이라 최대 한 회차 이르다. 이 경우 episodeId 는 A 를 그대로 쓰되 eventKey 의 기한 시작이 달라 A 의 이전 발송 행과 겹치지 않는다 | 이력 store 를 같은 트랜잭션으로 묶는 재설계는 #129 D5(이력 실패가 회차 결과·전달을 막지 않음) 계약을 깨는 범위 밖 변경 |
| L13 | `position-history.enabled=false` 면 열린 에피소드 포트를 주입하지 않아 BOX_TIMEOUT 이 나가지 않는다. 이때 기동 시 WARN 한 줄(`BOX_TIMEOUT disabled: position history is off`)을 남기고 runbook 에 적는다(codex 스펙 리뷰 ISSUE-2). 기동 실패로 만들지 않는 이유: 이력 기록 끄기는 DB 부하 대응용 기존 운영 스위치이고 헤지 풀림 판정은 그대로 동작해야 한다 | 기존 스위치 의미 유지 |
| L11 | `AccountAlertPolicy.decide` 에 `episode: OpenEpisodeRef? = null` 인자를 더하고 알림 순서 맨 끝(청산 근접 뒤)에 붙인다. Job 은 성공 회차에서만 포트를 읽는다 | 기존 조합 지점 하나 |

## 리뷰 이력

| 차수 | 지적 | 판정 | 반영 |
|---|---|---|---|
| codex 스펙 1차 ISSUE-1 (high) | 상태 저장 뒤 이력 기록 실패 → 재진입이 이전 에피소드의 opened_at·발송 억제를 상속 | REBUT(이력 store 가 정본) → codex MAINTAINED → **Claude 판정 ACCEPT**: 실제 보유 기간 보장이 깨지는 것이 맞다 | L12(닫힘 관측 시각으로 기한 시작 보정·eventKey 에 기한 시작 포함), AC2·AC3 시나리오 추가 |
| codex 스펙 1차 ISSUE-2 (medium) | position-history 비활성이 BOX_TIMEOUT 을 조용히 끈다 | ACCEPT(부분) — 기동 실패 대신 가시화 | L13, AC10 |

## 기각한 대안

| 대안 | 기각 사유 |
|---|---|
| 별도 `account_position_guard_state` 테이블 + 자체 version | 상태·outbox 원자성을 위해 두 version 을 한 트랜잭션에서 맞춰야 한다. 단일 행 패턴(F1·F2)이 이미 이 문제를 푼다 |
| 미헤지 판정을 에피소드 이벤트의 `hedged` 열로 | 이벤트는 leg 가 바뀔 때만 생긴다 — "연속 회차" 를 셀 수 없다 |
| 에피소드 id 가 생긴 다음부터 회차를 셈 | L4 — 첫 회차를 잃는다 |
| guard 와 이력 기록을 한 트랜잭션으로 | L12 — #129 D5 계약 변경. 닫힘 관측 시각 한 열로 같은 위험을 막는다 |

## 테스트 전략

- 도메인 `PositionGuardPolicyTest`: 1회차 0건·2회차 1건·3회차 이상 0건, hedged 회복 후 다시 깨지면 1건, 닫히면 INITIAL, 수동·실패 회차는 상태 동일, 에피소드 id 변경 → 리셋, null→id 는 회차 유지, 바이낸스 롱은 flat 취급. 기한: openedAt+60일 1ms 전 0건·정각 1건·같은 에피소드 0건·새 에피소드에서 다시 1건, episode null 이면 판정 없음, 닫힘 관측 뒤 openedAt 이 그보다 이른 에피소드가 오면 기한 시작이 닫힘 관측 시각.
- 도메인 문구 `PositionGuardContentTest`: 남은 레그별 제목, eventKey 형식, 보유 일수.
- 라우팅 `OwnerAlertRoutingTest`: 두 종류의 기본 경로.
- infra 통합: V33 migration(기본값 채움·CHECK 거부), store 상태 왕복·version 충돌 시 상태와 outbox 모두 미기록, 열린 에피소드 읽기.
- batch 통합 `PositionGuardAlertIntegrationTest`(실 MySQL·실 store·실 이력 store): 미헤지 1회차 뒤 새 Job 인스턴스 → 다음 회차 1건, 발송 직후 새 Job → 추가 0건, 기한 경과 1건, 닫힘 회차 이력 기록 실패 → 재진입 회차에 BOX_TIMEOUT 0건.
- batch 단위: 포트 읽기 실패 시 HEDGE_BROKEN 은 판정·BOX_TIMEOUT 은 빠짐.
