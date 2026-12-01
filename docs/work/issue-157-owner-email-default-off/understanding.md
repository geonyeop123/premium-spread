# 개발자 이해문서 — feat: #157 운영자 알림 이메일 기본값 끄기와 기존 알림 경로 재조정 (1-A)

- PR: (생성 전) · 이슈 #157 (상위 #156)
- 브랜치: `feat/issue-157-owner-email-default-off` ← `dev`
- 작성: 2026-12-01 · 문맥: warm

## 1. TL;DR
- owner 알림 18종의 기본 경로에서 메일을 모두 뺐다. 메일은 이제 채널을 켜고(`OWNER_ALERT_EMAIL_ENABLED=true`) **종류별로 `OWNER_ALERT_<KIND>_EMAIL=true` 를 명시했을 때만** 간다.
- 30일 박스 전략에 맞춰 급변·신고저·순수익률 급변 3종의 기본 Discord 를 끄고, 푸시 4종을 조정했다(판정 코드는 그대로, env 로 다시 켤 수 있다).
- 기본 구성에서 owner 알림을 받으려면 Discord 설정이 필수다. 채널이 하나도 없으면 전달·운영 알림·계좌 모니터가 시작되지 않는다(기존 동작).

## 2. 왜
- 김프 30일 박스 기준 알람 재구성(#156) 의 첫 단계다. 설계 정본은 브랜치 `docs/kimp-box-range-analysis` 의 `docs/work/kimp-box-alarm/design.md` D1·D3·D4 이고, 이 PR 은 그 결정을 구현 위치로 내린 것이다(`design.md` E1~E8).
- 기존에는 6종이 기본 메일을 보냈고, Discord 를 쓸 수 없으면 **모든 알림이 메일로 대체**됐다. `owner-alert.email.enabled` 는 미설정·빈 값도 켜짐으로 읽었다. 박스 전략에서는 분 단위 시장 잡음(1h 신고저 연 1,005회 등)이 메일로 쏟아질 수 있어 사용자가 "기본값만 끈다"를 택했다. 메일 코드와 설정 키는 남긴다(되돌릴 수 있게).
- 제약: app 모듈은 infrastructure 타입을 import 할 수 없어 같은 메일 해석 규칙이 네 벌(domain 밖 infra 2 + app 2) 존재한다. 모두 같은 규칙으로 바꿔야 한다.

## 3. 무엇을 바꿨나

| 영역 | 파일 | 변경 |
|---|---|---|
| domain | `domain/.../owneralert/OwnerAlertRouting.kt` | 18종 `defaultRoute` 를 새 표로(전부 email=false, 3종 discord null, 푸시 4종). `resolve` 메일 = `channels.email && (override.email ?: default.email)` — Discord 유무 분기 제거. `EMAIL_ONLY` 를 "메일 채널 + 전 종류 email=true override" 로 재정의(테스트·Job 기본값 전용) |
| infra | `infrastructure/batch/.../OwnerAlertChannelRequirements.kt`, `OwnerAlertProperties.kt` | `emailRequested`·`Email.resolvedEnabled()` 를 trim + `equalsIgnoreCase("true")` 일 때만 true 로 |
| app | `apps/batch/.../config/OwnerAlertDeliveryConfiguration.kt`(`OwnerAlertReadiness`), `AccountPnlMonitorConfiguration.kt` | 같은 규칙. 채널 없음 WARN 을 `account-pnl-monitor enabled but no owner alert channel ready; monitor not started` 로 |
| app | `apps/batch/src/main/resources/application.yml` | `${OWNER_ALERT_EMAIL_ENABLED:false}` + 주석 한 줄 |
| 테스트 | domain·infra·apps:batch unit, apps:batch integration | 새 기본 표 전수 단정, override 유무 대조, 끈 3종 "행 0 + 상태 저장" ↔ "override 시 Discord 1행" 짝, 읽기 규칙 경계값(미설정·빈 값·공백·` TRUE `) |
| 문서 | `docs/runbooks/account-pnl-alert.md`·`owner-market-alert.md`·`owner-ops-alert.md`·`configuration-profiles.md` | 기본값·판정식·기동 INFO 예시·체크리스트, "기본 구성에서는 Discord 설정이 필수", 메일-only 조건, 끈 3종 재활성 시 push SOUND |

Job main 코드(`OwnerMarketSignalJob`, `AccountPnlMonitorJob`, `OwnerOpsSignalJob`)는 바꾸지 않았다. 경로가 비면 `OwnerAlertRows.expand` 가 0행을 만들고 판정 상태(쿨다운)는 그대로 저장된다.

새 기본 경로 (email 은 전부 false):

| 종류 | Discord | 종류 | Discord |
|---|---|---|---|
| PROFIT | PNL/**SILENT** (HERE→) | LIQUIDATION_EASED | PNL/SILENT |
| HOURLY_REPORT | PNL/SILENT | FX_INGESTION_DELAYED | OPS/SOUND |
| MONITORING_OUTAGE | OPS/SOUND | MARKET_STREAM_DOWN | OPS/SOUND |
| MONITORING_RECOVERED | OPS/SOUND | JOB_CONSECUTIVE_FAILURES | OPS/SOUND |
| POSITION_CHANGED | PNL/**SILENT** (HERE→) | OPS_RECOVERED | OPS/SILENT |
| NET_PERCENT_SWING | **꺼짐** | PREMIUM_SWING | **꺼짐** |
| UNRECOVERED_REMINDER | PNL/SILENT | PREMIUM_THRESHOLD_CROSSED | MARKET/SOUND |
| REFERENCE_STEP | PNL/**SILENT** (SOUND→) | PREMIUM_NEW_EXTREME | **꺼짐** |
| LIQUIDATION_PROXIMITY | PNL/**HERE** (SOUND→) | DAILY_SUMMARY | MARKET/SILENT |

## 4. 설계

메일 행이 생기는 조건 (변경 후):

```mermaid
flowchart TD
  A["owner-alert.email.enabled<br/>trim == true (대소문자 무시)?"] -->|아니오: 미설정·빈 값 포함| N[메일 채널 없음 → 메일 행 0]
  A -->|예| B["notification.email.enabled == true<br/>∧ 수신 주소 있음?"]
  B -->|아니오| N
  B -->|예| C["그 종류의 OWNER_ALERT_KIND_EMAIL=true?"]
  C -->|아니오: 기본값 false| N
  C -->|예| M[메일 행 1개]
```

기동 판정 (변경 전후 공통 규칙, 입력만 바뀜):

```mermaid
flowchart LR
  E[emailEffective] --> R{하나라도 준비?}
  D["discordEffective<br/>(enabled ∧ webhook ≥1)"] --> R
  R -->|예| S[전달 Job·운영 알림·계좌 모니터 기동]
  R -->|아니오| X["기동 안 함<br/>(계좌 모니터는 WARN)"]
```

기본값만 바뀌었으므로 `OWNER_ALERT_EMAIL_ENABLED` 를 두지 않은 서버는 이제 `emailEffective = false` 다. Discord 도 없으면 오른쪽 "기동 안 함" 으로 간다.

## 5. 주요 결정과 버린 대안
- **메일 대체 규칙을 한 줄로 단순화(E2)** — 설계 문장은 "Discord 불가 시 명시적 email=true override 일 때만 메일" 이다. 기본값이 전부 false 이면 `override.email ?: default.email` 과 결과가 같아서, Discord 유무 분기를 없앴다. 대가: 나중에 누가 email=true 기본값을 다시 넣으면 Discord 가 있어도 메일이 간다 — `OwnerAlertRoutingTest` 의 "모든 종류의 기본 경로는 메일을 쓰지 않는다" 전수 테스트가 이를 막는다.
- **`EMAIL_ONLY` 재정의(E4)** — 이름을 지우는 대신 "전 종류 email=true override" 로 바꿔, 이 상수에 기대던 Job 테스트들의 의미("모든 종류가 메일만")를 보존했다. 운영 wiring 은 쓰지 않는다.
- **이메일 코드 삭제(버림)** — 정본 설계에서 사용자가 "기본값만 끄기" 를 택했다. 대가: env 몇 개로 메일이 다시 켜질 수 있고 메일 코드가 유지보수 대상으로 남는다.
- **runbook 문구 검사 스크립트(버림)** — codex 스펙 리뷰가 권했지만, 일회성 문구를 저장소 gate 로 고정하는 유지 비용이 커서 DoD AC6 을 사실별 grep 재현 명령 G1~G7(T2)로 했다(사용자 계약 승인).
- **로그 등급 변경(보류)** — 최종 리뷰에서 "메일 명시 + 수신 주소 없음" INFO 를 WARN 으로 올리자는 의견, "메일 채널만 켜고 전 종류 off" 일 때 WARN 을 내자는 의견이 나왔다. 동결 계약 밖 동작 변경이라 후속 이슈로 남겼다.

## 6. 동작 확인 방법
```bash
./gradlew :domain:test --tests 'io.premiumspread.domain.owneralert.*' --offline --no-daemon            # AC1·AC2 기본 표·대체 규칙
./gradlew :infrastructure:batch:test --tests 'io.premiumspread.infrastructure.batch.owneralert.*' --offline --no-daemon  # AC4 infra 해석
./gradlew :apps:batch:test --tests 'io.premiumspread.config.*' --offline --no-daemon                    # AC5 readiness·모니터 기동·yml
./gradlew :apps:batch:test --tests io.premiumspread.application.job.ownermarket.OwnerMarketSignalJobTest \
  --tests io.premiumspread.application.job.accountpnl.AccountPnlMonitorJobAccountAlertTest --offline --no-daemon  # AC3 끈 3종
./gradlew test architectureTest --parallel --offline --no-daemon && ./gradlew :apps:batch:integrationTest --offline --no-daemon
```
- AC3 판별력: domain `OwnerAlertRouting.kt` 만 dev 버전으로 되돌리면 위 AC3 명령이 36개 중 10개 실패한다(확인 후 원복).
- 운영 확인: 기동 INFO `owner-alert routes:` 에 `net-percent-swing=off`, `premium-swing=off`, `premium-new-extreme=off`, `liquidation-proximity=discord(PNL,HERE)` 가 보이고 `email` 이 어디에도 없어야 한다.
- 결과 기록: `docs/work/issue-157-owner-email-default-off/dod.md` (VERIFIED, 증거 로그).

## 7. 후속·리스크·함정
- **배포 영향**: 운영 env 에 `OWNER_ALERT_EMAIL_ENABLED` 가 없고 Discord 를 쓰는 서버는 배포 뒤 메일이 멈춘다(의도). Discord 도 없는 서버는 owner 알림이 통째로 시작되지 않는다 — Discord webhook 을 먼저 설정할 것.
- **메일만 켜면 아무것도 안 온다**: `OWNER_ALERT_EMAIL_ENABLED=true` 만으로는 0통이다. 종류별 `_EMAIL=true` 가 필요하다. 경고 로그는 없고 routes INFO 의 `off` 로만 보인다(후속 WARN 후보).
- **끈 3종을 다시 켤 때** `OWNER_ALERT_<KIND>_DISCORD=<target>` 만 주면 push 는 SOUND 다. 예전 PREMIUM_NEW_EXTREME 처럼 무음을 원하면 `_PUSH=silent` 도 준다.
- **규칙 사본 네 벌**: `owner-alert.email.enabled` 해석이 infra 2곳·app 2곳에 있다. 바꿀 때 모두 바꾸고 `AccountPnlMonitorWiringTest` 의 app↔infra 144조합 행렬로 확인한다.
- **기존 flake(이 PR 무관)**: `OwnerMarketSignalJobTest (m)` 의 `doesNotContain("2.50")` 가 로그 타임스탬프(`…:02.504`)와 우연히 겹쳐 한 번 실패했다. 별도 이슈 후보.
- 병렬 작업 #158 이 `docs/runbooks/account-pnl-alert.md` 를 함께 고친다. 머지 순서는 #157 → #158.
