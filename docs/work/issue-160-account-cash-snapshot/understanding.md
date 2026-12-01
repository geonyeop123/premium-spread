# 개발자 이해문서 — feat: 계좌 최신 상태에 보유 현금·빗썸 USDT 가격 기록 (#160)

- PR/MR: (생성 전)
- 브랜치: feat/issue-160-account-cash-snapshot ← dev
- 작성: 2026-12-01 · 문맥: warm

## 1. TL;DR
- 계좌 PnL 모니터가 최신 read model `account_pnl_latest`에 빗썸 원화 잔고·Binance 사용 가능 USDT·빗썸 USDT/KRW 가격을 회차마다 기록한다. 포지션이 없어도 기록하고, 세 값은 모두 nullable이다.
- V31 migration으로 nullable 열 3개를 추가한다. upsert는 `calculated_at`이 같거나 더 늦을 때만 갱신하는 단조 갱신으로 바꿨다.
- 아직 이 값을 읽는 곳은 없다. 후속 2-B(박스 진입 알림)가 진입 가능 금액과 이동 금액을 계산할 때 쓴다.

## 2. 왜
- 상위 #156 설계(`kimp-box-alarm` D18)에서 박스 진입 알림에 "지금 진입 가능한 금액과 옮겨야 할 금액"을 넣기로 했다. 그러려면 알림을 보내는 시장 Job이 최신 보유 현금과 환전 가격을 읽을 수 있어야 한다.
- 잔고는 이미 계좌 모니터가 매 회차 읽는다(빗썸 `/v1/accounts`, Binance `/fapi/v3/account`, 빗썸 USDT 시세). 하지만 수익 알림에만 쓰이고 저장되지 않았다. 최신 read model도 포지션이 없는 회차에는 관측 시각만 남겼다.
- 제약
  - 금액은 실계정 값이라 `toString`·로그에 넣지 않는다.
  - 수동 모드(MANUAL_ENV)에서는 Binance 잔고를 쓰지 않는다.
  - Flyway 번호는 병렬 작업 사이 예약값 V31을 쓴다.

## 3. 무엇을 바꿨나

| 모듈 | 파일 | 변경 |
|---|---|---|
| domain | `accountpnl/AccountCash.kt` (신규) | 세 값 묶음. `of(korea, foreign)`가 스냅샷에서 값을 뽑는다(MANUAL_ENV면 Binance null). `toString`은 `"AccountCash"` |
| domain | `accountpnl/AccountPnlLatest.kt` | `cash: AccountCash = NONE` 추가. `computed(pnl)`는 포지션 스냅샷에서 cash를 만든다. `noPosition(at, cash)`. 포트 KDoc에 단조 갱신 계약 |
| infrastructure:common | `db/migration/V31__add_account_pnl_latest_cash.sql` | nullable 열 3개 (`DECIMAL(24,8)`/`(30,8)`/`(20,8)`) |
| infrastructure:common | `persistence/jdbc/accountpnl/JdbcAccountPnlLatestStore.kt` | 세 열 저장·조회. `IF(VALUES(calculated_at) >= calculated_at, …)` 조건부 upsert |
| apps:batch | `application/job/accountpnl/AccountPnlMonitorJob.kt` | NoPosition 회차에 `AccountCash.of(...)`를 싣는다. `recordLatest`는 인터럽트 상태면 기록하지 않는다 |
| apps:batch (test fixture) | `src/integrationTest/resources/batch-schema.sql` | 같은 세 열 (batch는 Flyway를 실행하지 않음) |
| docs | `.ai/PROJECT_STATUS.md`, `docs/runbooks/account-pnl-alert.md` | V31 배포 순서(API 먼저), 되돌리기 주의, 미래 시각 행 복구 절차 |

테스트로는 `AccountCashTest`(신규), `AccountPnlLatestTest`, `JdbcAccountPnlLatestStoreIntegrationTest`, `V31AccountPnlLatestCashMigrationIntegrationTest`(신규), `AccountPnlMonitorLatestRecordTest`를 추가·수정했다.

## 4. 설계

```mermaid
sequenceDiagram
    participant Job as AccountPnlMonitorJob
    participant K as Bithumb adapter
    participant F as Binance adapter
    participant S as AccountPnlMonitorStore
    participant L as JdbcAccountPnlLatestStore
    Job->>K: read() (krwBalance, usdtLastPriceKrw — 실패 값은 null)
    Job->>F: read() (balance — 실패 시 null, positionSource)
    Note over Job: NoPosition → AccountCash.of(korea, foreign)<br/>Computed → computed(pnl) 가 같은 스냅샷에서 cash 생성
    Job->>S: save(version, state, rows)
    alt save 성공 && 인터럽트 아님
        Job->>L: record(AccountPnlLatest + cash)
        Note over L: calculated_at 이 같거나 늦을 때만<br/>모든 열 갱신 (이른 기록은 무시)
    else 저장 실패/버전 충돌/인터럽트
        Note over Job: 기록 안 함
    end
```

