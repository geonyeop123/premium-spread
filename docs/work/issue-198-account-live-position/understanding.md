# 개발자 이해문서 — feat: 실계정 열린 포지션 실시간 조회 API와 거래소별 손익·비용 분해 저장

- PR: (생성 전)
- 브랜치: feat/issue-198-account-live-position ← dev
- 작성: 2026-12-15 · 문맥: warm

## 1. TL;DR

- batch PnL 모니터가 HOLDING 관측을 남길 때, 거래소별 손익과 비용 분해를 새 테이블 `account_pnl_observation_breakdown`(V34)에 같은 트랜잭션으로 함께 저장한다.
- api에 owner 전용 조회 두 개를 추가했다. `GET /api/v1/account-pnl/live`는 보유 중 상세 또는 보유 없음 요약을, `GET /api/v1/account-pnl/live/series?from&to`는 열린 건의 순손익·김프 차이 시계열(최대 1440점)을 준다.
- 화면(#201)에 필요한 값을 이 응답 하나로 받을 수 있다. 빗썸·바이낸스·비용 세 막대의 합은 표시 순손익과 원 단위까지 같다.

## 2. 왜

- **배경:** 웹 화면 재구성(#196)에서 대시보드에 "지금 열린 실계정 포지션"을 보여 주기로 했다. 표시할 값은 거래소별 손익, 비용, 강제청산 진행률, 헤지 상태, 김프 차이, 현금, 사건, 시계열이다.
- **문제:** 지금까지 DB에 남는 것은 관측 한 줄의 순손익(`net_krw`)과 김프뿐이었다. 순손익을 거래소별로 쪼갠 값(빗썸 손익, 바이낸스 손익 USDT, 진입·정리 수수료, 펀딩)은 계산 중에만 있고 저장되지 않았다. 그래서 화면이 "왜 이 순손익인가"를 보여 줄 수 없었다.
- **목표:** 회차가 계산한 분해 값을 그대로 남기고, 한 번의 조회로 화면 값 전체를 일관된 시점의 스냅샷으로 준다.
- **제약:**
  - 기존 알림 판정·문구·장부(`/episodes`·`/summary`)는 바꾸지 않는다.
  - 새 에러 코드를 만들지 않는다. `ACCOUNT_PNL_NOT_FOUND`(404)와 `INVALID_ARGUMENT`(400)를 재사용한다.
  - migration은 append-only다.
  - #197·#199·#200이 병렬로 진행 중이라 공용 파일은 최소로만 고친다.

## 3. 무엇을 바꿨나

| 계층 | 파일 | 내용 |
|---|---|---|
| migration | `V34__create_account_pnl_observation_breakdown.sql` | PK `(episode_id, observed_at)`, 관측 FK, 수량 > 0 CHECK. 수수료·펀딩은 미확보면 NULL |
| domain | `PositionObservationBreakdown` | `AccountNetPnl` → 분해 값. `AccountPnlBreakdown.of`와 같은 공식 |
| domain | `AccountLivePosition` | 스냅샷 → 화면 모델 순수 계산. 세 막대, 비용 상세, 진행률, 다음 알림 단계, 헤지 상태, stale |
| domain | `AccountLiveSeriesWindow` | 시계열 창 = 요청 범위 ∩ `[opened_at, now)`. 버킷 = max(60초, ceil(길이/1440)) |
| domain | `AccountLivePositionReadPort`, `AccountLiveSnapshot`, `AccountLivePoint` | 읽기 port와 원재료 |
| infra | `JdbcAccountPositionHistoryStore` | HOLDING 관측 INSERT 직후 breakdown INSERT(같은 트랜잭션, 재호출 멱등) |
| infra | `JdbcAccountObservationRetentionStore` | 보존 삭제가 breakdown → 관측 순으로 지운다(FK) |
| infra | `JdbcAccountLivePositionReader` | 읽기 전용 REPEATABLE READ 트랜잭션 하나로 조합. 시계열은 윈도 함수 SQL |
| infra | `JdbcAccountPnlLedgerReader` | 장부 열·매핑을 `internal`로 꺼내 위 reader와 공유(동작 변경 없음) |
| api | `AccountLivePositionFacade`·`Controller`·`Criteria`·`Result`·`Response` | owner 판정 먼저 → 범위 검증 → port. Domain → Result 변환은 Facade 파일 안의 private 함수 |
| 문서 | http 샘플, PROJECT_STATUS, runbook V34 절, ARCHITECTURE | |

## 4. 설계

```mermaid
flowchart LR
  subgraph batch[batch: AccountPnlMonitorJob 60초 회차]
    A[AccountNetPnl 계산] --> B[JdbcAccountPositionHistoryStore.record]
  end
  B -->|한 트랜잭션| O[(account_pnl_observation)]
  B --> BD[(account_pnl_observation_breakdown V34)]
  B --> L[(account_foreign_leg_observation)]
  B --> E[(account_position_event / episode)]
  subgraph api[api]
    C[AccountLivePositionController] --> F[AccountLivePositionFacade]
    F -->|owner 판정| P[AccountPnlOwnerPolicy]
    F --> R[JdbcAccountLivePositionReader<br/>읽기 전용 REPEATABLE READ]
    F --> D[AccountLivePosition.of 순수 계산]
  end
  R --> O & BD & L & E
  R --> M[(account_pnl_monitor_state)]
  R --> LT[(account_pnl_latest)]
```

```mermaid
sequenceDiagram
  participant W as web(#201)
  participant F as Facade
  participant R as Reader
  W->>F: GET /live
  F->>F: owner 아님 → 404 (port 안 읽음)
  F->>R: live()
  R->>R: BEGIN READ ONLY (REPEATABLE READ)
  R->>R: 열린 건 → 최신 HOLDING + breakdown/leg LEFT JOIN → 사건 → monitor state → latest
  Note over R: 열린 건 없으면 최신 FLAT 관측 + 마지막 CLOSED 건(closed_at DESC, id DESC)
  R-->>F: AccountLiveSnapshot
  F->>F: AccountLivePosition.of(snapshot, clock.now)
  F-->>W: 200 Live
```

## 5. 주요 결정과 버린 대안

- **비용 막대 = 잔차.** `costKrw = netKrw − round0(koreaPnl) − round0(foreignPnlUsdt × fx)`로 둔다. 세 막대 합이 표시 순손익(`net_krw`, 정수)과 항상 같다.
  - 버린 대안: 비용 항목을 각각 반올림해서 더하는 방식. 몇 원씩 어긋난다. 비용 상세(`costs.*`)는 항목별 반올림이라 합이 `costKrw`와 몇 원 다를 수 있고, 이것은 의도된 동작이다.
- **분해 값은 DECIMAL로 저장한다.** 금액 (24,4), USDT·가격 (30,8). V28 레그 관측 선례를 따른 것이다.
  - Codex 스펙 리뷰는 원문 VARCHAR를 권했다. 순손익의 정본은 `net_krw`이고 막대는 잔차라 표시 합계가 바뀌지 않아 DECIMAL을 유지했다. 대신 HALF_UP round-trip 테스트를 넣었다.
- **breakdown INSERT 실패 = 회차 롤백.** 레그 행과 같은 계약이다.
  - 버린 대안: breakdown만 실패를 삼키고 관측은 남기기. 레그 계약과 어긋난다. 대신 runbook에 "API(Flyway) 먼저 배포"를 적었다(V31·V33 선례).
- **시계열은 별도 endpoint(`/live/series`)로 둔다.** `/live`는 60초 폴링 대상이라 가볍게 유지하려는 것이다. 사용자가 계약 승인 때 고른 안이다.
- **FLAT 마지막 정리 건도 같은 읽기 트랜잭션에서 읽는다.** Codex 스펙 리뷰 지적을 반영했다.
- **강제청산 "다음 알림 단계".** 저장된 `liquidation_level`은 건별 상태가 아니라 `(side, entry_price, level)`이다. 그래서 숏이고 진입가가 표시 포지션과 같을 때만 그 level을 쓰고, 다르면 0으로 본다.
  - 진입가는 거래소 원문인 마지막 사건 값과 먼저 대조하고, 사건이 없으면 분해 행 값과 scale 8로 맞춰 대조한다(Codex 코드 리뷰 high, Claude 리뷰).
- **Domain → Result 변환은 Facade 파일의 private 함수에 둔다.** root `architectureTest`가 Result에 Domain 타입이 노출되는 것을 금지하기 때문이다. 장부 Facade 선례와 같다.

## 6. 동작 확인 방법

```bash
# 단위 (domain 계산, Facade 판정 순서)
./gradlew :domain:test --tests '*AccountLivePositionTest' --tests '*PositionObservationBreakdownTest' --offline
./gradlew :apps:api:test --tests '*AccountLivePositionFacadeTest' --offline
# 통합 (Docker 필요)
./gradlew :infrastructure:common:integrationTest --tests '*JdbcAccountLivePositionReaderIntegrationTest' \
  --tests '*JdbcAccountPositionHistoryBreakdownIntegrationTest' --tests '*V34AccountPnlObservationBreakdownMigrationIntegrationTest' --offline
./gradlew :apps:api:integrationTest --tests '*AccountLivePosition*' --offline        # 401/404/200, 응답 shape
./gradlew :apps:batch:integrationTest --tests '*AccountObservationBreakdownIntegrationTest' --offline
./gradlew :infrastructure:common:verifyMigrations --offline
```

- 새 endpoint 인가 테스트: `AccountLivePositionAuthContractTest`
  - `토큰 없이 요청하면 두 endpoint 모두 401 이다`
  - `허가 목록 밖 회원은 두 endpoint 모두 404 ACCOUNT_PNL_NOT_FOUND 이고 금액을 받지 않는다`
  - `허가 목록의 owner 는 두 endpoint 모두 200 이다`
  - `EmptyAllowList.허가 목록이 비면 owner 이메일 회원도 두 endpoint 모두 404 다`
- 배포 직후 분해 행이 없는 관측: `AccountLivePositionContractTest`의 `분해 행이 없는 V34 이전 HOLDING 관측은 500 이 아니라 breakdown null 로 200 이다`
- 스냅샷 격리: `JdbcAccountLivePositionReaderIntegrationTest`의 `live 는 한 읽기 스냅샷이라 첫 SELECT 뒤 다른 커넥션이 커밋한 회차를 섞지 않는다`. 트랜잭션을 빼면 이 테스트가 실패하는 것을 확인했다.
- 요청 샘플은 `http/api/account-pnl.http`에 있다.

## 7. 후속·리스크·함정

- **배포 순서:** API(Flyway V34)를 먼저 올리고 batch를 올려야 한다. batch가 먼저 뜨면 HOLDING 회차의 이력 저장이 롤백된다. 상세는 `docs/runbooks/account-pnl-alert.md`의 "V34 배포 순서 (#198)" 절에 있다.
- **배포 직후 응답:** V34 이전 관측만 있으면 `observation.breakdown`은 `null`이고, 다음 HOLDING 회차부터 채워진다. 이때 진행률도 진입가를 몰라 `null`이다.
- **`reentryPremium`(보류):** 시각 하한 없이 최신 FLAT 관측을 고른다. 마지막 정리 뒤 FLAT 관측이 없으면 이전 시기의 값이 나갈 수 있다. `observedAt`이 응답에 있으니 화면이 오래됨을 판단해야 한다.
- **stale 기준:** 180초(60초 회차 3번)이고 api 실 Clock 기준이다.
- **web 화면은 #201에서 한다.** 이 PR은 API와 저장만 다룬다.
