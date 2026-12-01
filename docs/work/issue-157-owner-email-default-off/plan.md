# #157 구현 계획 (결정 수준)

- Spec: `docs/work/issue-157-owner-email-default-off/design.md` (E1~E8). 완료 기준: 같은 디렉터리 `dod.md` (FROZEN, AC1~AC6).
- 규칙: `.ai/rules/architecture.md`·`.ai/rules/testing.md`·`.ai/rules/batch.md`. Flyway 변경 없음.

## Global Constraints

- `OwnerAlertKind` 의 종류 목록·순서·key 는 바꾸지 않는다. 바꾸는 것은 `defaultRoute` 값뿐이다.
- 기본 경로 목표 표(종류 순서대로, 전부 email=false):
  PROFIT `PNL/SILENT` · HOURLY_REPORT `PNL/SILENT` · MONITORING_OUTAGE `OPS/SOUND` · MONITORING_RECOVERED `OPS/SOUND` ·
  POSITION_CHANGED `PNL/SILENT` · NET_PERCENT_SWING **discord null** · UNRECOVERED_REMINDER `PNL/SILENT` · REFERENCE_STEP `PNL/SILENT` ·
  LIQUIDATION_PROXIMITY `PNL/HERE` · LIQUIDATION_EASED `PNL/SILENT` · FX_INGESTION_DELAYED `OPS/SOUND` · MARKET_STREAM_DOWN `OPS/SOUND` ·
  JOB_CONSECUTIVE_FAILURES `OPS/SOUND` · OPS_RECOVERED `OPS/SILENT` · PREMIUM_SWING **discord null** · PREMIUM_THRESHOLD_CROSSED `MARKET/SOUND` ·
  PREMIUM_NEW_EXTREME **discord null** · DAILY_SUMMARY `MARKET/SILENT`
- `owner-alert.email.enabled` 해석: `trim` 후 `equalsIgnoreCase("true")` 일 때만 켜짐. 미설정·빈 값·공백·그 밖 = 꺼짐.
  `notification.email.enabled`(SMTP) 해석은 바꾸지 않는다(trim 없음).
- 계좌 모니터 채널 없음 WARN 문구(정확히): `account-pnl-monitor enabled but no owner alert channel ready; monitor not started`
- 테스트 fixture 주소는 `example.test` 만 쓴다. 고정 `Clock`. `@Disabled` 금지.
- 커밋 메시지: `<type>: <subject>` + 한글 bullet 본문. `Co-Authored-By` 넣지 않는다.

## Task 1: domain 기본 경로 표와 메일 대체 규칙 (AC1·AC2)

- 파일: `domain/src/main/kotlin/io/premiumspread/domain/owneralert/OwnerAlertRouting.kt`,
  테스트 `domain/src/test/kotlin/io/premiumspread/domain/owneralert/OwnerAlertRoutingTest.kt`·`OwnerAccountAlertKindTest.kt`·`OwnerMarketAlertKindTest.kt`·`OwnerOpsAlertKindTest.kt`
