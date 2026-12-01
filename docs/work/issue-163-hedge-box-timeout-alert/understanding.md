# 개발자 이해문서 — feat: #163 헤지 풀림·60일 보유 기한 알림

- PR/MR: https://github.com/geonyeop123/premium-spread/pull/169 · 이슈 #163 (상위 #156, kimp-box-alarm 2-D)
- 브랜치: feat/issue-163-hedge-box-timeout-alert ← dev
- 작성: 2026-12-02 · 문맥: warm

## 1. TL;DR
- 계좌 모니터(60초 주기)가 **헤지 풀림**을 알린다. 포지션이 열려 있는데 한쪽 레그만 남은 상태가 연속 2회차면 `HEDGE_BROKEN`을 보낸다(Discord PNL·@here). 대표 경우는 Binance 예약 손절로 선물만 닫히고 빗썸 현물이 남은 상황이다.
- 열린 에피소드의 `opened_at`에서 60일이 지나면 **`BOX_TIMEOUT`** 을 에피소드당 한 번 보낸다(PNL·소리). 기한은 `max-hold-days`로 정한다.
- 판정 상태는 `account_pnl_monitor_state`에 V33으로 5열을 추가해 저장한다. 기존 version 조건부 저장과 같은 트랜잭션에서 outbox와 함께 기록되므로 재기동 뒤에도 회차 수와 발송 여부가 이어진다.

## 2. 왜
- 수동 박스 전략에서 가장 큰 위험은 **헤지 없이 남은 빗썸 현물**이다. Binance 예약 손절은 선물만 닫으므로 운영자가 즉시 빗썸을 팔아야 한다.
- 전략에는 60일 보유 기한이 있는데, 지금까지 이를 알려 주는 장치가 없었다.
- 제약
  - 상위 설계 D20: 상태는 DB에 둔다. 재기동 뒤에도 유지되어야 하고, 상태와 outbox는 원자적으로 기록되어야 한다.
  - 수동 모드(Binance leg가 env 값)와 조회 실패 회차는 판정하지 않는다. 기존 강제청산 근접 알림과 같은 규칙이다.
  - Flyway 번호는 V33만 쓴다. 병렬로 진행 중인 #161이 V34를 쓴다.

## 3. 무엇을 바꿨나
| 모듈 | 변경 |
|---|---|
| domain | `PositionGuard.kt`(상태 `PositionGuardState`, 순수 정책 `PositionGuardPolicy`, `OpenEpisodeRef`), `PositionGuardContent.kt`(문구·eventKey), `AccountOpenEpisodeReadPort`, `AccountAlert.HedgeBroken/BoxTimeout`, `AccountAlertState.guard`, `AccountAlertSettings.maxHoldDays`, `AccountAlertPolicy.decide(..., episode)`, `OwnerAlertKind` 행 2개 추가 |
| infrastructure:common | `V33__add_position_guard_state.sql`(5열), `JdbcAccountPnlAlertStore` load/insert/update 5열, `JdbcAccountPositionHistoryStore.findOpenEpisode()` |
| apps:batch | `AccountPnlMonitorJob`(성공·실계정 회차에서 열린 에피소드 조회 → 정책), `AccountPnlMonitorConfiguration`(max-hold-days, 포트 주입, 비활성 WARN), `application.yml`(`owner-alert.market.box.max-hold-days`, routes 2종), 통합 fixture `batch-schema.sql` |
| 문서 | runbook `account-pnl-alert.md`, 문구 정본 `docs/work/alert-message-template/message-spec.md`, `.ai/PROJECT_STATUS.md`(V33), `ARCHITECTURE_DESIGN.md` |

## 4. 설계

한 회차의 순서다. 핵심은 guard 상태가 이력 기록보다 **먼저** 커밋된다는 점이다.

```mermaid
sequenceDiagram
  participant Job as AccountPnlMonitorJob
  participant Port as AccountOpenEpisodeReadPort
  participant Policy as PositionGuardPolicy
  participant Store as JdbcAccountPnlAlertStore
  participant Hist as JdbcAccountPositionHistoryStore
  Job->>Job: 계정 조회 → AccountRound (실패면 null)
  Job->>Port: findOpenEpisode() (성공·실계정 회차만, 실패면 null)
  Port-->>Job: OpenEpisodeRef(id, openedAt) — 직전 회차까지의 기록
  Job->>Policy: decide(guard, round, episode, maxHold)
  Policy-->>Job: next guard + HEDGE_BROKEN/BOX_TIMEOUT
  Job->>Store: save(version, state+guard, outbox rows) — 한 트랜잭션
  Job->>Hist: record(round) — 별도 트랜잭션, 실패해도 회차 성공
```

guard 상태 전이(레그 기준)다.

```mermaid
stateDiagram-v2
  [*] --> 닫힘
  닫힘 --> 미헤지1: 한쪽 레그만
  닫힘 --> 헤지: 양쪽 레그
  미헤지1 --> 미헤지2_발송: 다음 회차도 한쪽만 → HEDGE_BROKEN 1건
  미헤지2_발송 --> 미헤지2_발송: 계속 한쪽만 (추가 0건)
  미헤지1 --> 헤지: 양쪽 회복 (재무장)
  미헤지2_발송 --> 헤지: 양쪽 회복 (재무장)
  헤지 --> 미헤지1: 한쪽 레그만
  미헤지1 --> 닫힘: 레그 없음 (INITIAL + closedObservedAt)
  미헤지2_발송 --> 닫힘
  헤지 --> 닫힘
```

