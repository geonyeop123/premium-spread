# 확정 손익 장부 (#183) — 설계

## 1. 의도

#130 이 정리 사건마다 `account_position_episode` 에 확정 손익을 쌓지만 볼 곳이 없다. owner 가 건별 손익·누적 손익·
월별 합계·시드 대비 수익률을 웹에서 보고, 건이 확정되는 순간 Discord 로 한 줄 받는다.

- **목표:** owner 전용 조회 API 2개, 웹 `/pnl`, 정산 확정 Discord 알림 1회.
- **비목표:** 이체 비용 수동 보정, 정산 로직(#130) 변경, 재정산 트리거, 박스 차트 겹치기.
- **실패로 보는 것(anti-goal):** 계정 금액이 owner 밖으로 보이는 것(공개 목록 등록, 허가 목록 빈 값에서 열림),
  NULL 이 0 으로 바뀌어 합계가 조용히 틀리는 것, 같은 정산이 두 번 알리는 것.

## 2. 현재 상태에서 알아 둔 것

- 한 건은 여러 번 정산될 수 있다. REDUCED(seq 3) 정산 뒤 CLOSED(seq 5)가 오면 Job 이 건 전체를 다시 계산해
  `settled_seq` 를 5 로 올린다. `total_realized_krw`·`fx_*`·`settled_at` 은 **`settled_seq` 시점의 값**이다.
- 미확정 기록(`RECORD_UNSETTLED_SQL`)은 `korea_settlement`·`foreign_settlement`·쪽 값(`korea_realized_krw` 등)을
  **최근 시도 값으로 덮는다**. 따라서 이미 확정된 건이라도 뒤 사건이 PENDING 이면 상태 열은 PENDING 이고 쪽 값은
  확정 시점과 다를 수 있다. 합계·환율·`settled_at` 만 확정 값이다.
- 바이낸스 MANUAL 확정: `korea_settlement=CONFIRMED`, `foreign_settlement=MANUAL`, `total_realized_krw`·`fx_*` = NULL.
- owner 알림 outbox(`account_pnl_mail`)는 `(event_key, channel)` 이 같은 행을 무시한다.
- 거래 준비의 owner 거절은 404(`TRADE_PREPARATION_NOT_FOUND`)다 — 존재를 노출하지 않는 선례.

## 3. 결정

### D1. 허가 목록 — 전용 설정, 기본값은 거래 준비 목록

`account-pnl.owner.allowed-emails: ${ACCOUNT_PNL_OWNER_EMAILS:${TRADE_PREPARATION_OWNER_EMAILS:}}`.
Domain `accountpnl.AccountPnlOwnerPolicy`(trim·빈 항목 제거, 정확 일치, 비면 아무도 허가 안 함). env 하나로 두 기능이
같은 owner 를 쓰고, 필요하면 나중에 갈라 설정할 수 있다. 근거: 기존 배포는 추가 설정 없이 동작하고 fail-closed 규칙은 유지된다.
기존 `TradePreparationOwnerPolicy` 를 재사용하지 않는 이유: tradeprep 패키지 타입을 손익 조회가 소비하면 경계가 흐려진다.

### D2. 거절 상태 — 비로그인 401, owner 아님 404 `ACCOUNT_PNL_NOT_FOUND`

401 은 Security 필터(공개 목록에 없음)가 낸다. owner 아님·회원 행 없음·허가 목록 비어 있음은 모두 404 하나로 모은다.
근거: 거래 준비와 같은 "존재 비노출" 규칙. 판정은 Facade 한 곳(`rejectWhenNotOwner`)에서 한다.
쿼리 파라미터 형식 오류(Instant·숫자 바인딩 실패)는 Spring 이 owner 판정 전에 고정 400 `INVALID_ARGUMENT` 로 답한다 —
본문이 owner 여부와 무관해 owner 상태·장부 내용을 드러내지 않으므로 허용한다(Task 5 리뷰 판단). 값 범위 검증(`to <= from`·size·cursor)은 owner 판정 뒤다.

### D3. API

| | |
|---|---|
| `GET /api/v1/account-pnl/episodes?from&to&size&cursor` | 건 목록. `[from,to)` 를 `opened_at` 에 적용(둘 다 선택, ISO-8601 Instant, `to <= from` 이면 400). `opened_at DESC, id DESC`. `size` 기본 100·최대 500. keyset 커서: 응답 `nextCursor`(마지막 행의 `opened_at` µs 와 `id` 를 base64url 로 감싼 불투명 문자열, 다음 페이지가 없으면 null)를 `cursor` 로 넘기면 `(opened_at, id) < (커서)` 인 행부터 이어진다. 잘못된 커서는 400 |
| `GET /api/v1/account-pnl/summary` | 전체 기간 요약 |

건 행: `id, status(OPEN/CLOSED), openedAt, closedAt, koreaSettlement, foreignSettlement, settlementFailure, settledSeq, settledAt,
koreaRealizedKrw, foreignRealizedPnlUsdt, foreignCommissionUsdt, foreignFundingUsdt, fxRate, fxObservedAt, totalRealizedKrw, ledgerState`.
NULL 은 JSON `null` 그대로. `ledgerState` 는 D4 의 분류값.

요약: `confirmedTotalKrw, counts{confirmed, manual, pending}, months[{month:"YYYY-MM", totalKrw, count}],
curve[{at, episodeId, totalKrw, cumulativeKrw}], seedKrw, returnPercent`.

### D4. 장부 분류와 합계 (열린 결정 — MANUAL 포함 여부)

건마다 하나로 분류한다(`AccountPnlLedgerPolicy`, Domain 순수 함수).

| ledgerState | 조건 | 합계 |
|---|---|---|
| `CONFIRMED` | `settled_seq` 있음 ∧ `total_realized_krw` 있음 | `confirmedTotalKrw`·월별·곡선에 포함 |
| `MANUAL` | `settled_seq` 있음 ∧ `total_realized_krw` NULL | **제외**(권장안), 건수만. 빗썸 값은 합산하지 않는다(아래) |
| `PENDING` | `settled_seq` 없음 ∧ (어느 쪽 상태가 PENDING ∨ status=CLOSED) | 제외, 건수만 |
| `NONE` | 그 밖(정리 사건 없이 보유 중) | 제외, 세지 않음 |

- 확정된 건 뒤에 새 정리 사건이 PENDING 이면 `CONFIRMED` 로 두고 확정 시점 합계를 쓴다(합계·`settled_at` 이 확정 값이므로).
  이런 건은 `pending` 에도 센다 → `counts.pending` 은 "아직 정산할 사건이 남은 건 수"다. 판정 조건:
  `korea_settlement='PENDING' ∨ foreign_settlement='PENDING' ∨ (status=CLOSED ∧ settled_seq IS NULL)`.
- `korea_realized_krw` 등 쪽 값은 뒤 미확정 시도가 덮을 수 있어 확정 값이 아니다(§2). 그래서 **어떤 합계에도 쪽 값을 쓰지 않는다** —
  합계는 확정 시점에 고정된 `total_realized_krw` 만 쓴다(codex 스펙 리뷰 반영). 건별 표의 쪽 값은 "최근 계산값" 으로 표기한다.
- 권장 근거: 빗썸 현물 손익만 더하면 헤지 반대편(선물) 손실이 빠져 합계가 부풀려지고, 위 이유로 그 값이 확정 값이라는 보장도 없다.
  MANUAL 을 합계에 넣으려면 확정 시점 빗썸 값을 고정 저장하는 열(migration)이 필요하다 — 계약 승인(2026-12-02)에서 제외안으로 결정.

### D5. 월·곡선·수익률

- 월: `settled_at` 의 `Asia/Seoul` 월. 재정산된 건은 최신 `settled_at` 월로 옮겨 간다(건 전체 합계가 그 시점 값이므로).
- 곡선: `CONFIRMED` 건을 `settled_at ASC, id ASC` 로 누적.
- 시드: api `account-pnl.seed-krw: ${ACCOUNT_PNL_SEED_KRW:}`. 비면 `seedKrw=null, returnPercent=null`. 0 이하·숫자 아님이면 기동 실패.
- `returnPercent = confirmedTotalKrw / seed × 100`, scale 2, HALF_UP. CONFIRMED 건이 0 개면 0.00(시드 있을 때).
- Zone 은 설정이 아닌 상수 `Asia/Seoul`, 시각은 주입된 `Clock` 을 쓰지 않는다(요약은 현재 시각에 의존하지 않음).

### D6. 조회 계층

`domain.accountpnl.AccountPnlLedgerReadPort { page(from, to, cursor, size): LedgerPage; summaryInputs(): List<LedgerEpisode> }`
→ `infrastructure:common` `JdbcAccountPnlLedgerReader`(조회 전용, `account_position_episode` 만 읽음).
`summaryInputs()` 는 `settled_seq IS NOT NULL ∨ PENDING 조건` 인 건만 읽는다(요약 입력). 목록 조회는 커서·size 를 받는다. 금액은 로그·예외에 넣지 않는다.
apps:api `AccountPnlLedgerFacade`(owner 판정 → port → Policy → Result), `AccountPnlLedgerController`(Facade 1개).

### D7. 정산 확정 알림 — 정산 기록과 같은 트랜잭션, 마이그레이션 없음

- `AccountRealizedPnlStore.record(outcome, nextAttemptAt, alerts: List<AccountPnlMail>)`: settled 일 때 UPDATE 와 outbox INSERT 를
  **한 트랜잭션**으로 한다. 트랜잭션 소유자는 `JdbcAccountRealizedPnlStore` 하나다 — 자체 `TransactionTemplate` 안에서 같은
  `JdbcTemplate`(같은 연결)로 조건부 UPDATE 후 `OwnerAlertOutboxRows.insert` 를 부른다. 자체 트랜잭션을 여는 `OwnerAlertOutbox.enqueue`
  는 부르지 않는다. UPDATE 가 단조 조건에 막히면(0행) 알림도 넣지 않는다. INSERT 가 예외면 UPDATE 도 롤백되고 예외는 Job 의
  store 실패(`JobResult.Failure`)가 된다 — 다음 회차가 같은 seq 로 다시 한다.
- event key `account-realized-pnl-settled-{episodeId}-{seq}`. outbox 의 `(event_key, channel)` 무시 규칙이 이중 방어다.
- 재기동·timeout: 커밋 전 중단이면 정산도 알림도 없고 다음 회차가 같은 seq 로 다시 한다. 커밋 후면 둘 다 있다.
  같은 seq 는 단조 조건 때문에 다시 기록되지 않는다 → **건·seq 당 outbox 행 1개**(enqueue 정확히 1회).
- 전달 보장은 기존 outbox 계약 그대로 at-least-once 다(발송 뒤 `markSent` 전 중단이면 재발송될 수 있음). 이번 범위에서 바꾸지 않는다.
  사람이 중복을 가릴 수 있게 footer 에 `건 #{episodeId} · 정산 {seq}` 를 넣는다(codex 스펙 리뷰 반영).
- 새 `OwnerAlertKind.REALIZED_PNL_SETTLED` 기본 경로 `email=false, Discord(PNL, SILENT)`. 경로가 비면(채널 없음) 행 0개 — 정산은 그대로 기록.
- 문구(`RealizedPnlSettledContent`, 문구 정본 `message-spec.md` 에 절 추가):
  - CONFIRMED: 제목 `💰 확정 손익 +1,234원`, 칸 `빗썸 +a원 · 바이낸스 +b USDT · 환율 c`.
  - MANUAL: 제목 `💰 확정 손익(빗썸) +a원`, 칸 `빗썸 +a원 · 바이낸스 수동 — 합계 제외`. 알림의 빗썸 값은 이번 확정 outcome 값이므로 확정 값이다.
  - 금액은 Discord 운영 채널(owner 전용)에만 간다. 로그에는 건 id·seq 만.
- 미확정 기록에는 알림이 없다.

### D8. 웹 `/pnl`

- 데이터: `lib/pnl/pnlApi.ts`(두 endpoint, 건 목록은 첫 페이지 + '더 보기'로 `nextCursor` 이어 읽기), `lib/pnl/pnlView.ts`(순수 변환: 타일 문구, 월별 행, 곡선 점, 배지).
- 화면: 타일 4개(누적 확정 손익·시드 대비 %·이번 달(KST)·미확정 건수) → 누적 곡선(lightweight-charts 계단선) → 월별 표 → 건별 표(정산 배지)
  → 하단 안내 한 줄("전용 계좌 전제 — 같은 계좌의 다른 BTC 거래도 섞입니다 · 이체 비용 미반영").
- 손익 색 `--up`/`--down`, tabular 숫자, StatTile 재사용(#173).
- 상태: 비로그인 → 로그인 안내, 404 → "볼 수 없는 화면입니다", 로딩·오류.
- 내비 '손익': 로그인 후 summary 를 한 번 조회해 200 이면 보인다(`useAccountPnlAccess`, 세션 동안 캐시). `/members/me` 계약은 바꾸지 않는다.
  근거: owner 여부를 응답 필드로 내보내면 비owner 에게 기능 존재가 드러난다(D2 와 같은 이유).

### D9. 문서

`http/api/account-pnl.http`, runbook `account-pnl-alert.md` 에 "확정 손익 장부 (#183)" 절(env·거절 규칙·알림),
`deployment.md` 의 owner 허가 목록 절에 `ACCOUNT_PNL_OWNER_EMAILS`, `ACCOUNT_PNL_SEED_KRW` 추가.

## 4. 접근 비교

| 안 | 내용 | 판단 |
|---|---|---|
| A (채택) 알림을 정산 UPDATE 와 같은 트랜잭션 | 마이그레이션 없음, 정확히 1회 | 채택 |
| B 건에 `settled_alert_seq` 열 + 별도 스캔 | 기존 확정 건 백필 필요(안 하면 배포 순간 과거 건 전부 알림), 스캔 단계 추가 | 기각 |
| C 정산 뒤 별도 enqueue | 커밋 사이 중단 시 알림 유실 | 기각 |

| 안 | 내비 owner 판별 | 판단 |
|---|---|---|
| A (채택) summary 조회 결과로 판별 | 계약 변경 없음, 존재 비노출 | 채택 |
| B `/members/me` 에 `accountPnlOwner` 추가 | 단순하지만 비owner 에게 기능 존재 노출 | 기각 |

## 5. 구현자에게 남긴 것

컴포넌트 배치·클래스 내부 구조, 테스트 픽스처 모양, 차트 세부 옵션, 오류 메시지 문구(404 메시지는 "손익 장부를 찾을 수 없습니다.").
