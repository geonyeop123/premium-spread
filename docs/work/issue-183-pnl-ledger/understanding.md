# 개발자 이해문서 — feat: 확정 손익 장부 — owner 전용 조회 API·웹 /pnl·정산 확정 알림 (#183)

- PR/MR: https://github.com/geonyeop123/premium-spread/pull/184
- 브랜치: feat/issue-183-pnl-ledger ← dev
- 작성: 2026-12-02 · 문맥: warm

## 1. TL;DR
- #130 이 `account_position_episode` 에 쌓는 확정 손익을 owner 만 볼 수 있게 API 2개(`/api/v1/account-pnl/episodes`, `/summary`)와 웹 `/pnl` 화면으로 연다.
- 건이 확정되는 순간 Discord(PNL 채널, 무음) 알림 행을 **정산 기록과 같은 트랜잭션**으로 outbox 에 넣어 건·`settled_seq` 당 1행을 보장한다. 마이그레이션은 없다.
- 합계는 확정 시점에 고정되는 `total_realized_krw` 만 더한다. 바이낸스 수동(MANUAL)·미확정 건은 건수만 센다.

## 2. 왜
- 실계정 확정 손익이 DB 에만 있어 owner 가 건별·누적·월별 손익과 시드 대비 수익률을 볼 곳이 없었다.
- 제약: 실계정 금액이라 owner 밖으로 새면 안 된다(가장 중요). NULL 을 0 으로 바꿔 합계가 조용히 틀리면 안 된다. 같은 정산이 두 번 알려지면 안 된다.
- #130 정산 Job 의 쓰기 방식이 조회 설계를 좌우한다:
  - 한 건은 여러 번 정산된다(REDUCED seq 3 → CLOSED seq 5). `total_realized_krw`·`fx_*`·`settled_at` 은 `settled_seq` 시점 값이다.
  - 그러나 미확정 기록은 `korea_settlement`·`foreign_settlement`·쪽 값(`korea_realized_krw` 등)을 **최근 시도 값으로 덮는다**. 즉 쪽 값은 확정 값이 아니다.

## 3. 무엇을 바꿨나

| 계층 | 핵심 파일 | 내용 |
|---|---|---|
| domain | `accountpnl/AccountPnlLedger.kt` | `LedgerEpisode`(ledgerState 분류), `LedgerCursor/Page`, `AccountPnlLedgerReadPort`, `SeedKrw`, `AccountPnlLedgerPolicy.summarize`(합계·KST 월·곡선·수익률) |
| domain | `accountpnl/AccountPnlOwnerPolicy.kt` | 허가 목록(trim, 정확 일치, 비면 아무도 허가 안 함) |
| domain | `accountpnl/RealizedPnlSettledContent.kt`, `owneralert/OwnerAlertRouting.kt` | 새 종류 `REALIZED_PNL_SETTLED`(email 끔, Discord PNL SILENT)와 문구 |
| infra:common | `JdbcAccountPnlLedgerReader.kt` | 조회 전용. `[from,to)`·keyset 커서·`summaryInputs` |
| infra:common | `JdbcAccountRealizedPnlStore.kt` | settled 기록 시 UPDATE + outbox INSERT 를 자체 `TransactionTemplate` 한 트랜잭션으로 |
| apps:batch | `AccountRealizedPnlJob.kt`, `AccountRealizedPnlConfiguration.kt` | 확정 outcome 이면 알림 행을 만들어 `record` 에 넘김 |
| apps:api | `AccountPnlLedgerFacade/Controller/Result/Response`, `AccountPnlLedgerProperties` | owner 판정 → 입력 검증 → port. 비owner 404 `ACCOUNT_PNL_NOT_FOUND` |
| web | `app/pnl/page.tsx`, `components/pnl/*`, `lib/pnl/*`, `Header.tsx` | 타일·누적 곡선·월별 표·건별 표, owner 전용 내비 '손익' |
| docs | runbook `account-pnl-alert.md`·`deployment.md`·`configuration-profiles.md`, `http/api/account-pnl.http`, `message-spec.md` | 운영·계약 문서 |

