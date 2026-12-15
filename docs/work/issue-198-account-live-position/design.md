# #198 실계정 열린 포지션 실시간 조회 API — design

상위 #196 · wave 1. 결정 요약: `origin/feat/web-screen-restructure:docs/work/web-screen-restructure/README.md`
(§대시보드 내 포지션 카드, §거래통계), 시안 `mockups/dashboard.html`·`stats.html`.

## 목표

batch 가 60초마다 쓰는 실계정 관측을 web(#201)이 읽을 수 있게 한다. 지금 api 에는 확정 장부
(`/account-pnl/episodes`, `/summary`)만 있다. 저장되지 않는 값(leg별 손익, 예상 정리 수수료)은 batch 가 관측과
같은 트랜잭션에 함께 저장한다.

## 트랙

**L** — domain·infrastructure:common·apps:api 세 모듈(+ infrastructure:api·apps:batch 테스트 fixture)에 걸친다.
금액 계산·동시성·인증 로직은 바꾸지 않는다(이미 계산된 값을 저장·조회만 한다).

## 화면이 필요로 하는 값 → 출처

| 값 (이슈 목록) | 출처 | 비고 |
|---|---|---|
| 순손익 KRW·% (분모 = 빗썸 정리 평가액) | `account_pnl_observation.net_krw/net_percent` | 분모 값 `koreaValueKrw` = 빗썸 정리가 × 수량도 준다 |
| 관측 시각·신선도 | observation `observed_at`, 서버 `asOf` | `stale` = asOf − observedAt > 180초(3회차) |
| 보유 시작 | `account_position_episode.opened_at` | |
| 빗썸 손익·바이낸스 손익(수수료 전)·비용 | **V34 신규** `account_pnl_observation_breakdown` | 셋의 합 = 순손익 (D3) |
| 비용 상세: gross, 진입 수수료 거래소별, 예상 정리 수수료 거래소별, 펀딩 | V34 + observation `fx_rate` | 진입 수수료·펀딩 미확보는 null + `*Unrecovered` |
| 양쪽 수량·평균가·정리 예상가(VWAP) | V34(수량·평균가) + observation `korea_exit_price/foreign_exit_price` | 같은 행에 저장해 손익과 어긋나지 않게 한다 |
| 바이낸스 레버리지·마진 유형·마크·강제청산가·증거금·유지증거금 | `account_foreign_leg_observation` (같은 관측 키) | 수동 모드면 행 없음 → `risk: null` |
| 강제청산 진행률 + 다음 알림 단계 | `LiquidationProximityPolicy.progress` 순수 계산 + `account_pnl_monitor_state.liquidation_level` | D5 |
| 헤지 상태 | `account_pnl_monitor_state` guard 열(V33) / 최신 event `hedged` | D5 |
| 진입 김프·정리 기준 현재 김프·차이 | observation `entry/current_premium_percent`, `premium_gap_percent_point` | |
| 잔고(빗썸 KRW, 바이낸스 가용 USDT, USDT 시세) | `account_pnl_latest` (V31 열) | 보유 여부와 무관하게 준다 |
| 변경 이력(episode event) | `account_position_event` | seq 오름차순 |
| 추이: 순손익 KRW·%, 김프 차이 | 열린 건의 HOLDING observation | 별도 endpoint (D2) |
| 보유 없음: 마지막 정리 요약(정리 시각, 거래소별 확정 손익) | 기존 장부 `AccountPnlLedgerReadPort.page(size=1)` | 장부 값 그대로 |
| 보유 없음: 누적 확정 손익 | 기존 `GET /account-pnl/summary` | 이번에 바꾸지 않는다 |

시안에 있지만 이슈 목록에 없는 값(보유 한도 D-n, 다음 기준점)은 넣지 않는다. 보유 없음 시안 메모의 "지금 다시
들어가면 김프 차이"는 이미 저장되는 FLAT 관측이라 비용 없이 `flat.reentryPremium` 으로 준다.

## 결정

### D1. endpoint 두 개, 둘 다 owner 전용

| 경로 | 용도 | 호출 주기(#201 예상) |
|---|---|---|
| `GET /api/v1/account-pnl/live` | 지금 상태 한 장(보유 중 상세 또는 보유 없음 요약) | 대시보드 카드·거래통계 현재 탭, 60초 |
| `GET /api/v1/account-pnl/live/series?from&to` | 열린 건의 관측 시계열 | 거래통계 현재 탭 차트 |

- 카드는 시계열이 필요 없고 시계열은 최대 90일×1440점이라, 한 응답에 합치면 카드가 매분 수만 점을 받는다. 그래서 나눈다.
- `PublicEndpointPolicy` 에 넣지 않는다 → 비로그인 401(Security 필터). Facade 첫 줄에서 기존과 같은 owner 판정 →
  비 owner·회원 없음·허가 목록 빔 = `ACCOUNT_PNL_NOT_FOUND`(404). 입력 검증(`to <= from` → `INVALID_ARGUMENT` 400)은
  판정 **뒤**에 한다(#183 D2와 같은 이유).
- 새 오류 코드를 만들지 않는다(`ApplicationException.kt`·`GlobalExceptionHandler.kt` 미변경).
- Controller 는 새 `AccountLivePositionController` 하나, Facade 는 새 `AccountLivePositionFacade` 하나를 주입한다.
  owner 판정 세 줄은 장부 Facade 와 중복이지만 공유 컴포넌트로 빼지 않는다(장부 Facade 를 건드리지 않는다).

### D2. 시계열: `[from, to)`, 열린 건 범위로 자르고 최대 1440점으로 줄인다

- 기본 `from` = 열린 건 `opened_at`, `to` = 지금. 주어진 범위는 열린 건 구간 `[opened_at, 지금)` 과 교집합을 쓴다(미래 `to` 는 지금으로 자른다 — codex 코드 리뷰).
- 버킷 = `max(60초, ceil((to − from) / 1440))`. 버킷마다 **마지막** 관측 한 점(MySQL 8 `ROW_NUMBER()` 윈도 함수, SQL 은 plan 에 적는다).
  응답에 `bucketSeconds` 를 준다.
- 열린 건이 없으면 200 + `episodeId: null`, `points: []`. 점은 `observedAt, netKrw, netPercent, premiumGapPercentPoint`.

### D3. 저장: V34 `account_pnl_observation_breakdown` (HOLDING 관측 한 건당 0~1행)

```sql
CREATE TABLE account_pnl_observation_breakdown (
    episode_id             BIGINT        NOT NULL,
    observed_at            DATETIME(6)   NOT NULL,
    korea_quantity         DECIMAL(30,8) NOT NULL,
    korea_average_price    DECIMAL(30,8) NOT NULL,
    foreign_quantity       DECIMAL(30,8) NOT NULL,  -- 절댓값(숏)
    foreign_entry_price    DECIMAL(30,8) NOT NULL,
    korea_pnl_krw          DECIMAL(24,4) NOT NULL,  -- (빗썸 정리가 − 평단) × 수량, 수수료 전
    foreign_pnl_usdt       DECIMAL(30,8) NOT NULL,  -- (진입가 − 바이낸스 정리가) × 수량, 수수료 전
    korea_entry_fee_krw    DECIMAL(24,4) NULL,      -- NULL = 미확보(계산은 0)
    foreign_entry_fee_usdt DECIMAL(30,8) NULL,
    korea_exit_fee_krw     DECIMAL(24,4) NOT NULL,  -- 예상 정리 수수료
    foreign_exit_fee_usdt  DECIMAL(30,8) NOT NULL,
    funding_usdt           DECIMAL(30,8) NULL,      -- +면 받은 돈
    created_at             DATETIME(6)   NOT NULL,
    PK (episode_id, observed_at), FK → account_pnl_observation (episode_id, observed_at)
);
```

- **왜 batch 가 저장하나**: 수수료율(`sellFeeRate`·`takerFeeRate`)이 batch 설정에만 있다. api 가 다시 계산하면 설정이 두 곳으로 갈린다.
- **왜 새 테이블인가**: observation 에 열을 붙이면 V34 이전 HOLDING 행 때문에 전부 NULL 허용이 돼 "미확보(NULL)"와 "기록 전"을
  구분할 수 없다. 별도 테이블이면 행 없음 = 기록 전, 행 안의 NULL = 미확보로 갈린다. V28 레그 테이블과 같은 모양이다.
- 값은 `AccountNetPnl` 이 계산에 쓴 값 그대로다(Domain `PositionObservationBreakdown.of(pnl)`). 레그 관측(V28)이 아니라 pnl 의
  스냅샷에서 가져온다 — 수동 모드처럼 레그 행이 없는 회차도 순손익과 같은 입력으로 분해된다.
- 쓰기: `JdbcAccountPositionHistoryStore` 가 HOLDING observation INSERT 직후 같은 트랜잭션에서 `ON DUPLICATE KEY UPDATE` 무시로
  쓴다. FLAT 은 쓰지 않는다. INSERT 실패는 회차 전체 롤백(레그 행과 같은 계약). **batch Job·알림·장부 코드는 바꾸지 않는다** —
  `round.pnl` 이 이미 모든 입력을 갖고 있다.
- **정밀도**: V28 레그 관측과 같이 DECIMAL 로 저장한다(표시·집계용, 다음 회차 비교 입력이 아니다 — V24 의 VARCHAR 는 leg 동등 비교용이었다).
  열 scale 밑(KRW 0.0001·USDT 1e-8)은 MySQL 이 HALF_UP 반올림한다. 순손익 정본은 기존 `net_krw` 이고 세 막대의 비용은 잔차(D4)라
  저장 반올림이 표시 합계를 깨지 않는다. round-trip(저장값 = 도메인값.setScale(열 scale, HALF_UP))을 테스트로 고정한다.
- 보존: `JdbcAccountObservationRetentionStore` 가 레그 행과 함께 breakdown 행을 관측보다 먼저 지운다(FK).
- 배포: additive, 롤백 SQL 없음, 이전 binary 는 테이블을 모른다. **API(Flyway) 먼저** — batch 가 먼저 뜨면 HOLDING 회차의
  INSERT 가 실패해 그 회차 이력이 롤백된다(알림·latest 는 별도라 영향 없음, Job 은 warn 로그 후 계속).
  V31·V33 선례대로 runbook(`docs/runbooks/account-pnl-alert.md`)에 V34 배포 순서·확인 체크리스트를 둔다.

### D4. 셋을 더하면 순손익 — KRW 정수 표시 규칙

- `koreaPnlKrw` = round0(korea_pnl_krw), `foreignPnlKrw` = round0(foreign_pnl_usdt × fx_rate),
  **`costKrw` = netKrw − koreaPnlKrw − foreignPnlKrw** (잔차). 세 막대의 합이 표시 순손익과 정확히 같다.
- 비용 상세(진입 수수료 거래소별, 예상 정리 수수료 거래소별, 펀딩)는 각각 round0 해서 따로 준다. 그 합은 `costKrw` 와
  반올림 오차(수 원)만큼 다를 수 있다 — 막대는 `costKrw`, 상세 표는 각 값.
- `grossKrw` = koreaPnlKrw + foreignPnlKrw. USDT 값(바이낸스 손익·수수료·펀딩)은 저장 정밀도(소수 8자리)로 함께 준다.
- round0 = scale 0 HALF_UP (`AccountPnlLatest.computed` 와 같은 규칙). 계산은 Domain `AccountLivePosition`(순수 함수)이 한다.

### D5. 강제청산 진행률·다음 알림 단계·헤지 상태 (순수 계산, Domain)

- 진행률 = `LiquidationProximityPolicy.progress(진입가, 마크, 강제청산가)` (숏, 청산가 > 진입가일 때만, 아니면 null).
  진입가는 breakdown `foreign_entry_price`(같은 관측).
- 다음 알림 단계 = `BOUNDARIES` 중 저장된 `liquidation_level`(없으면 0)보다 큰 첫 값. 95 를 넘었으면 null.
  저장 단계는 `liquidation_side` 가 SHORT 이고 `liquidation_entry_price` 가 표시 관측의 진입가(분해 행, 없으면 마지막 사건)와
  compareTo 0 일 때만 쓰고, 다르면 0 으로 본다 — 포지션이 바뀐 직후 이전 포지션의 단계를 보이지 않는다(codex 코드 리뷰 high).
- 헤지 상태 `HEDGED | UNHEDGED | BROKEN`: monitor state 의 `guard_episode_id` 가 열린 건이면 `unhedged_rounds = 0` → HEDGED,
  `hedge_broken_sent` → BROKEN, 그 밖 UNHEDGED. guard 가 다른 건이거나 비었으면 최신 event 의 `hedged` 로 HEDGED/UNHEDGED.

### D6. 읽기: Domain port + 한 트랜잭션 스냅샷

- Domain port `AccountLivePositionReadPort { fun live(): AccountLiveSnapshot; fun series(episodeId, from, to, bucketSeconds): List<AccountLivePoint> }`
  — 여러 테이블 조합이라 Domain `*Snapshot` 을 반환하고 조합은 infrastructure 가 한다(아키텍처 규칙).
- 구현 `JdbcAccountLivePositionReader`(infrastructure:common, `CommonJdbcConfiguration` import 블록에만 추가).
  `live()` 의 SELECT 여러 개는 **읽기 전용 트랜잭션 하나**(InnoDB REPEATABLE READ 일관 스냅샷)에서 읽는다 — 회차 저장과
  겹쳐도 observation·breakdown·event 가 서로 다른 회차로 섞이지 않는다.
- 보유 중인데 HOLDING 관측이 없거나(헤지 전) V34 이전 행이면 `observation: null` 또는 `observation.breakdown: null`.
- 보유 없음의 마지막 정리 건도 **같은 읽기 트랜잭션**에서 `status = 'CLOSED' ORDER BY closed_at DESC, id DESC LIMIT 1` 로
  장부 열(`LedgerEpisode`)을 읽는다(codex 스펙 리뷰 ISSUE-2: Facade 가 장부 port 로 따로 읽으면 그 사이 새로 열린 건을
  "마지막 정리"로 보여 줄 수 있다). 거래소별 확정 손익 막대는 장부 값으로
  `koreaKrw` = round0(korea_realized_krw), `foreignKrw` = round0(foreign_realized_pnl_usdt × fx_rate), `costKrw` = total − korea − foreign.
  CONFIRMED 가 아니면 세 값과 total 은 null.

### D7. 응답 계약 (`/live`)

```text
state: "HOLDING" | "FLAT"
asOf: Instant
cash: { bithumbKrwBalance, binanceAvailableUsdt, bithumbUsdtPriceKrw, observedAt } | null      // account_pnl_latest
holding (state=HOLDING 만, 아니면 null):
  episodeId, openedAt, hedgeStatus: HEDGED|UNHEDGED|BROKEN
  observation | null:
    observedAt, stale, netKrw, netPercent, fxRate
    premium: { entryPercent, currentPercent, gapPercentPoint, observedAt }
    breakdown | null:
      koreaPnlKrw, foreignPnlKrw, costKrw, grossKrw, koreaValueKrw
      costs: { koreaEntryFeeKrw, foreignEntryFeeKrw, koreaExitFeeKrw, foreignExitFeeKrw, fundingKrw,
               koreaEntryFeeUnrecovered, foreignEntryFeeUnrecovered, fundingUnrecovered }
      korea:   { quantity, averagePrice, exitPrice, pnlKrw }
      foreign: { quantity, entryPrice, exitPrice, pnlUsdt, pnlKrw, entryFeeUsdt, exitFeeUsdt, fundingUsdt }
    risk | null: { leverage, marginType, markPrice, liquidationPrice, liquidationProgressPercent, nextAlertLevel,
                   isolatedMargin, maintMargin }
  events: [ { seq, type, occurredAt, koreaQuantity, koreaAveragePrice, foreignSignedQuantity, foreignEntryPrice, hedged } ]
flat (state=FLAT 만, 아니면 null):
  lastClosed | null: { episodeId, openedAt, closedAt, ledgerState, koreaKrw, foreignKrw, costKrw, totalKrw }
  reentryPremium | null: { observedAt, entryPercent, currentPercent, gapPercentPoint }   // 최신 FLAT 관측
```

`/live/series`: `{ episodeId | null, from | null, to | null, bucketSeconds | null, points: [ { observedAt, netKrw, netPercent, premiumGapPercentPoint } ] }`
— 열린 건이 없으면 네 값이 모두 null 이고 `points` 는 빈 배열이다. 교집합이 비면 `from == to` 이고 `points` 는 빈 배열이다.

금액·가격은 JSON number(BigDecimal), 시각은 ISO-8601 UTC. `hedgeStatus` 는 열린 건이 있으면 항상 값이 있다.

## 범위 밖

- web 화면(#201), Tracking 삭제(#197), 차트(#199).
- 기존 `/episodes`·`/summary` 동작 변경, 알림 판정·문구 변경, 금액 계산 공식 변경.
- 과거(닫힌) 건의 시계열 조회 — "현재 포지션" 만.

## 건드리지 않는 파일 (이슈 본문)

`ApplicationException.kt`·`GlobalExceptionHandler.kt`, `CommonInfrastructureAutoConfiguration.kt` 의 `CommonJdbcConfiguration` 밖,
`apps/web/**`, tracking·tradeprep 관련 파일. `.ai/PROJECT_STATUS.md` 는 #198 줄과 Flyway V34 행만.

## codex 스펙 리뷰 (1라운드 + REBUT 1회)

| 이슈 | 판정 | 반영 |
|---|---|---|
| ISSUE-1 breakdown DECIMAL 저장이 정밀도를 잃는다 | 일부 수용. Codex MAINTAINED, **Claude 결정: DECIMAL 유지** | V28 선례(표시·집계용 관측은 DECIMAL), 순손익 정본은 `net_krw`, 막대 비용은 잔차라 표시 합계 불변. "원래 정밀도" 문구를 "저장 정밀도"로 고치고 round-trip 단언을 AC7 에 넣었다 |
| ISSUE-2 FLAT lastClosed 가 스냅샷 밖에서 읽힌다 | 수용 | D6: 같은 읽기 트랜잭션에서 `status='CLOSED' ORDER BY closed_at DESC, id DESC` |
| ISSUE-3 batch 가 V34 전에 뜨면 그 회차 이력이 롤백된다 | Codex MAINTAINED, **Claude 결정: runbook 배포 순서로 막는다** | V31·V33 선례. runbook V34 절을 AC12 에 넣었다. 대안(breakdown INSERT 만 실패를 삼켜 관측은 남기기)은 레그 행 계약(실패 = 회차 롤백)과 갈려 채택하지 않았다 |
