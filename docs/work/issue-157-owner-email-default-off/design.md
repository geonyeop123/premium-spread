# #157 운영자 알림 이메일 기본값 끄기와 기존 알림 경로 재조정 (1-A) — 설계

- 이슈: #157 (상위 #156). 트랙: feature-track **L**(domain·infrastructure:batch·apps:batch 3모듈)
- 설계 정본: 브랜치 `docs/kimp-box-range-analysis` 의 `docs/work/kimp-box-alarm/design.md` D1·D3·D4. 이 문서는 그 결정을
  구현 위치로 내린 것만 적는다. 브레인스토밍은 이슈 지시대로 생략했다.

## 1. 착수 시 사실 재확인 (정본 §1 S1~S5)

| # | 정본 서술 | 2026-12-01 dev `e891c38` 확인 |
|---|---|---|
| S1 | 기본 경로 enum 한 곳, email=true 6종 | 같음 — `OwnerAlertRouting.kt:21-38` |
| S2 | Discord 불가면 명시적 email=false 없으면 메일 대체 | 같음 — `OwnerAlertRouting.kt:84` |
| S3 | `owner-alert.email.enabled` 기본 true, 빈 값 true | 같음 — `application.yml:127`, `OwnerAlertDeliveryConfiguration.kt:80-81`. **추가 발견**: 같은 규칙이 `OwnerAlertChannelRequirements.emailRequested`(infrastructure:batch)와 `AccountPnlMonitorEnabledCondition`(apps:batch)에도 따로 있다 |
| S4 | 채널이 하나도 없으면 기동 실패 없이 전달·운영 알림을 시작하지 않고 로그만 | 같음 — `OwnerAlertDeliveryConfiguration.kt:90-107`. 계좌 모니터도 같다(`AccountPnlMonitorConfiguration.kt:104-108`) |
| S5 | default discord=null 이어도 env `discordTarget` 으로 다시 켬 | 같음 — `OwnerAlertRouting.kt:74-78`. 이때 push 는 override 가 없으면 SOUND |

달라진 사실이 없어 D1·D3·D4 를 그대로 따른다.

## 2. 결정