## 4. 설계

정산 확정과 알림이 같은 커밋에 묶이는 흐름:

```mermaid
sequenceDiagram
  participant Job as AccountRealizedPnlJob
  participant Store as JdbcAccountRealizedPnlStore
  participant DB as MySQL
  participant Deliver as OwnerAlertDeliveryJob
  Job->>Job: 빗썸·바이낸스 체결로 outcome 계산
  Job->>Job: settled 면 RealizedPnlSettledContent → routing.resolve → 알림 행
  Job->>Store: record(outcome, next, alerts)
  Store->>DB: BEGIN
  Store->>DB: UPDATE episode ... WHERE settled_seq < seq
  alt 1행 갱신
    Store->>DB: INSERT account_pnl_mail (event_key=account-realized-pnl-settled-{id}-{seq})
    Store->>DB: COMMIT
  else 0행(단조 조건)
    Store->>DB: COMMIT(변경 없음, 알림 없음)
  end
  Note over Store,DB: INSERT 예외면 ROLLBACK → Job Failure → 다음 회차가 같은 seq 재시도
  Deliver->>DB: claim → Discord 발송 (at-least-once, 기존 계약)
```

조회 접근 제어:

```mermaid
flowchart LR
  R[요청] --> S{토큰?}
  S -- 없음 --> E401[401 Security 필터]
  S -- 있음 --> F[Facade.rejectWhenNotOwner]
  F -- 회원 없음/목록 밖/목록 빔 --> E404[404 ACCOUNT_PNL_NOT_FOUND]
  F -- owner --> V{입력 검증}
  V -- to<=from / size / cursor 오류 --> E400[400 INVALID_ARGUMENT]
  V -- OK --> P[ReadPort → Policy → 응답]
```

장부 분류(`ledgerState`): CONFIRMED = `settled_seq` 있음 ∧ total 있음, MANUAL = `settled_seq` 있음 ∧ total NULL,
PENDING = `settled_seq` 없음 ∧ 미확정 사건 있음, NONE = 그 밖. `counts.pending` 은 확정 뒤 새 사건이 PENDING 인 CONFIRMED·MANUAL 건도 센다.

## 5. 주요 결정과 버린 대안

| 결정 | 이유 | 버린 대안 / trade-off |
|---|---|---|
| 알림을 정산 UPDATE 와 같은 트랜잭션으로 | 마이그레이션 없이 건·seq 당 정확히 1행, 커밋 경계에서 유실 없음 | 건에 `settled_alert_seq` 열 + 스캔(기존 확정 건 백필 필요, 안 하면 배포 순간 과거 건 전부 알림), 정산 뒤 별도 enqueue(사이 중단 시 유실) |
| 자체 트랜잭션을 여는 `OwnerAlertOutbox.enqueue` 대신 `OwnerAlertOutboxRows.insert` 를 같은 `JdbcTemplate` 으로 | 트랜잭션 소유자를 store 하나로 | enqueue 재사용은 중첩 트랜잭션이라 원자성이 깨짐(codex 스펙 리뷰 지적) |
| MANUAL 은 합계 제외, 건수만 | 빗썸 현물만 더하면 선물 손실이 빠져 부풀고, 쪽 값은 덮일 수 있어 확정 값도 아님 | 확정 시점 빗썸 값을 고정 저장하는 열 추가(계약 승인 때 사용자가 제외안 선택) |
| 쪽 값은 어떤 합계에도 쓰지 않음 | 위 §2 덮어쓰기 | 초안의 `manualKoreaTotalKrw` 는 codex 스펙 리뷰로 삭제 |
| 비owner 404 | 거래 준비와 같은 존재 비노출 규칙 | 403(기능 존재 노출) |
| 허가 목록 `ACCOUNT_PNL_OWNER_EMAILS`, 기본값은 `TRADE_PREPARATION_OWNER_EMAILS` | 기존 배포가 추가 설정 없이 동작, fail-closed 유지 | `TradePreparationOwnerPolicy` 재사용(패키지 경계 흐림) |
| 웹 owner 판별은 summary 호출 결과(200) | `/members/me` 계약 불변, 비owner 에게 기능 존재 비노출 | `/members/me` 에 플래그 추가 |
| 건 목록 keyset 커서 | 500행 잘림 대신 이어 읽기(codex 스펙 리뷰 지적) | 고정 상한 + `truncated` |
| 웹 바이낸스 칸 = 순손익(실현 − 수수료 + 펀딩) | Discord 알림과 같은 숫자 | 실현 총액만 표시(최종 리뷰 지적) |
| 바인딩 형식 오류 400 은 owner 판정 전 허용 | 고정 본문이라 owner 상태·장부 내용을 드러내지 않음 | String 으로 받아 Facade 에서 파싱(계층 규칙과 기존 관례 이탈) |