## 5. 주요 결정과 버린 대안

| 결정 | 이유 | 버린 대안 / trade-off |
|---|---|---|
| 세 값을 `AccountCash` 값 객체로 묶음 | `AccountPnlLatest`의 기존 불변식(position ↔ net 값)과 섞지 않는다. 수동 모드 규칙을 한 곳에 둔다 | `AccountPnlLatest`에 필드 3개를 바로 추가 — 불변식과 팩토리가 복잡해진다 |
| 관측 시각은 기존 `calculated_at`을 그대로 씀 | 잔고는 같은 회차 안에서 읽힌다. 차이의 상한은 실행 timeout(기본 40s)이고, 인터럽트 가드가 timeout을 넘긴 회차의 기록을 막는다 | 값마다 관측 시각 열을 두기 — codex 스펙 리뷰가 고수했지만, 소비 측 판정만 복잡해져 채택하지 않았다. **2-B 인계 계약: 잔고 '오래됨' 기준은 40s보다 커야 한다** |
| 조건부(단조) upsert | 잠금을 잃은 늦은 회차가 저장 뒤 기록하면, 더 새 값이 이전 값(또는 null)으로 덮인다. 2-B가 그 값을 최신 현금으로 읽게 된다 | last write wins 유지 — 경합 시 오래된 잔고가 남는다. 이 변경은 기존 순수익 값에도 적용되며, 계약 승인 때 사용자가 확인했다 |
| `VALUES(col)` 형식 (행 별칭 `AS new` 아님) | 별칭은 MySQL 8.0.19 이상에서만 동작한다. 저장소의 다른 upsert도 `VALUES()` 형식이다 | 별칭 — 낮은 패치 버전에서 문법 오류가 warn으로 흡수되어 기록이 조용히 멈춘다(codex 코드 리뷰 지적) |
| 조회에 실패한 값은 이전 값을 남기지 않고 null로 덮음 | 이전 잔고에 새 시각이 붙으면 신선한 값으로 오판한다 | 이전 값 유지 — "최신"이라는 의미가 깨진다 |
| Computed 회차의 cash는 `computed(pnl)` 하나로 만든다 | 출처가 둘이면 언젠가 갈린다(최종 리뷰 지적) | `Observed.cash`도 함께 실음 — 쓰이지 않는 중복 |

## 6. 동작 확인 방법

```bash
# 수용기준별
./gradlew :domain:test --tests io.premiumspread.domain.accountpnl.AccountCashTest --offline            # AC3·AC4·AC6
./gradlew :apps:batch:test --tests io.premiumspread.application.job.accountpnl.AccountPnlMonitorLatestRecordTest --offline  # AC1·AC2·AC8
./gradlew :infrastructure:common:integrationTest --tests '*JdbcAccountPnlLatestStoreIntegrationTest' --tests '*V31AccountPnlLatestCashMigrationIntegrationTest' --offline  # AC5·AC7, V31 경로

# 회귀 전체 (Docker 필요)
./gradlew test architectureTest :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon
```

f576d49에서 회귀 전체가 `BUILD SUCCESSFUL`이었다(domain 714, common unit 61 / integration 171, batch unit 426 / integration 126, 실패 0). 완료 기준과 증거는 `dod.md`에 있다(VERIFIED). ktlint·detekt는 로컬 도구 bootstrap이 CI 전용이라 CI 결과로 확인한다.

## 7. 후속·리스크·함정
- **머지 순서:** dev의 migration은 V28까지다. #158(!164)이 V30을 쓰므로 반드시 #158 → #160 순서로 머지하고, #160은 머지 전에 rebase한다. V31이 먼저 운영에 적용되면 Flyway(`outOfOrder=false`)가 뒤에 오는 V30을 거부한다.
  - rebase할 때 할 일: `V31AccountPnlLatestCashMigrationIntegrationTest`의 기준 버전을 28에서 30으로 올리고, `.ai/PROJECT_STATUS.md`의 "Flyway V1~V28" 표기를 갱신한다.
  - V29의 소유자는 이 작업에서 확인하지 못했다.
- **배포 순서:** API(Flyway)를 먼저 배포한다. batch가 먼저 뜨면 새 SELECT가 없는 열을 조회해 실패하고 일일 요약이 쉰다.
- **되돌리기:** V31 적용 뒤 batch만 구 버전으로 돌리면, 구 SQL이 현금 열을 남긴 채 `calculated_at`만 갱신한다. 그래서 오래된 현금 값에 새 시각이 붙는다. 2-B가 출시된 뒤라면 주의해야 한다(runbook에 적었다).
- **미래 시각 행:** 시계 오류 등으로 `calculated_at`이 미래인 행이 생기면 그 시각까지 기록이 무시된다. 복구하려면 `DELETE FROM account_pnl_latest WHERE id = 1`을 실행한다(runbook).
- **후속:** 2-B가 이 값을 읽어 박스 진입 알림에 잔고·이동 방향·금액을 표시한다. 잔고 '오래됨' 기준은 실행 timeout보다 커야 한다.