- 결정
  - E1·E5·E6: `defaultRoute` 를 Global Constraints 표대로.
  - E2: `resolve` 의 메일 = `channels.email && (override.email ?: default.email)`. Discord 가용 여부 분기와 그 주석(사용자 확정 D1 "메일로 간다")을 없애고, 새 규칙(명시적 email=true 일 때만, #157 D1)을 주석 한 줄로.
  - E4: `EMAIL_ONLY` = `OwnerAlertRouting(OwnerAlertChannels(email = true, discord = false), OwnerAlertKind.entries.associateWith { OwnerAlertRouteOverride(email = true) })`. KDoc: 메일만, 모든 종류 email=true 명시 — 테스트·Job 생성자 기본값용, 운영 wiring 은 쓰지 않는다.
  - 공개 시그니처 변화 없음.
- 테스트 (RED 먼저)
  - `종류 목록과 기본 경로는 설계 표와 같다` — 표 전체(18종)를 단정하도록 확장.
  - 신규 `모든 종류의 기본 경로는 메일을 쓰지 않는다` — `entries.forEach { defaultRoute.email == false }`.
  - `메일과 Discord 를 모두 쓰면 기본 표대로` — 전 종류 `resolve == defaultRoute` 유지.
  - `Discord 가 없으면 메일이 유일한 채널이라 … 메일로 간다` → 교체: `Discord 가 없고 override 가 없으면 메일 행이 없다` (emailOnly 채널, 전 종류 `(false, null)`).
  - 신규 `Discord 가 없을 때 같은 종류에 email=true override 만 주면 메일로 간다` — 같은 채널·같은 종류에서 override 유무로 결과가 갈림을 한 테스트에서 단정.
  - 신규 `메일과 Discord 를 모두 쓸 때 email=true override 면 메일도 간다`.
  - `EMAIL_ONLY 는 모든 종류가 메일만` 유지(전 종류 `(true, null)`).
  - Kind 별 테스트 3개는 새 기본값으로 기대값만 갱신.
- 검증: `./gradlew :domain:test --tests 'io.premiumspread.domain.owneralert.*' --offline --no-daemon`
- 주의: 이 태스크 뒤 apps:batch 테스트 일부가 새 기본값 때문에 실패한다. Task 3·4 가 고친다. 이 태스크는 domain 만 초록이면 된다.

## Task 2: infrastructure:batch 메일 채널 판정 (AC4)

- 파일: `infrastructure/batch/src/main/kotlin/io/premiumspread/infrastructure/batch/owneralert/OwnerAlertChannelRequirements.kt`·`OwnerAlertProperties.kt`,
  테스트 같은 패키지 `OwnerAlertChannelRequirementsTest`·`OwnerAlertChannelConfigurationTest`·`OwnerAlertPropertiesTest`
- 결정: `emailRequested` 와 `Email.resolvedEnabled()` 를 Global Constraints 해석으로. KDoc 의 "비었으면 true" 를 고친다.
- 테스트 (RED 먼저)
  - `OwnerAlertChannelRequirementsTest` 메일 판정 표: (미설정, smtp true) → false, ("", true) → false, ("  ", true) → false, (" TRUE ", true) → true, ("true", true) → true, ("false", true) → false, ("true", false) → false. 메일 채널만 기대하던 행렬 행은 `owner-alert.email.enabled=true` 를 명시.
  - `OwnerAlertPropertiesTest`: `Email(null)`·`Email("")`·`Email(" ")`·`Email("false")` → false, `Email("true")`·`Email(" TRUE ")` → true.
  - `OwnerAlertChannelConfigurationTest`: SMTP·수신 주소만 있고 email 미설정 → 채널 bean 없음. `owner-alert.email.enabled=true` 를 더하면 메일 sender 와 `OwnerAlertChannels(email = true, discord = false)`.
- 검증: `./gradlew :infrastructure:batch:test --tests 'io.premiumspread.infrastructure.batch.owneralert.*' --offline --no-daemon`, 이어서 `./gradlew :infrastructure:batch:test --offline --no-daemon`

## Task 3: apps:batch 기동 조건·readiness·yml (AC5)

- 파일: `apps/batch/src/main/kotlin/io/premiumspread/config/OwnerAlertDeliveryConfiguration.kt`(`OwnerAlertReadiness.ready`), `AccountPnlMonitorConfiguration.kt`(`AccountPnlMonitorEnabledCondition` 의 emailRequested·5단계 WARN 문구·KDoc), `apps/batch/src/main/resources/application.yml`(`OWNER_ALERT_EMAIL_ENABLED:false`, 위 주석에 "기본 꺼짐 — 받으려면 Discord 또는 메일+종류별 email=true" 한 줄),
  테스트 `apps/batch/src/test/kotlin/io/premiumspread/config/` 의 `OwnerAlertDeliveryWiringTest`·`AccountPnlMonitorWiringTest`·`OwnerAlertYamlContractTest` 와 메일 기본 켜짐에 기대던 다른 `*WiringTest`
- 결정: 두 조건의 emailRequested 를 Global Constraints 해석으로. WARN 문구는 Global Constraints 의 정확한 문자열.
- 테스트 (RED 먼저)
  - `OwnerAlertDeliveryWiringTest` 행렬 기대식 `emailEffective = emailRequest == "true" && smtp` (입력에 `""`·`"true"`·`"false"` 와 미설정 포함). 메일 채널 시나리오(b 등)는 `owner-alert.email.enabled=true` 명시.
  - `AccountPnlMonitorWiringTest`: 신규 `메일 요청이 없으면 SMTP 와 수신 주소가 있어도 Discord 없이는 Job 0개이고 채널 없음 WARN` (새 문구 단정), 신규 `owner-alert.email.enabled=true 면 메일만으로 Job 1개`. 기존 `메일이 비활성이면 …` 의 WARN 단정을 새 문구로. 메일로 Job 을 띄우던 공용 `enabledProps` 에 `owner-alert.email.enabled=true` 를 더한다.
  - `OwnerAlertYamlContractTest`: 신규 단정 — yml 의 `owner-alert.email.enabled` 값이 `${OWNER_ALERT_EMAIL_ENABLED:false}`.
- 검증: `./gradlew :apps:batch:test --tests 'io.premiumspread.config.*' --offline --no-daemon`

## Task 4: apps:batch Job 의 끈 3종과 새 기본값 반영 (AC3)

- 파일(테스트만, main 변경 없음이 기대값): `apps/batch/src/test/kotlin/io/premiumspread/application/job/ownermarket/OwnerMarketSignalJobTest.kt`, `.../accountpnl/AccountPnlMonitorJobAccountAlertTest.kt`·`AccountPnlMonitorJobOwnerAlertTest.kt`, `.../ownerops/OwnerOpsSignalJobTest.kt`, 그 밖에 `./gradlew :apps:batch:test` 에서 새 기본값 때문에 깨지는 테스트, `apps/batch/src/integrationTest/.../OwnerAlertDiscordLayoutIntegrationTest.kt`(기본 경로에 기대면)
- 결정: Job main 코드는 바꾸지 않는다(경로가 비면 `OwnerAlertRows.expand` 가 0행, 상태는 그대로 저장). main 을 바꿔야 한다고 판단되면 멈추고 보고한다.
- 테스트
  - `OwnerMarketSignalJobTest` (b): 메일+Discord 라우팅·override 없음에서 급등 → enqueue 행 0개, 상태 `swing-up` 저장. 신규 (b') 같은 시나리오 + `PREMIUM_SWING` override `discordTarget = MARKET` → Discord `MARKET/SOUND` 1행.
  - (d): 24h 신고가 → `PREMIUM_NEW_EXTREME` 행 0개, 상태 2개 저장. 신규 (d') override `discordTarget = MARKET` → Discord 1행(push 는 override 없으면 SOUND).
  - (f): 일일 요약은 이제 Discord 1행(메일 없음).
  - `AccountPnlMonitorJobAccountAlertTest` `같은 시간 안에 0_5퍼센트p 움직이면 …`: 기본 경로에서 NET_PERCENT_SWING 행 0개 + 상태 저장, 신규 override `discordTarget = PNL` → Discord 1행. POSITION_CHANGED 단정은 메일 없음·`PNL/SILENT` 로.
  - 그 밖 깨지는 테스트는 새 기본값(Global Constraints 표)에 맞게 기대값만 갱신. 테스트 이름이 옛 값을 말하면 이름도 고친다.
- 검증: `./gradlew :apps:batch:test --offline --no-daemon`, `./gradlew :apps:batch:integrationTest --offline --no-daemon` (Docker 필요. 다른 세션과 경합하면 모듈 단독 재실행으로 가린다)

## Task 5: runbook (AC6)

- 파일: `docs/runbooks/account-pnl-alert.md`·`owner-market-alert.md`·`owner-ops-alert.md`·`configuration-profiles.md`
- 결정: design E8 의 (1)~(5) 를 적는다. dod `AC6 재현 명령` G1~G7 이 통과하도록 다음 문구를 그대로 쓴다 — `기본 구성에서는 Discord 설정이 필수`, `_PUSH` 를 `주지 않으면 SOUND`, 메일-only 조건 행에 `OWNER_ALERT_EMAIL_ENABLED=true`·`NOTIFICATION_EMAIL_ENABLED=true`·`ACCOUNT_PNL_ALERT_RECIPIENT`·`OWNER_ALERT_<KIND>_EMAIL=true`(또는 `{KIND}`) 를 함께. `owner-market-alert.md` 의 "Discord 가 꺼져 있으면(기본) 4종 모두 메일" 단락·메일 상한 표·기동 INFO 예시·체크리스트 (a) 를 새 기본값으로. `owner-ops-alert.md:68` 판정식. `configuration-profiles.md` 표에 owner 알림 채널 행 1개(`owner-alert.email.enabled` 기본 false, 채널이 없으면 owner 알림 미기동).
  `account-pnl-alert.md` 는 병렬 작업 #158 도 고친다 — 강제청산 근접 단계 서술은 건드리지 않는다.
- 검증: dod G1~G7 각각, `bash docs/check-documentation.sh`
