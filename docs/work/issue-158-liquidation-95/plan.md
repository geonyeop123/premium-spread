# 구현 계획 — #158 강제청산 근접 95% 단계

결정 정본은 `design.md`(E1~E9), 완료 기준은 `dod.md`(FROZEN). 태스크는 순서대로 한다.

## T1 — 도메인 경계·재무장 (AC1·AC2, E1~E3)

- 파일: `domain/.../accountpnl/LiquidationProximity.kt`, `AccountAlert.kt`(KDoc)
- 시그니처 변경 없음. `BOUNDARIES = listOf(50, 60, 70, 80, 90, 95)`. `REARM_WIDTH` 그대로. 정책 KDoc 의 "한 단계 아래 경계 밑" 을 "알린 경계 − 재무장 폭 밑" 으로 고친다.
- 테스트(`LiquidationProximityPolicyTest`, RED 먼저):
  - `85 92 96 은 90 과 95 에서 각 1건이다` — 시작 상태 level 80, upLevels == [90, 95], 마지막 상태 level 95.
  - `95 는 85 밑으로 내려가야 재무장한다` — 95 상태에서 86·96·86·96 → 알림 0건, 84.9 → 완화 1건(previous 95, armed 90), 96 → 근접 95 1건.
  - 기존 테스트 중 입력 95 로 90 경계를 단정하던 2곳(`45 55 65 95 …`, 완화 다중 재무장)은 입력을 93 으로 바꿔 원래 의도(90 경계)를 지킨다.
- 검증: `./gradlew :domain:test --tests "io.premiumspread.domain.accountpnl.*" --offline`

## T2 — 95 문구 (AC3, E6·E7)

- 파일: `domain/.../accountpnl/LiquidationProximityContent.kt`
- 95 일 때만 headline 에 ` · 예약 손절 곧 발동 — 빗썸 매도 준비` 를 붙이고, 메일 안내 줄 앞에 `예약 손절이 곧 발동합니다. 빗썸 매도를 준비하세요.` 를 둔다. 경계 값 95 는 `LiquidationProximityPolicy` 의 상수(`RESERVED_STOP_LEVEL`)로 이름 붙여 BOUNDARIES 에서 참조한다.
- footer: `진입가→청산가 진행률 · 경계 50·60·70·80·90·95% · 같은 경계는 10%p 내려간 뒤 다시 알림` — 경계 나열은 BOUNDARIES 에서 만든다.
- 테스트(`LiquidationProximityContentTest`): `95 는 예약 손절 문구를 담는다` — Discord title·메일 subject·메일 본문 단정, 90 제목 불변. 기존 footer 단정을 새 문구로 갱신.

## T3 — migration V30 (AC4, E4·E5)

- 파일: `infrastructure/common/src/main/resources/db/migration/V30__allow_liquidation_level_95.sql`

```sql
ALTER TABLE account_pnl_monitor_state
    DROP CHECK ck_account_pnl_monitor_state_liquidation,
    ADD CONSTRAINT ck_account_pnl_monitor_state_liquidation CHECK ( ...V27 과 같은 식, level IN (0, 50, 60, 70, 80, 90, 95) );
```

- MySQL 8 이 한 문장 안의 같은 이름 DROP+ADD 를 거부하면 이름을 `..._liquidation_v30` 로 바꾸고 design E4 에 기록한다(기존 테스트는 `hasMessageContaining` 접두 매치라 유지).
- `apps/batch/src/integrationTest/resources/batch-schema.sql` CHECK 동기화, `AccountPnlFixtureSchemaIntegrationTest` 주석에 V30.
- 테스트(`JdbcAccountPnlAlertStoreIntegrationTest`): `청산 근접 95 단계를 저장하고 새 인스턴스가 복원하며 96 은 거부한다` — save(level 95) → 새 `JdbcAccountPnlAlertStore` 인스턴스 load 가 SHORT·진입가·95, `UPDATE ... liquidation_level = 96` 은 제약 이름을 담은 예외.
- 검증: `./gradlew :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest --offline`

## T4 — 문서 (E8)

- `message-spec.md` 청산 근접 절(경계 나열, footer, 95 제목·안내 예시), 완화 절의 "한 단계(10%p)" 서술.
- `docs/runbooks/account-pnl-alert.md` 청산 근접 단계 절(경계, 45→95 예시, 재무장 85 밑), 체크리스트 (c).
- `.ai/architecture/ARCHITECTURE_DESIGN.md`·`.ai/PROJECT_STATUS.md` 경계 서술.
- 검증: `bash docs/check-documentation.sh`