## 6. 동작 확인 방법

```bash
# 도메인(분류·합계·KST 월·수익률·문구)
./gradlew :domain:test --tests 'io.premiumspread.domain.accountpnl.AccountPnlLedger*' --tests io.premiumspread.domain.accountpnl.RealizedPnlSettledContentTest --offline
# 조회 adapter·정산 원자성 (Docker)
./gradlew :infrastructure:common:integrationTest --tests '*JdbcAccountPnlLedgerReaderIntegrationTest' --tests '*JdbcAccountRealizedPnlStoreAlertIntegrationTest' --offline
# API 인가·계약 (Docker)
./gradlew :apps:api:integrationTest --tests 'io.premiumspread.interfaces.api.accountpnl.*' --offline
# 정산 알림 멱등 (Docker)
./gradlew :apps:batch:integrationTest --tests io.premiumspread.application.job.AccountRealizedPnlSettledAlertIntegrationTest --offline
# 웹 (Node 24 필요)
npm --prefix apps/web run test && npm --prefix apps/web run lint
```

수동 확인: `http/api/account-pnl.http` 로 owner·비owner 토큰 각각 호출, 웹 `/pnl` 다크·라이트 확인(dod AC13, 픽스처 데이터).

## 7. 후속·리스크·함정
- **배포 설정:** `ACCOUNT_PNL_OWNER_EMAILS` 를 정의하지 않으면 거래 준비 목록을 쓴다. **빈 값으로 정의(`ACCOUNT_PNL_OWNER_EMAILS=`)하면 폴백하지 않아 전원 404**다. `ACCOUNT_PNL_SEED_KRW` 가 0 이하·비숫자면 api 가 기동하지 않는다.
- **재정산 건의 월 이동:** 월별 합계는 최신 `settled_at` 기준이라, 재정산된 건은 건 전체 합계가 최신 정산 월로 옮겨 간다.
- **Discord 중복 가능성:** outbox 행은 1개지만 전달은 기존 at-least-once 그대로다. footer `건 #id · 정산 seq` 로 사람이 중복을 가린다.
- **채널 경로가 비면 0행:** owner 알림 override 로 이 종류의 Discord 를 끄면 알림 행 없이 정산만 기록되고, 나중에 켜도 백필하지 않는다(다른 종류와 같은 정책).
- **웹 테스트는 Node 24 필요:** 시스템 Node 20 에서는 jsdom 이 기동하지 않는다(기존 테스트 포함).
- **이월 Minor(머지 차단 아님):** 접근 판별 일시 오류 후 자동 재시도 없음, 월 경계에서 '이번 달' 타일이 새로고침 전까지 미갱신, 연도 범위 밖 Instant 의 MySQL 동작 미확인 등 — `progress` 기록은 PR 본문 보류 목록에 남긴다.
- **후속 이슈 후보:** 이체 비용(테더 프리미엄·출금 수수료) 수동 보정 입력(#183 제외 범위).