BOX_TIMEOUT은 이 전이와 독립이다. 에피소드가 있고 `observedAt ≥ 기한 시작 + maxHold`이며 아직 보내지 않았으면 1건을 보낸다.

## 5. 주요 결정과 버린 대안
- **상태를 기존 단일 행에 둔다(L1).** 새 테이블을 만들면 상태·outbox 원자성을 위해 version을 두 곳에서 맞춰야 한다. 단일 행에 두면 기존 `save`가 그 문제를 이미 풀고 있다. 청산 근접(V27)과 같은 패턴이다.
- **미헤지는 레그로 센다(L4).** 이력은 상태 저장 뒤에 기록되므로, 포지션이 열린 첫 회차에는 에피소드 id가 아직 없다. id를 기다리면 "2회차 → 1건"이 3회차로 밀린다. id가 null에서 실제 값으로 바뀌는 것은 에피소드 변경으로 보지 않는다. 둘 다 있는데 다르면 닫힘을 놓친 것으로 보고 처음부터 다시 센다.
- **이력 기록이 실패한 뒤 재진입하는 경우를 막는다(L12, codex 스펙 리뷰에서 반영).**
  - 닫힘 회차의 이력 기록이 실패한 직후 다시 진입하면, 이력 store는 새 포지션을 기존 OPEN 건 A의 연속으로 기록한다. 이 경우 A의 `opened_at` 기준으로 60일 알림이 즉시 나가거나, 이미 보낸 A의 eventKey에 막혀 알림이 억제된다.
  - 그래서 guard가 직접 본 닫힘 시각(`closedObservedAt`)을 저장한다. 이보다 먼저 열린 에피소드라면 기한 시작을 그 닫힘 시각으로 잡는다.
  - eventKey는 `account-pnl-box-timeout-{episodeId}-{기한 시작 ms}` 형식이다. 기한 시작이 다르면 키도 달라져 이전 발송 행에 막히지 않는다.
  - 버린 대안: guard와 이력 기록을 한 트랜잭션으로 묶는 방안. #129 D5 계약(이력 실패가 회차 결과를 막지 않음)을 바꾸는 범위 밖 재설계다.
- **새 읽기 포트를 둔다(L5).** 기존 `AccountReferencePositionReadPort`(fun interface)에 메서드를 더하면 그 람다를 쓰는 기존 테스트가 깨진다.
- **바이낸스만 남은 경우 문구를 따로 둔다(L10).** 이슈 문구 "빗썸 현물 즉시 매도 필요"는 빗썸만 남은 경우용이다. 바이낸스만 남았을 때 이 문구를 보내면 반대 행동을 유도하므로 "바이낸스 선물 정리 필요"로 나눴다.
- **position-history가 꺼져도 기동은 실패시키지 않는다(L13).** 이 플래그는 DB 부하 대응용 기존 운영 스위치이고, 꺼진 상태에서도 헤지 판정은 계속 돌아야 한다. 대신 기동할 때 `BOX_TIMEOUT disabled: position history is off`를 WARN으로 남긴다.

## 6. 동작 확인 방법
```bash
./gradlew test architectureTest :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon
```
핵심 테스트:
- `PositionGuardHedgeBrokenTest`, `PositionGuardBoxTimeoutTest`: 회차 경계, 재무장, 60일 −1ms/정각, 오래된 에피소드 보정
- `PositionGuardAlertIntegrationTest`: 실 MySQL에서 재기동(새 Job 인스턴스) 뒤 회차 수 유지, 발송 직후 재기동해도 중복 0건, 닫힘 회차 이력 실패 뒤 재진입. 이 테스트는 L12를 무력화하는 변이로 실패하는 것을 확인했다.
- `JdbcAccountPnlAlertStorePositionGuardIntegrationTest`: version 충돌이면 상태·outbox 둘 다 기록하지 않는다
- `V33PositionGuardStateMigrationIntegrationTest`: 기존 행 기본값, 음수 회차 CHECK 거부

수용기준과 RED/GREEN 증거는 `dod.md`에 있다.

## 7. 후속·리스크·함정
- **채널 전송은 at-least-once다.** 외부 전송이 성공한 뒤 `markSent` 전에 프로세스가 죽으면 stale 복구로 같은 알림이 다시 나갈 수 있다. 이는 기존 owner outbox 계약이고, 이번 변경으로 생긴 회귀가 아니다(codex 집중 리뷰에서 합의). 필요하면 별도 이슈로 다룬다.
- **배포 순서:** Flyway는 api만 실행한다. api(V33)를 batch보다 먼저 배포해야 한다. 이전 binary는 새 열을 명시하지 않으므로 롤백해도 동작한다.
- **`OwnerAlertKind` 충돌:** 병렬 #161도 행을 추가한다. 충돌이 나면 두 행 추가를 모두 남긴다.
- **BOX_TIMEOUT이 나가지 않는 경우:** `account-pnl-monitor.position-history.enabled=false`이거나 수동 모드면 BOX_TIMEOUT이 나가지 않는다(runbook에 기재).
- **재진입 보정의 오차:** L12의 기한 시작은 실제 재진입 시각보다 최대 한 회차(60초) 이르다.