| ID | 결정 | 근거 |
|---|---|---|
| E1 | `OwnerAlertKind` 18종 기본 경로 email 을 전부 false 로 한다 | D1 |
| E2 | `OwnerAlertRouting.resolve` 의 메일 판정을 `channels.email && (override.email ?: default.email)` 로 단순화한다. Discord 가용 여부에 따른 분기를 없앤다. 기본값이 전부 false 이므로 결과는 "명시적 email=true override 가 있을 때만 메일"(D1 대체 규칙)과 같다. 기본값 email=false 불변식은 E1 의 전수 테스트가 지킨다 | D1. Discord 유무로 같은 설정의 메일 여부가 갈리는 분기를 남길 이유가 없다 |
| E3 | `owner-alert.email.enabled` 해석을 "trim 후 equalsIgnoreCase(true) 일 때만 켜짐"(미설정·빈 값·그 밖 = 꺼짐)으로 바꾼다. 같은 규칙을 가진 네 곳(infra `OwnerAlertChannelRequirements.emailRequested`·`OwnerAlertProperties.Email.resolvedEnabled`, app `OwnerAlertReadiness.ready`·`AccountPnlMonitorEnabledCondition`)을 모두 바꾼다. `application.yml` 은 `${OWNER_ALERT_EMAIL_ENABLED:false}` | D1. app 은 infra 를 import 할 수 없어 규칙이 여러 벌이다(기존 구조, `AccountPnlMonitorWiringTest` 가 일치를 고정). `Email.resolvedEnabled` 는 현재 호출처가 없지만 "조건과 같은 규칙"을 주석으로 약속하므로 같이 바꾼다(codex 스펙 리뷰 #2) |
| E4 | `OwnerAlertRouting.EMAIL_ONLY` 를 "메일 채널만 있고 모든 종류에 email=true override" 로 재정의한다. 운영 wiring 은 이 값을 쓰지 않는다(`AccountPnlMonitorJob` 생성자 기본값과 테스트만). 이름이 뜻하는 "모든 종류가 메일만" 을 유지해 테스트 의미를 보존한다 | E2 이후 기존 정의(override 없음)는 아무 행도 만들지 않아 이름과 어긋난다 |
| E5 | PREMIUM_SWING·PREMIUM_NEW_EXTREME·NET_PERCENT_SWING 의 default discord 를 null 로 한다. 판정·상태 저장 코드는 그대로 둔다(경로가 비면 outbox 행만 0개) | D3 |
| E6 | 푸시: POSITION_CHANGED HERE→SILENT, PROFIT HERE→SILENT, REFERENCE_STEP SOUND→SILENT, LIQUIDATION_PROXIMITY SOUND→HERE | D4 |
| E7 | 계좌 모니터의 "채널 없음" WARN 문구를 `account-pnl-monitor enabled but no owner alert channel ready; monitor not started` 로 바꾼다 | 기본값이 바뀌면 Discord 미설정이 주원인인데 기존 문구("email disabled")가 원인을 메일로 가리킨다 |
| E8 | runbook(`owner-market-alert.md`·`account-pnl-alert.md`·`configuration-profiles.md`·`owner-ops-alert.md`)의 기본값·판정식 서술을 바꾼다. 적을 사실: (1) `OWNER_ALERT_EMAIL_ENABLED` 기본 `false`, `true`(대소문자·앞뒤 공백 무관)일 때만 켜짐. (2) **기본 구성에서는 Discord 설정이 필수**다 — 채널이 하나도 준비되지 않으면 owner 알림 전달·운영 알림·계좌 모니터가 시작되지 않는다(S4). (3) 예외로 메일만 쓰는 구성은 `OWNER_ALERT_EMAIL_ENABLED=true` + `NOTIFICATION_EMAIL_ENABLED=true` + `ACCOUNT_PNL_ALERT_RECIPIENT` + 받을 종류마다 `OWNER_ALERT_<KIND>_EMAIL=true` 가 모두 있어야 한다(override 가 없으면 메일 행 0개). (4) 끈 3종을 `OWNER_ALERT_<KIND>_DISCORD` 로 다시 켤 때 `_PUSH` 를 주지 않으면 SOUND 다. (5) 기동 INFO `owner-alert routes:` 예시와 종류별 기본 표를 새 기본값으로 | 이슈 범위. `owner-ops-alert.md` 는 이슈 목록에 없지만 같은 판정식을 서술해 함께 고치지 않으면 틀린 문서가 된다. (2)(3) 의 한정은 codex 스펙 리뷰 #1 |

## 3. 결과로 생기는 동작 (주의)

- 메일 채널만 켜고(`OWNER_ALERT_EMAIL_ENABLED=true`) 종류별 email override 를 주지 않으면 readiness 는 통과하지만 메일 행은 0개다.
  D1 의 직접 결과이며 runbook 에 적는다.
- 운영 env 에 `OWNER_ALERT_EMAIL_ENABLED` 가 없고 Discord 가 켜진 운영 서버는 배포 뒤 메일이 멈춘다(의도). Discord 도 없는 서버는
  owner 알림 전달·운영 알림·계좌 모니터가 시작되지 않는다(S4, 기존 동작).

## 4. 범위 밖

회원 구독 메일(`notification.email.*`), 새 알림 종류, 메일 코드·설정 키 삭제, Flyway(예약 V29 는 쓰지 않는다).

## 5. 리뷰 이력

| 차수 | 지적 | 판정 | 반영 |
|---|---|---|---|
| codex 스펙 1차 #1 (high) | "Discord 필수" runbook 문구가 메일-only 경로(채널+종류별 override)와 모순 | ACCEPT | E8 (2)(3): "기본 구성에서는" 으로 한정, 메일-only 필요 조건 명시. AC6 G2·G4 |
| codex 스펙 1차 #2 (medium) | `OwnerAlertProperties.Email.resolvedEnabled()` 도 같은 키를 "빈 값 true" 로 해석 | ACCEPT — 호출처 없음 확인, 주석이 조건과 같은 규칙을 약속 | E3 대상 4곳, AC4 |
| codex 스펙 1차 #3 (medium) | AC6 grep 이 E8 의 핵심 사실을 판별하지 못함, 문서 검사 스크립트 권고 | 부분 ACCEPT — 사실별 재현 명령 G1~G7 로 확장. 스크립트 신설은 Claude 결정으로 보류(dod 강등 사유) | dod AC6 |
