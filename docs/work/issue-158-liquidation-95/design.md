# 강제청산 근접 95% 단계 — 예약 손절 지점 알림 (#158, 1-B)

- 상위 설계: `docs/kimp-box-range-analysis` 브랜치의 `kimp-box-alarm/design.md` D6 (2026-12-01 승인). 이 문서는 D6 을 구현 수준으로 내린 결정만 적는다.
- 착수 시 S12 재확인: 경계는 여전히 `listOf(50, 60, 70, 80, 90)`(`LiquidationProximity.kt:46`), CHECK 는 `IN (0, 50, 60, 70, 80, 90)`(`V27__add_liquidation_proximity_state.sql:8`) — 달라지지 않았다.

## 결정

| ID | 결정 | 근거 |
|---|---|---|
| E1 | `LiquidationProximityPolicy.BOUNDARIES` = 50·60·70·80·90·**95**. 판정 식·절사·"한 회차 가장 높은 하나"는 그대로 | 상위 D6. 3배면 진입가 +31.2% = 예약 손절 지점 |
| E2 | 재무장 폭 `REARM_WIDTH` = 10 을 95 에도 그대로 적용한다. 알린 경계 L 은 진행률이 **L − 10 밑**으로 내려가야 재무장한다 → 95 는 **85 밑**. 85~95 사이 진동에는 다시 알리지 않는다. 85 밑(80 이상)으로 내려가면 완화 1건(직전 95 → 재무장 90)이고, 그 뒤 95 를 다시 넘으면 95 를 다시 알린다 | 코드 변경 없이 같은 규칙. 예약 손절 직전 구간(85~95)의 진동이 반복 푸시가 되지 않는다. 대안(90 밑에서 재무장)은 아래 표에서 기각 |
| E3 | 진입가 변경 재알림 규칙(`carriedLevel` = min(저장 level, levelOf(현재 경계 − 10)))도 그대로 — 현재 경계가 95 면 80 으로 내려 95 를 한 번 다시 알린다 | #141 D5 와 같은 의미 |
| E4 | 새 migration **V30**(`V30__allow_liquidation_level_95.sql`, 예약 번호)이 한 `ALTER TABLE` 문에서 `ck_account_pnl_monitor_state_liquidation` 을 DROP 하고 같은 이름으로 `IN (0, 50, 60, 70, 80, 90, 95)` 를 다시 만든다. 기존 행 변환 없음(허용 값 집합을 넓히기만). V27 은 수정하지 않는다 | append-only. 한 문장이라 중간 실패로 제약이 빠진 상태가 남지 않는다. 같은 이름이라 기존 제약 위반 테스트가 그대로 맞는다 |
| E5 | batch 통합 테스트 fixture `batch-schema.sql` 의 같은 CHECK 를 95 포함으로 맞추고, `AccountPnlFixtureSchemaIntegrationTest` 주석의 출처 목록에 V30 을 더한다 | batch 는 Flyway 를 안 돌리고 fixture 로 스키마를 만든다 |
| E6 | 95 알림 문구: 제목 `청산 근접 95% · 예약 손절 곧 발동 — 빗썸 매도 준비`(Discord `🚨 ` 접두, 메일 `[실계정] ` 접두). 본문 첫 줄·칸은 다른 경계와 같고, 메일 안내 줄은 `예약 손절이 곧 발동합니다. 빗썸 매도를 준비하세요. 같은 경계는 10%p 내려간 뒤 다시 알립니다.` 50~90 문구는 그대로. eventKey 형식 그대로(`account-pnl-liquidation-95-{ms}`) | 이슈 결정 "95% 는 '예약 손절 곧 발동 — 빗썸 매도 준비'를 담는다". 푸시로 먼저 보이는 곳이 제목이라 제목에 담는다 |
| E7 | 근접 알림 공통 footer 의 `50%부터 10% 단위` → `경계 50·60·70·80·90·95%`, 재무장 안내 `한 단계 내려간 뒤` → `10%p 내려간 뒤`(footer·메일 안내 줄). 완화 문구는 그대로 | 이제 10% 단위가 아니고, 95 는 한 단계(90)가 아니라 85 밑에서 재무장한다(Claude 최종 리뷰 지적) |
| E8 | 문구 정본 `message-spec.md` 청산 근접·완화 절, runbook `account-pnl-alert.md` 청산 근접 절, `ARCHITECTURE_DESIGN.md`·`PROJECT_STATUS.md` 의 경계 서술을 함께 고친다 | 문구·운영 정본 |
| E9 | 라우팅(`OwnerAlertKind`)·푸시는 고치지 않는다 | 1-A(#157) 소유 |

## 기각한 대안

| 대안 | 기각 사유 |
|---|---|
| 95 만 "직전 경계(90) 밑"에서 재무장 | 경계 간격이 5 라 89↔96 진동마다 푸시가 반복된다. 경계마다 폭이 다르면 규칙이 둘이 된다 |
| 새 알림 종류로 분리 | 라우팅을 건드려 1-A 와 겹친다. 같은 진행률 지표의 한 단계다 |
| CHECK 를 DROP 한 뒤 별도 문장으로 ADD | MySQL DDL 은 트랜잭션이 아니라 둘째 문장이 실패하면 제약 없는 테이블이 남는다 |

## 영향 파일

- `domain/src/main/kotlin/io/premiumspread/domain/accountpnl/LiquidationProximity.kt`, `LiquidationProximityContent.kt`, `AccountAlert.kt`(KDoc 만)
- `domain/src/test/kotlin/io/premiumspread/domain/accountpnl/LiquidationProximityPolicyTest.kt`, `LiquidationProximityContentTest.kt`
- `infrastructure/common/src/main/resources/db/migration/V30__allow_liquidation_level_95.sql`
- `infrastructure/common/src/integrationTest/kotlin/io/premiumspread/infrastructure/common/persistence/jdbc/accountpnl/JdbcAccountPnlAlertStoreIntegrationTest.kt`
- `apps/batch/src/integrationTest/resources/batch-schema.sql`, `apps/batch/src/integrationTest/kotlin/io/premiumspread/config/AccountPnlFixtureSchemaIntegrationTest.kt`(주석)
- 문서: `docs/work/alert-message-template/message-spec.md`, `docs/runbooks/account-pnl-alert.md`, `.ai/architecture/ARCHITECTURE_DESIGN.md`, `.ai/PROJECT_STATUS.md`

## 병렬 작업

#157(1-A)이 `docs/runbooks/account-pnl-alert.md` 의 라우팅 표·체크리스트를 고칠 수 있다. 이 작업은 청산 근접 단계 절과 그 체크리스트 (c) 의 경계 서술만 고친다. 머지 순서가 #157 → #158 이라 PR 전에 dev 로 rebase 한다.
