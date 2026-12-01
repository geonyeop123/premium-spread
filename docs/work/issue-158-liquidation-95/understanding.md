# 개발자 이해문서 — feat: 강제청산 근접 95% 단계 추가 — 예약 손절 지점 알림 (#158)

- PR/MR: (생성 전)
- 브랜치: feat/issue-158-liquidation-95 ← dev
- 작성: 2026-12-01 · 문맥: warm

## 1. TL;DR

바이낸스 선물 진입가→청산가 진행률 경계(50·60·70·80·90)에 **95** 를 더했다. 95 는 채택 전략(BTC 30일 박스 3배)의 예약 손절(정리) 지점이라, 그 알림 제목에 `예약 손절 곧 발동 — 빗썸 매도 준비` 를 붙인다.
재무장 규칙은 바꾸지 않았다. 폭 10 을 그대로 적용해 95 는 진행률이 85 밑으로 내려가야 다시 알린다.
DB 의 CHECK 가 0·50~90 만 받아서 V30 migration 으로 95 를 허용 값에 넣었다.

## 2. 왜

- 상위 설계(`kimp-box-alarm/design.md` D6, #156)가 정한 전략은 3배 레버리지 박스 매매다. 3배에서 진행률 95% 는 진입가 +31.2% 이고, 이 지점에 바이낸스 예약 손절을 걸어 둔다.
- 기존 최상단 경계 90 다음 단계가 없어서, 예약 손절이 체결되기 직전에 반대편(빗썸 현물)을 정리할 준비를 하라는 신호가 없었다.
- 제약: 라우팅·푸시(`OwnerAlertKind`)는 병렬 작업 #157(1-A)이 소유해서 이 PR 은 손대지 않는다. migration 은 append-only이고 번호는 조율자가 예약한 V30 이다.

## 3. 무엇을 바꿨나

| 영역 | 파일 | 변경 |
|---|---|---|
| 도메인 정책 | `domain/.../accountpnl/LiquidationProximity.kt` | `RESERVED_STOP_LEVEL = 95`, `BOUNDARIES` 에 추가. 판정 로직은 그대로 |
| 문구 | `domain/.../accountpnl/LiquidationProximityContent.kt` | 95 일 때 제목 접미 `· 예약 손절 곧 발동 — 빗썸 매도 준비`와 메일 안내 줄. footer 는 `BOUNDARIES` 로 만든 `경계 50·60·70·80·90·95%` |
| DB | `V30__allow_liquidation_level_95.sql` | 한 `ALTER TABLE` 문에서 `ck_account_pnl_monitor_state_liquidation` 을 DROP 하고 같은 이름으로 95 를 더해 다시 만든다 |
| batch fixture | `apps/batch/src/integrationTest/resources/batch-schema.sql` | batch 는 Flyway 를 돌리지 않으므로 같은 CHECK 를 손으로 맞춘다 |
| 테스트 | `LiquidationProximityPolicyTest`, `LiquidationProximityContentTest`, `JdbcAccountPnlAlertStoreIntegrationTest` | 85→92→96, 95 재무장·진동, 95 문구, 95 저장·새 인스턴스 복원·96 거부 |
| 문서 | `message-spec.md`, `docs/runbooks/account-pnl-alert.md`, `ARCHITECTURE_DESIGN.md`, `PROJECT_STATUS.md` | 경계 나열, 95 문구 예시, 재무장 85 밑, 배포 체크리스트 (d) |

## 4. 설계

95 를 알린 뒤의 상태 전이. 재무장 기준은 `알린 경계 − 10` 이다.

```mermaid
stateDiagram-v2
  [*] --> L90: 진행률 ≥ 90 (근접 90 알림)
  L90 --> L95: 진행률 ≥ 95 (근접 95 알림, 예약 손절 문구)
  L95 --> L95: 85 ≤ 진행률 (알림 없음, 86↔96 진동 포함)
  L95 --> L90armed: 80 ≤ 진행률 < 85 (완화 1건, 95→90)
  L90armed --> L95: 진행률 ≥ 95 (근접 95 다시 1건)
  L90armed --> L80armed: 진행률 < 80 (완화 1건)
```

`L90armed` 는 저장 level 이 90 인 상태다. 진행률이 90 아래여도 90 은 "이미 알린 경계"로 남으므로, 90 을 다시 알리려면 80 밑까지 내려가야 한다. #141 의 폭 규칙을 그대로 따른 결과다.

## 5. 주요 결정과 버린 대안

- **재무장 폭 10 유지(95 → 85 밑).** 계약 승인에서 사용자가 골랐다. 코드 규칙이 하나로 남고, 예약 손절 직전 구간(85~95)에서 진동해도 HERE 푸시가 반복되지 않는다.
  - 버린 대안: 95 만 "직전 경계 90 밑"에서 재무장. 간격이 5 라 89↔96 진동마다 95 알림이 다시 나가고, 경계별 폭 분기가 생긴다.
- **CHECK 를 한 ALTER 문에서 같은 이름으로 DROP+ADD.** MySQL DDL 은 트랜잭션이 아니어서 두 문장으로 나누면 둘째 문장이 실패했을 때 제약 없는 테이블이 남는다. MySQL 8 이 한 문장 안의 같은 이름 DROP+ADD 를 받아들이는 것을 통합 테스트(Flyway clean+migrate)로 확인했다. 같은 이름이라 기존 제약 위반 테스트(`hasMessageContaining`)도 그대로 맞는다.
- **새 알림 종류를 만들지 않음.** 같은 진행률 지표의 한 단계이고, 종류를 나누면 #157 이 소유한 라우팅을 건드린다.
- **재무장 안내 문구를 `10%p 내려간 뒤` 로 바꿈.** 이전 문구 `한 단계 내려간 뒤` 는 50~90 에선 맞지만 95 는 한 단계(90)가 아니라 85 밑에서 재무장한다. Claude 최종 리뷰가 짚었고, footer·메일 안내 줄 모두 모든 경계에 맞는 표현으로 통일했다.
- 기존 테스트 2곳(`45 55 65 93 …`, 완화 다중 재무장)은 입력 95 가 이제 95 경계가 되므로 입력을 93 으로 바꿔 원래 의도(90 경계)를 지켰다.

## 6. 동작 확인 방법

```bash
./gradlew :domain:test --tests "io.premiumspread.domain.accountpnl.*"
./gradlew :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest \
  --tests "io.premiumspread.infrastructure.common.persistence.jdbc.accountpnl.JdbcAccountPnlAlertStoreIntegrationTest"   # Docker 필요
./gradlew test architectureTest :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest :apps:batch:integrationTest --parallel --continue --no-daemon
```

수용기준과 RED/GREEN 기록은 [dod.md](dod.md) 에 있다.

## 7. 후속·리스크·함정

- **Flyway V29 공백.** 이 PR 은 예약 번호 V30 을 쓰고 V29 는 비어 있다. V30 이 운영에 먼저 적용된 뒤 V29 가 들어오면 Flyway 기본 설정(`outOfOrder=false`)에서 검증 오류가 난다. 다른 작업이 V29 를 쓴다면 이 PR 보다 먼저 머지돼야 한다(조율자 머지 순서 #157 → #158).
- **운영 적용.** V30 은 허용 값을 넓히기만 하므로 기존 행(level 0·50~90)은 그대로 통과한다. 배포 뒤 runbook 체크리스트 (d) 로 `flyway_schema_history` 를 확인한다.
- **배포·롤백 순서.** API(Flyway)를 batch 보다 먼저 올린다 — batch 가 먼저 뜨면 진행률 95 이상인 동안 상태·outbox 저장이 CHECK 에 막힌다. 롤백할 때는 이전 코드가 level 95 를 읽지 못하므로 먼저 95 행을 90 으로 내린다(runbook 체크리스트 (e)).
- **배율 무관.** 95 는 진행률 기준이라 레버리지와 상관없다. "+31.2%" 는 3배일 때의 환산일 뿐이다. 진입 알림의 배율별 예약 손절가 안내는 2-B 범위다.
- **경계를 더 추가할 때.** Kotlin `BOUNDARIES` 외에 V27/V30 CHECK 와 `batch-schema.sql` 도 같이 바꿔야 한다. 셋은 자동으로 묶여 있지 않다.
