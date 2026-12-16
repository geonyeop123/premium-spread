---
feature: batch Job 실행 정책(알림 억제·zone·FX 주입) · 테스트 전용 경로 제거 · 중복 통합 · 테스트 정리
slug: issue-220-batch-job-policy
status: FROZEN
frozen_at: 2026-12-16 (코디네이터 승인 msg_34e69e779169)
verdict_commit: 8b1fca544aebdb8de0428db231fc8171a93ea23c
source: https://github.com/geonyeop123/premium-spread/issues/220
---

## 범위

**포함** (design.md D1~D18)

- `JobExecutor` 실패 알림 중복 억제와 복구 알림(D1)
- `AccountPnlMonitorJob` zone 주입, `zone`·`hourlyReportEnabled` 생성자 기본값 제거, `accountAlerts` non-null(D2)
- `AccountPnlMonitorJob`·`AccountRealizedPnlJob` FX pair 를 `BatchMarketProvider` 에서 읽기(D3)
- yml 박스 주석(D4), bare `scheduling.enabled` 제거(D5), trigger 검증 누락 보완(D6)
- 테스트 전용 경로 삭제 7건(§2)
- `isCancellation` 1벌(D9), lock 기본값 1곳(D10), WebSocket client·ingestion 공통부(D11), 10초 신선도 상수(D12), `OwnerMarketSignalJob` 회차당 1회 읽기·분할(D13)
- sleep→latch/await(D14), Scheduler E2E 이름(D15), 고정 Clock(D16), `MutableClock` 1벌(D17), assert 없는 테스트(D18)

**제외** *(scope creep 차단선)*

- `infrastructure/batch/.../cache/**`(#221), `PremiumService.kt`(#219), domain 의 그 밖의 파일(#218·#219). domain 은 Q1 의 2건(`domain/job/Cancellation.kt` 신설, `domain/market/MarketPorts.kt` 의 `MarketTickerStream`·`TickerSink` 삭제)만
- 알림 cooldown 을 운영 property 로 노출하는 것, 알림 억제 상태의 Redis/DB 영속화
- lock 기본값 **값** 변경, 신선도 10초 **값** 변경, 스케줄 키 이름 변경(Q2 대안이 승인되지 않는 한)
- `WebSocketConnectionManager` 동작 변경(테스트만 고친다), mock 서버 메시지 간격용 sleep(:273, :302)
- web, api, 다른 모듈의 `MutableClock`

## 기존 gate 조사

| 찾아본 것 | 있었나 | 쓸 수 있나 |
|---|---|---|
| architecture test | 있음 — root `architectureTest`(모듈 의존·import·bytecode 경계, `architecture-tests/`) | 회귀 방어선 R1. 이번 기준의 "1벌" 검사는 `architecture-tests/` 가 이 이슈의 맡는 파일 밖이라 넣지 않는다 |
| lint 규칙 | 있음 — ktlint·detekt (`.github/workflows/quality-gate.yml`, `ci/bootstrap-quality-tools.sh`) | 회귀 방어선 R2 |
| custom gradle task | 있음 — `:apps:batch:integrationTest`(MySQL·Redis Testcontainers, `BatchIntegrationTestBase`), `harnessCheck`, `docs/check-documentation.sh`, `verifyTestIsolationPolicy` | integrationTest 를 AC11 에 쓴다. 문서 검사는 문서 최신화 뒤 회귀 방어선 R3 |
| 기존 계약 테스트 | 있음 — `BatchConfigurationContractTest`(BatchSchedulingProperties), `BatchJobPropertiesTest`, `AccountPnlMonitorWiringTest`, `AccountRealizedPnlWiringTest`, `SchedulingDisabledContextTest`, `ThinSchedulerTest`, `JobExecutorTest`, `WebSocketClientShutdownTest` | AC2~AC6 의 검증 수단으로 확장한다 |
| CI job | 있음 — `quality-gate.yml`(test·architectureTest·integrationTest·harness·문서 검사) | PR 에서 같은 gate 가 다시 돈다 |

## 수용기준

| # | 수용기준 (관찰 가능) | 근거 | 출처 | 티어 | 검증 수단 | 검증 명령 | 통과 조건 |
|---|---|---|---|---|---|---|---|
| AC1 | 같은 JobId 가 같은 예외 클래스로 cooldown(10분) 안에 N(=5)회 연속 실패하면 `OperatorAlert.send` 가 `BATCH_JOB_FAILED` 로 1회 호출되고, 그 뒤 성공 1회에 `BATCH_JOB_RECOVERED`(INFO) 가 1회 호출된다. 같은 streak 안에서 다른 예외 클래스의 첫 실패는 1회 더 알리고, cooldown 이 지난 같은 원인 실패는 1회 더 알린다. `Skipped` 결과는 streak 을 시작·종료하지 않는다. 서로 다른 JobId 의 streak 은 독립이다. `JobExecutor` 경로에서: timeout 회차는 `BATCH_JOB_FAILED` 1회를 내고 다음 회차 Success 가 `BATCH_JOB_RECOVERED` 1회를 낸다. 종료 신호(root `ContextClosedEvent`) 뒤 끝난 Success·Failure 는 어떤 알림도 내지 않는다 | 이슈 완료 기준 "같은 원인 연속 실패 N회 → 알림 1회, 복구 → 알림 1회" + 정해진 것 "JobId와 원인 유형 기준 cooldown, 시작·복구 시 알림" | `요구` | T1 | `신규테스트` `io.premiumspread.application.common.JobFailureAlertPolicyTest`, `io.premiumspread.application.common.JobExecutorTest`(억제·복구 케이스 추가) | `./gradlew :apps:batch:test --tests 'io.premiumspread.application.common.JobFailureAlertPolicyTest' --tests 'io.premiumspread.application.common.JobExecutorTest' --offline --no-daemon` | exit 0 |
| AC2 | `aggregation.zone=UTC`·`batch.scheduling.zone=UTC`(두 키는 `BatchZoneConsistencyValidator` 가 같기를 강제한다), `batch.market.fx-base=EUR`, `fx-quote=KRW` 로 띄운 설정에서 `AccountPnlMonitorJob` bean 의 zone 이 UTC 이고 FX 조회가 `findLatest(EUR, KRW)` 로 나간다. `AccountPnlMonitorJob` 기본 생성자 파라미터 중 `zone`·`hourlyReportEnabled`·`accountAlerts` 는 optional 이 아니고 `accountAlerts` 타입은 non-null 이다 | 정해진 것 "zone 주입, hourlyReportEnabled 기본값 제거, FX pair 설정, accountAlerts==null 분기 삭제" | `요구` | T1 | `신규테스트` `io.premiumspread.config.AccountPnlMonitorWiringTest`(zone·FX·생성자 케이스), `io.premiumspread.application.job.accountpnl.AccountPnlMonitorJobTest`(FX pair 케이스) | `./gradlew :apps:batch:test --tests 'io.premiumspread.config.AccountPnlMonitorWiringTest' --tests 'io.premiumspread.application.job.accountpnl.AccountPnlMonitorJobTest' --offline --no-daemon` | exit 0 |
| AC3 | `AccountRealizedPnlJob` 이 `BatchMarketProvider` 의 fxBase/fxQuote(EUR/KRW 로 준 경우)로 `findLatest` 를 호출한다. `AccountRealizedPnlConfiguration` 은 `OwnerAlertRouting` bean 이 없으면 Job bean 을 만들지 못하고(context 실패), companion 에 `NO_CHANNEL_ROUTING` 이 없다 | 정해진 것 "FX pair 설정", "NO_CHANNEL_ROUTING 삭제" | `요구` | T1 | `신규테스트` `io.premiumspread.application.job.accountpnl.AccountRealizedPnlJobTest`(FX pair 케이스), `io.premiumspread.config.AccountRealizedPnlWiringTest`(routing 케이스) | `./gradlew :apps:batch:test --tests 'io.premiumspread.application.job.accountpnl.AccountRealizedPnlJobTest' --tests 'io.premiumspread.config.AccountRealizedPnlWiringTest' --offline --no-daemon` | exit 0 |
| AC4 | (a) `scheduling.enabled=false` 만 준 context 에는 스케줄러 bean 이 **있고**, `batch.scheduling.enabled=false` 를 준 context 에는 없다(apps 스케줄러, infra owner-alert 채널, account-pnl adapter 설정 3곳). (b) `batch.scheduling.account-pnl-monitor.fixed-rate=0s` 또는 `account-realized-pnl.fixed-rate=0s` 이면 `BatchSchedulingProperties` 바인딩이 실패한다. (c) apps 의 모든 `@Scheduled` placeholder 키가 `BatchSchedulingProperties` 필드 또는 소유 properties(poll·scrub·retention 3개)에 매핑되고, 매핑된 키에 0 을 주면 바인딩이 실패한다 | 정해진 것 "bare scheduling.enabled 정리", "빠진 trigger 검증 추가". (c) 의 방식은 Q2 | `요구` | T1 | `신규테스트` `io.premiumspread.interfaces.scheduling.SchedulingDisabledContextTest`, `io.premiumspread.config.BatchConfigurationContractTest`, `io.premiumspread.interfaces.scheduling.ScheduledTriggerValidationContractTest`, `io.premiumspread.infrastructure.batch.owneralert.OwnerAlertChannelConfigurationTest` | `./gradlew :apps:batch:test --tests 'io.premiumspread.interfaces.scheduling.*' --tests 'io.premiumspread.config.BatchConfigurationContractTest' :infrastructure:batch:test --tests 'io.premiumspread.infrastructure.batch.owneralert.OwnerAlertChannelConfigurationTest' --offline --no-daemon` | exit 0 |
| AC5 | 리플렉션으로 확인했을 때 다음이 없다: `AggregationJob` 클래스, `NotificationDeliveryTransactionService.scrubSentPii`·`redriveFailed`, `ExchangeRateClient.fetchConfiguredRate`, `ExchangeRateClientProperties.base`·`quote`, `OwnerAlertProperties.isAnyConfigured`, Binance/Bithumb WebSocket client 의 `start(TickerSink)` 와 `externalSink` 필드, `AccountRealizedPnlConfiguration.NO_CHANNEL_ROUTING`. `application.yml` 에 `exchange-rate.base`·`exchange-rate.quote` 키가 없다. `ExchangeRateClientTest` 는 `fetch(base, quote)` 로 통과한다 | 정해진 것 "삭제 (운영 사용 0, 테스트만 사용)" | `요구` | T1 | `신규테스트` `io.premiumspread.TestOnlyPathRemovalTest`(apps/batch test), `io.premiumspread.infrastructure.batch.exchange.ExchangeRateClientTest` | `./gradlew :apps:batch:test --tests 'io.premiumspread.TestOnlyPathRemovalTest' :infrastructure:batch:test --tests 'io.premiumspread.infrastructure.batch.exchange.ExchangeRateClientTest' --offline --no-daemon` | exit 0 |
| AC6 | `batch.jobs.*` 를 하나도 주지 않고 `application.yml` 로 바인딩한 `BatchJobProperties.get(jobId)` 가 20개 JobId 전부에서 `DefaultJobConfigProvider.get(jobId)` 와 같다. `FX_JOB_LEASE=40s`·`FX_JOB_LOCK_KEY=lock:fx2` 처럼 env 로 준 override 는 그 필드만 바꾸고 나머지 필드는 `DefaultJobConfigProvider` 값이다(승인 조건 1: env 를 비웠을 때와 설정했을 때 각각의 실효값이 변경 전과 같다). `BatchJobProperties` 소스와 yml `batch.jobs` 블록에 lease·timeout 숫자 기본값이 없다 | 정해진 것 "Job lock 기본값을 한 곳에서 정의" | `요구` | T1 | `신규테스트` `io.premiumspread.config.BatchJobPropertiesTest` | `./gradlew :apps:batch:test --tests 'io.premiumspread.config.BatchJobPropertiesTest' --offline --no-daemon` | exit 0 |
| AC7 | 박스 신호·hourly·summary 가 모두 평가되는 회차에서 `OwnerMarketSignalJob.evaluate()` 1회가 `AccountPnlLatestStore.find()` 를 정확히 1회, `AccountOpenEpisodeReadPort.findOpenEpisode()` 를 정확히 1회 호출한다. `find()` 가 예외를 내면 박스 관측은 null 로 진행하고 hourly·summary 결정은 보류된다(기존 의미) | 정해진 것 "회차당 한 번만 읽게, 함수 분할" | `요구` | T1 | `신규테스트` `io.premiumspread.application.job.ownermarket.OwnerMarketSignalJobTest`(읽기 횟수·실패 의미 케이스) | `./gradlew :apps:batch:test --tests 'io.premiumspread.application.job.ownermarket.OwnerMarketSignalJobTest' --offline --no-daemon` | exit 0 |
| AC8 | 하나로 모은 `isCancellation` 이 (a) 체인 어디든 `InterruptedException`/`CancellationException` 이 있으면 true, (b) 없으면 false, (c) 2개 이상 원소의 cause 순환에서 끝나고 false, (d) 깊이 16 을 넘는 위치의 취소 예외는 false 를 낸다. `DiscordWebhookSenderAdapterTest` 의 기존 순환 케이스가 통과한다 | 정해진 것 "isCancellation 8벌을 하나로, 의미 차이 확인" | `요구` | T1 | `신규테스트` `io.premiumspread.domain.job.CancellationTest`(Q1 대안이면 apps `io.premiumspread.application.common.CancellationTest`·infra 동명 테스트), `io.premiumspread.infrastructure.batch.notification.DiscordWebhookSenderAdapterTest` | `./gradlew :domain:test --tests 'io.premiumspread.domain.job.CancellationTest' :infrastructure:batch:test --tests 'io.premiumspread.infrastructure.batch.notification.DiscordWebhookSenderAdapterTest' --offline --no-daemon` | exit 0 |
| AC9 | 중복·잔재 카운트가 아래 "AC9 재현 명령" 표의 기대값과 같다(isCancellation 정의 1, `class MutableClock` 1, 10초 리터럴 3곳 0, bare `${scheduling.enabled` 0, client·ingestion 파일의 공통부 0, 대상 4개 테스트의 `Instant.now()` 0, 대상 2개 테스트의 대기용 sleep 0, `scheduler/` 디렉터리 없음, `NotificationDeliveryPropertiesTest` "default timing relation is valid" 에 assert 있음) | 정해진 것 "중복 통합", "테스트" 항목 | `요구` | T2 | 아래 표의 grep 명령(재현 가능, 기대 출력 명시) | AC9 재현 명령 표 | 표의 기대값과 일치 |
| AC10 | `origin/dev` 대비 이 브랜치 diff 의 추가 줄에 `Thread.sleep(`·`.sleep(`·`delay(` 가 0건이다 | 이슈 완료 기준 "신규 고정 sleep 0건" | `요구` | T2 | git diff 재현 명령 | `git diff origin/dev...HEAD -U0 -- apps/batch infrastructure/batch domain` 출력에서 `^\+.*(sleep\(|delay\()` 매치 0 | 0건 |
| AC11 | 이름을 바꾼 Job 통합 테스트 4개(`io.premiumspread.application.job.FxIngestionJobIntegrationTest`, `PremiumRealtimeJobIntegrationTest`, `PremiumAggregationJobIntegrationTest`, `TickerAggregationJobIntegrationTest`)와 sleep·Clock 을 고친 `DuplicateJobLockIntegrationTest`, `DurableNotificationDeliveryIntegrationTest`, `NotificationDisabledIntegrationTest`, `WebSocketConnectionManagerRegressionTest`(:114 단언이 정확한 횟수) 가 통과한다 | 정해진 것 "테스트" 항목 — 고친 테스트가 실제로 돈다 | `요구` | T1 | `기존` task + 바뀐 테스트 FQN 필터 (gradle 은 필터에 맞는 테스트가 없으면 실패한다) | `./gradlew :apps:batch:integrationTest --tests 'io.premiumspread.application.job.*JobIntegrationTest' --tests 'io.premiumspread.application.common.DuplicateJobLockIntegrationTest' --tests 'io.premiumspread.application.notification.*' :infrastructure:batch:test --tests 'io.premiumspread.infrastructure.batch.websocket.WebSocketConnectionManagerRegressionTest' --offline --no-daemon` | exit 0 |
| AC12 | 이슈 검증 명령이 통과한다 | 이슈 완료 기준 | `요구` | T1 | `기존` gradle task 조합(단일 Gradle 호출) | `./gradlew test architectureTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon` | exit 0 |

### AC9 재현 명령

작업 트리 루트에서 한 줄씩 독립 실행한다. 기준선은 2026-12-16 dev(9a9e84b8) 에서 실행한 값이다.

| # | 명령 | 기준선 | 기대 |
|---|---|---|---|
| 9a | `grep -rnE "fun (Throwable\.)?isCancellation\(" apps/batch/src/main infrastructure/batch/src/main domain/src/main` | 8줄 | 1줄 (Q1 대안이면 2줄) |
| 9b | `grep -rnE "class MutableClock" apps/batch/src infrastructure/batch/src` | 12줄 | 1줄 (`infrastructure/batch/src/testFixtures/...`) |
| 9c | `grep -n "ofSeconds(10)" apps/batch/src/main/kotlin/io/premiumspread/application/job/ticker/TickerFlushJobs.kt apps/batch/src/main/kotlin/io/premiumspread/application/job/accountpnl/AccountPnlMonitorJob.kt apps/batch/src/main/kotlin/io/premiumspread/config/TradePreparationEvaluationProperties.kt` | 3줄 | 0줄 |
| 9d | `grep -rnF '${scheduling.enabled' apps/batch/src infrastructure/batch/src` | 3줄 | 0줄 |
| 9e | `grep -lE "recordParseError\|ContextClosedEvent\|AtomicReference\|sendCritical" infrastructure/batch/src/main/kotlin/io/premiumspread/infrastructure/batch/exchange/binance/BinanceWebSocketClient.kt infrastructure/batch/src/main/kotlin/io/premiumspread/infrastructure/batch/exchange/bithumb/BithumbWebSocketClient.kt infrastructure/batch/src/main/kotlin/io/premiumspread/infrastructure/batch/ingestion/binance/BinanceTickerIngestion.kt infrastructure/batch/src/main/kotlin/io/premiumspread/infrastructure/batch/ingestion/bithumb/BithumbTickerIngestion.kt` | 4개 파일 | 출력 없음 |
| 9f | `grep -n "Instant.now()" apps/batch/src/integrationTest/kotlin/io/premiumspread/application/job/PremiumRealtimeJobIntegrationTest.kt apps/batch/src/integrationTest/kotlin/io/premiumspread/application/notification/DurableNotificationDeliveryIntegrationTest.kt apps/batch/src/integrationTest/kotlin/io/premiumspread/application/common/DuplicateJobLockIntegrationTest.kt apps/batch/src/integrationTest/kotlin/io/premiumspread/application/notification/NotificationDisabledIntegrationTest.kt` (기준선은 rename 전 경로 `apps/batch/src/integrationTest/kotlin/io/premiumspread/scheduler/PremiumSchedulerE2ETest.kt` 로 실행) | 10줄 | 출력 없음 |
| 9g | `grep -n "Thread.sleep" apps/batch/src/integrationTest/kotlin/io/premiumspread/application/common/DuplicateJobLockIntegrationTest.kt infrastructure/batch/src/test/kotlin/io/premiumspread/infrastructure/batch/websocket/WebSocketConnectionManagerRegressionTest.kt` | 10줄 | 2줄 (mock 서버 메시지 간격 :273·:302 대응 줄만) |
| 9h | `ls apps/batch/src/integrationTest/kotlin/io/premiumspread/scheduler` | 파일 4개 | 디렉터리 없음 |
| 9i | `sed -n '/default timing relation is valid/,/^    }/p' apps/batch/src/test/kotlin/io/premiumspread/config/NotificationDeliveryPropertiesTest.kt` (그 테스트 함수 본문만 출력) | 3줄, `assert` 없음 | `assertThat` 이 1줄 이상 있다 |

**기준 개수**: 12개

**분할하지 않는 이유**: 이슈가 "실행 정책"과 "삭제·중복·테스트" 2 PR 분할을 허용하지만, 두 묶음이 같은 파일(`AccountPnlMonitorJob`·`AccountRealizedPnlJob`·`OwnerMarketSignalJob` 의 isCancellation·FX·생성자, WebSocket client 의 start(sink)·공통부)을 고친다. 나누면 두 PR 이 같은 hunk 에서 충돌하고 리뷰가 두 번 같은 파일을 본다. 한 PR 에 태스크별 커밋으로 나눠 리뷰 단위를 유지한다. 기준 12개는 이슈 "정해진 것" 의 소제목(실행 정책 6·삭제 1·중복 5·테스트 5)을 관찰 가능한 단위로 묶은 최소 수다.

**티어 강등 사유** *(Gate 1 에서 사람이 함께 승인)*

- AC9 → T2: "1벌", "0건" 은 소스 텍스트 속성이다. 이를 T1 으로 만들 자연스러운 위치는 소스 스캔을 하는 root `architecture-tests/` 인데 이 이슈의 맡는 파일(`apps/batch/**`, `infrastructure/batch/**`) 밖이다. 기능 동작은 AC1~AC8·AC11 이 T1 으로 잰다.
- AC10 → T2: 기준이 "이 브랜치 diff" 의 속성이라 저장소에 커밋하는 검사기로 표현하면 base 브랜치를 하드코딩해야 한다. PR 직전 재현 명령과 출력으로 남긴다.

## 회귀 방어선

| # | 지켜야 할 동작 | 검증 명령 |
|---|---|---|
| R1 | 모듈 경계·import 규칙 (domain 신규 파일 포함) | `./gradlew architectureTest --offline --no-daemon` (AC12 에 포함) |
| R2 | ktlint·detekt | `.github/workflows/quality-gate.yml` 의 ktlint·detekt 명령 그대로 |
| R3 | 문서 검사 (runbook 의 lock env·exchange-rate 키 갱신 시) | `bash docs/check-documentation.sh` |
| R4 | WebSocket client 종료·parse 실패 알림·ingestion 단조성 동작 | `./gradlew :infrastructure:batch:test --offline --no-daemon` (AC12 에 포함) |
| R5 | owner Job 통합 결과(알림 행·회차 결과) | `./gradlew :apps:batch:integrationTest --offline --no-daemon` (AC12 에 포함) |

## 증거 로그

> 구현 중 append only. 지우거나 고쳐 쓰지 말 것.

### 기준선 (2026-12-16, dev 9a9e84b8)

- AC9 9a~9h 를 실행해 위 표의 기준선 값을 확인했다(isCancellation 8줄, MutableClock 12줄, 10초 리터럴 3줄, bare scheduling 조건 3줄, client·ingestion 4개 파일에 공통부, `Instant.now()` 10줄(초안 11줄은 셈 착오, codex 반영 때 재실행해 정정), sleep 10줄, scheduler 디렉터리 4파일).

### codex 스펙 리뷰 (2026-12-16, 1라운드)

- [high] timeout·shutdown 경로가 D1 상태 전이를 우회 → ACCEPT. design D1 에 경로별 규칙(timeout 은 즉시 Failure 만 정책에 넣고 다음 회차 Success 로 복구, shutdown 중에는 정책을 거치지 않음)을 적고 AC1 에 두 경로를 추가했다.
- [high] AC2 의 `aggregation.zone=UTC` 단독 설정은 `BatchZoneConsistencyValidator` 로 기동 실패 → ACCEPT. AC2·D2 에 `batch.scheduling.zone=UTC` 동시 설정을 적었다.
- [medium] AC9 9e·9f placeholder, 9i 육안 → ACCEPT. 실제 경로와 기대 출력으로 바꿨다. 바꾼 명령을 그 자리에서 다시 실행해 기준선을 확인했다(9e 4개 파일, 9f 10줄 — 초안의 11줄은 셈 착오, 9i 3줄·assert 없음. 9i 초안의 `grep -A8` 은 다음 테스트의 `assertThatThrownBy` 까지 잡아 쓸 수 없어 함수 범위 `sed` 로 바꿨다).
- REBUT 0건이라 재디스패치하지 않았다.

### 계약 승인 (2026-12-16)

- 코디네이터 답(msg_34e69e779169): 이대로 승인, Q1·Q2 모두 제안안. 조건 3가지:
  1. lock 기본값을 빈 env placeholder 로 바꿔도 env 를 비웠을 때·설정했을 때 실효값이 기존과 같음을 테스트로 보인다 → AC6 문구에 반영.
  2. 실패 알림 억제·회복 정책의 전후 동작을 PR 본문에 표로 적는다.
  3. `ObservedNotificationDeliveryPort` 를 고쳤다면 PR 본문에 적는다(#221 과 겹칠 수 있음).
- #218 이 먼저 머지되면 dev 에 rebase 하고 domain 컴파일·테스트를 다시 돌린다.

### AC1 (T1)

- RED: 현재 동작(매 실패 알림·복구 없음)을 재현하는 골격 정책으로 AC1 명령 실행 → `18 tests completed, 8 failed` (정책 테스트 5건, JobExecutorTest 억제·skipped·timeout 3건이 기대 알림 목록 불일치로 실패. shutdown 뒤 성공 무알림 케이스는 복구 알림이 아직 없어 통과 — 회귀 가드).
- GREEN: 정책 구현·`JobExecutor.notifyOutcome` 연결 뒤 AC1 명령 + `JobExecutorShutdownTest` → `BUILD SUCCESSFUL`. `./gradlew :apps:batch:test` → `BUILD SUCCESSFUL`.

### AC8 (T2)

- RED: 항상 false 를 내는 골격 `Throwable.isCancellation()` 으로 `./gradlew :domain:test --tests 'io.premiumspread.domain.job.CancellationTest'` → `6 tests completed, 3 failed` (직접·체인 내·깊이 16 안 케이스가 `Expecting value to be true but was false`. 없음·자기 순환·2원소 순환 케이스는 통과).
- GREEN: identity 집합 + 깊이 16 구현, apps 6곳·infra `DiscordWebhookSenderAdapter` 사본 삭제, `AccountBalanceLog` 는 스레드 인터럽트까지 보는 다른 판정이라 `isCancelledOrInterrupted` 로 이름을 바꿔 공용 함수를 호출. AC8 명령 + `:apps:batch:compileTestKotlin :apps:batch:compileIntegrationTestKotlin` → exit 0. `./gradlew :domain:test :apps:batch:test :infrastructure:batch:test` → exit 0.
- 9a: `domain/src/main/kotlin/io/premiumspread/domain/job/Cancellation.kt:13:fun Throwable.isCancellation(): Boolean {` 1줄.

### AC2·AC3 (T3)

- RED: AC2·AC3 테스트 4클래스를 한 번에 실행 → `153 tests completed, 5 failed`. 다섯 건 모두 기대한 assertion 에서 실패했다.
  - `AccountPnlMonitorWiringTest` 생성자 기본값 → `[zone 은 기본값이 없다] Expecting value to be false but was true`.
  - `AccountPnlMonitorWiringTest` zone 주입 → `expected: UTC but was: Asia/Seoul`.
  - `AccountPnlMonitorJobTest`·`AccountRealizedPnlJobTest` (d) FX pair → actual `[(USD, KRW)]`, expected exactly `[(KRW, USD)]`.
  - `AccountRealizedPnlWiringTest` 경로 bean 부재 → `Expecting ... to have failed but context started successfully`.
  - 두 Wiring 클래스의 "운영 바인딩을 검증기까지 통과한 provider" 테스트는 RED 에서도 통과했다. 변경 요청 조건 (1)의 가드라서 그렇다. 운영 `BatchInfrastructureAutoConfiguration` 의 provider·`BatchMarketStreamConsistencyValidator` bean 으로 `fx-base=KRW`·`fx-quote=USD` context 가 뜨고 provider 가 `(KRW, USD)` 를 낸다. 검증기는 symbol·quote 만 보고 fx 방향을 거절하지 않는다.
- GREEN: 아래를 바꾼 뒤 AC2 명령과 AC3 명령의 4클래스를 실행 → `BUILD SUCCESSFUL`. 결과는 `AccountPnlMonitorWiringTest 57`, `AccountPnlMonitorJobTest 41`, `AccountRealizedPnlJobTest 44`, `AccountRealizedPnlWiringTest 11`, 실패 0.
  - `AccountPnlMonitorJob`
    - `zone`·`hourlyReportEnabled`·`accountAlerts` 를 기본값 없는 non-null 파라미터로 바꿨다.
    - FX 는 `BatchMarketProvider.defaultMarket()` 의 `fxBase/fxQuote` 로 조회한다.
  - `AccountRealizedPnlJob`
    - FX 를 같은 방식(provider 의 `fxBase/fxQuote`)으로 조회한다.
  - `AccountPnlMonitorConfiguration` 는 `aggregation.zone` 을 주입한다.
  - `AccountRealizedPnlConfiguration`
    - `OwnerAlertRouting` bean 을 직접 주입한다.
    - 채널 없는 대체 경로 `NO_CHANNEL_ROUTING` 을 삭제했다.
  - 관측 신선도 10초는 `MarketDataFreshness.MAX_OBSERVATION_AGE` 1벌로 모았다.
  - `./gradlew :apps:batch:test --offline --no-daemon` → exit 0, 532 tests 0 failed.
  - `:apps:batch:compileIntegrationTestKotlin` → exit 0.
- 삭제한 테스트 2건: `accountAlerts = null` 경로 자체를 지웠으므로 그 경로를 재는 테스트도 지웠다.
  - `AccountPnlMonitorJobAccountAlertTest` "설정이 없으면 계정 알림을 만들지 않고 상태를 그대로 둔다"
  - `AccountPnlMonitorJobReferenceStepTest` "accountAlerts 가 없으면 부트스트랩 조회와 단계 판정을 하지 않는다"
  - 운영 구성은 항상 설정을 넘겼으므로 운영 동작은 바뀌지 않는다.
- 9c: 3파일 대상 `grep -n "ofSeconds(10)"` → 0줄 (exit 1). 기준선은 3줄.

### AC4 (T4)

- RED: AC4 명령에 bare 플래그를 쓰던 wiring 테스트(`AccountPnlMonitorWiringTest`·`OwnerAlert*`·`OwnerMarketAlertWiringTest`)를 더해 실행 → apps `106 tests completed, 4 failed`, infra `7 tests completed, 1 failed`.
  - (a) bare `scheduling.enabled=false` 3곳(apps 스케줄러 전체·account-pnl Job/adapter·infra 채널) → 각각 `found no beans of that type` / `Expected size: 1 but was: 0`. 예전 조건식이 bare 키로도 껐기 때문이다.
  - (b) `BatchConfigurationContractTest` fixed-rate=0s → `[account-pnl-monitor] Expecting ... to have failed but context started successfully`.
  - (c) `ScheduledTriggerValidationContractTest` → `Multiple Failures (2 failures)`. 검증 없이 기동을 통과한 키는 `batch.scheduling.account-pnl-monitor.fixed-rate=0s`, `batch.scheduling.account-realized-pnl.fixed-rate=0s` 두 개뿐이었다. 나머지 키(cron·zone·startup-delay·poll·scrub·retention)는 이미 소유 properties 가 거부했다.
  - 처음 쓴 스캔은 component scan 이 `@Conditional` 을 평가해 scheduler 를 0개 찾았다(`Expecting size of: [] to be greater than or equal to 17`). 이건 RED 가 아니라 테스트 결함이라 class 파일을 직접 읽도록 고친 뒤 위 RED 를 다시 얻었다.
- GREEN: 다음을 바꾼 뒤 AC4 명령 → `BUILD SUCCESSFUL`. 실패 0건이다.
  - 조건 3곳을 `@ConditionalOnProperty(prefix = "batch.scheduling", name = ["enabled"], havingValue = "true", matchIfMissing = true)` 로 바꿨다.
  - `BatchSchedulingProperties` 에 `accountPnlMonitor` 60s, `accountRealizedPnl` 300s 를 추가하고 KDoc 을 고쳤다.
  - yml:161 주석을 `PremiumBoxBaselineJob.BOX_ZONE`(KST 고정)으로 고쳤다.
  - 테스트별 결과:

    | 테스트 | 결과 |
    |---|---|
    | `SchedulingDisabledContextTest` | 3 |
    | `BatchConfigurationContractTest` | 5 |
    | `ScheduledTriggerValidationContractTest` | 1 |
    | `ThinSchedulerTest` | 6 |
    | `ExchangeRateSchedulerTriggerTest` | 2 |
    | `OwnerAlertChannelConfigurationTest` | 7 |

  - `./gradlew :apps:batch:test :infrastructure:batch:test` → exit 0. apps 535 tests 0 failed, infra 302 tests 0 failed.
- bare 플래그로 끄던 기존 테스트 처리:
  - apps `SchedulingDisabledContextTest` 의 legacy alias 케이스는 "bare 플래그로는 꺼지지 않는다" 로 뒤집었다.
  - `AccountPnlMonitorWiringTest`·infra `OwnerAlertChannelConfigurationTest` 도 같은 방향으로 뒤집었다.
  - `OwnerAlertChannelIndependenceWiringTest`·`OwnerAlertDeliveryWiringTest`·`OwnerMarketAlertWiringTest` 의 플래그 목록에서는 bare 키를 뺐다.
- 9d: `grep -rnF '${scheduling.enabled' apps/batch/src infrastructure/batch/src` → 0줄 (exit 1). 기준선은 3줄.

### AC5 (T5)

- 삭제 전 사용처 grep(main): `AggregationJob` 은 자기 파일만, `NotificationDeliveryTransactionService.scrubSentPii`·`redriveFailed` 는 호출부 0(PII scrub 운영 경로는 `NotificationRetentionTransactionService.scrubSentPii`), `fetchConfiguredRate` 는 정의 1곳, `isAnyConfigured` 는 정의 1곳. 나머지는 테스트만 불렀다. `start(sink)`·`externalSink`(묶음 W)와 `NO_CHANNEL_ROUTING`(T3)은 이미 지워졌다.
- RED: `TestOnlyPathRemovalTest` 7건 중 5건 실패, 모두 지울 대상이 남아 있어서다.
  - `AggregationJob` → `Expecting code to raise a throwable`
  - tx service → `Expecting [... "scrubSentPii", "redriveFailed" ...] not to contain`
  - `ExchangeRateClient` → `fetchConfiguredRate` 포함
  - `Webhook` → `isAnyConfigured` 포함
  - yml → `exchange-rate.base`·`exchange-rate.quote` 포함
  - WS sink·`NO_CHANNEL_ROUTING` 2건은 앞 태스크에서 이미 지워 통과했다(재발 방어선).
- GREEN: 다음을 지운 뒤 AC5 명령 → `BUILD SUCCESSFUL`. `TestOnlyPathRemovalTest` 7 tests 0 failed, `ExchangeRateClientTest` 19 tests 0 failed.
  - `AggregationJob`·`AggregationJobTest`
  - tx service 의 두 메서드(domain port 메서드는 남긴다. `ObservedNotificationDeliveryPort` 는 고치지 않았다)
  - `fetchConfiguredRate`, properties `base`·`quote` 와 toString 의 두 항목, yml `exchange-rate.base`·`quote`(`batch.market.fx-base`·`fx-quote` 의 `EXCHANGE_RATE_BASE/QUOTE` env 는 그대로)
  - `Webhook.isAnyConfigured`. `OwnerAlertPropertiesTest` 3곳은 `toDiscordWebhooks()` 결과·예외 단언으로 바꿨다.
  - `ExchangeRateClientTest` 10곳은 `fetch("USD", "KRW")` 로 바꿨다.
- `./gradlew :apps:batch:test :infrastructure:batch:test :apps:batch:compileIntegrationTestKotlin` → exit 0. apps 536 tests 0 failed(535 − `AggregationJobTest` 6 + 7), infra 302 tests 0 failed.

### AC6 (T6)

- RED: `LockOverride` 를 쓰는 두 단언(타입이 없어 컴파일 불가)을 잠시 빼고 AC6 명령 → `5 tests completed, 2 failed`.
  - yml 블록 → `Expecting all elements of: [(batch.jobs.fx-ingestion.lock-key, ${FX_JOB_LOCK_KEY:lock:fx}), (batch.jobs.fx-ingestion.lease, ${FX_JOB_LEASE:35s}) ...`. 기본값이 yml 에 있어서다.
  - 빈 lock key → `IllegalArgumentException: lockKey must not be blank.` 빈 env 를 미지정으로 보지 않아서다.
  - env 비움(20개 JobId 전부 `DefaultJobConfigProvider` 와 같음)·env override(`FX_JOB_LEASE=40s`·`FX_JOB_LOCK_KEY=lock:fx2`)·조합 거부 3건은 변경 전에도 통과했다. 승인 조건 1 의 "변경 전과 같다" 기준선이다.
- GREEN: 다음을 바꾼 뒤 뺀 단언을 되돌리고 AC6 명령 → `BUILD SUCCESSFUL`. `BatchJobPropertiesTest` 5 tests 0 failed.
  - `BatchJobProperties` 필드를 `LockOverride(lockKey: String?, lease: Duration?, executionTimeout: Duration?)` 로 바꿨다. 기본은 전부 null 이고 `get(jobId)` 는 `DefaultJobConfigProvider.get(jobId)` 위에 지정한 필드만 덮는다. 빈 lock key 는 미지정이다.
  - init 에서 20개 Job 을 모두 합쳐 봐서 `JobConfig` 검증(lease > timeout 등)을 바인딩 시점에 그대로 건다. `FX_JOB_LEASE=20s`(timeout 기본 30s) 는 바인딩에서 거부된다.
  - yml `batch.jobs` 60개 값을 `"${ENV:}"` 로 비웠다. env 이름은 그대로다.
- 관련 테스트 `OwnerAlertJobConfigTest` 3·`OwnerMarketJobConfigTest` 7·`OwnerMarketBoxPropertiesTest` 13 → 0 failed. `./gradlew :apps:batch:test :apps:batch:compileIntegrationTestKotlin` → exit 0, apps 540 tests 0 failed.
- 통합 테스트 4곳의 `batch.jobs.trade-preparation-*.lease/execution-timeout` override 는 두 필드를 함께 주므로 의미가 같다. `docs/runbooks/deployment.md:196` 의 기본 30s·35s 도 그대로 맞다.

### AC7 (T7)

- RED: `OwnerMarketSignalJobTest` 에 두 테스트를 더하고 AC7 명령 → `56 tests completed, 2 failed`.
  - `회차 입력 - 박스 신호 정시 보고 요약이 모두 평가되는 회차에 손익과 열린 에피소드를 한 번씩만 읽는다` → `expected: 1 but was: 3`. 09:00:30 KST 회차에서 박스 관측·요약·정시 보고가 손익을 각각 읽었다.
  - `회차 입력 - 손익 읽기 예외면 박스는 포지션 모름으로 진행하고 정시 보고와 요약은 보류한다` → `expected: 1 but was: 3`. 같은 이유다.
- GREEN: 다음을 바꾼 뒤 AC7 명령 → `BUILD SUCCESSFUL`, 56 tests 0 failed.
  - 회차 입력 `RoundReads` 가 `pnlLatest.find()`·`findOpenEpisode()` 를 `lazy` 로 한 번 읽는다. 박스 신호가 켜져 있으면 손익은 관측 단계에서 읽는다(관측을 끝낸 뒤 판정). 실패는 `attempt` 가 `Result.failure` 로 담아 박스는 null 로, hourly·summary 는 보류로 쓴다. 취소는 다시 던진다.
  - `evaluate` 를 `stateKeys`(적재 키)·`observeRound`(관측)·`decide`(판정)·`save`(저장)로 나눴다. 판정 순서와 저장 결과는 그대로다. 박스 관측 로그 원천 이름 `pnl-latest` 는 `pnl` 하나로 합쳤다.
  - 증가분: 한 회차의 손익 읽기가 3회 → 1회, 열린 에피소드 읽기가 2회 → 1회. 읽기 예외 로그도 3줄 → 1줄(`source=pnl`).
- `./gradlew :apps:batch:test :apps:batch:compileIntegrationTestKotlin` → exit 0, apps 542 tests 0 failed.

### AC9 9b·9i (T10)

- 기준선(변경 전): 9b `grep -rnE "class MutableClock" apps/batch/src infrastructure/batch/src` → 12줄. 9i → 함수 본문 3줄, `assert` 없음(`NotificationDeliveryProperties()` 생성만).
- 변경:
  - `infrastructure/batch` 에 `java-test-fixtures` 를 켜고 `src/testFixtures/kotlin/io/premiumspread/testing/MutableClock.kt` 한 벌을 뒀다. `set`·`advance(Duration)`·동기화된 `instant()`, zone 은 생성자 인자(기본 UTC)다. `apps/batch` 는 `testImplementation(testFixtures(project(":infrastructure:batch")))` 로 받고 integrationTest 는 testImplementation 을 상속해 같이 받는다.
  - 사본 12개를 지우고 import 를 `io.premiumspread.testing.MutableClock` 로 바꿨다. zone 이 `Asia/Seoul` 이던 정산 통합 테스트 2곳은 `MutableClock(..., ZONE)` 으로 같은 zone 을 넘긴다. Binance adapter 테스트의 `advance(60_000)` 은 `advance(Duration.ofMillis(60_000))` 이다.
  - `--write-locks --offline` 결과 `infrastructure/batch/gradle.lockfile` 에 testFixtures 구성 이름만 더해졌다(버전 변경 없음). `apps/batch/gradle.lockfile` 은 바뀌지 않았다.
  - `default timing relation is valid` 가 기본값의 최대 claim 수명(30s × ⌈10/2⌉ + 30s = 180s)과 그것이 stale-threshold(5분)보다 작음을 단언한다.
- 결과: 9b → 1줄(`infrastructure/batch/src/testFixtures/.../MutableClock.kt:13`). 9i → `assertThat` 3줄.
- `./gradlew :apps:batch:test :infrastructure:batch:test :apps:batch:compileIntegrationTestKotlin` → exit 0, apps 542·infra 302 tests 0 failed. `./gradlew architectureTest` → exit 0.

### 리뷰 수정 (2026-12-16, AC1 보강)

- codex 집중 리뷰 [high]: 첫 `BATCH_JOB_FAILED` enqueue 가 예외로 실패해도 원인별 cooldown 이 시작돼 10분 동안 그 원인을 억제했다.
- 수정: `JobExecutor.send` 가 넘김 성공 여부를 돌려주고, 실패면 `JobFailureAlertPolicy.onAlertNotSent` 가 그 결정을 되돌린다. 못 보낸 회차는 억제 건수에 넣는다.
- RED: `./gradlew :apps:batch:test --tests '*JobFailureAlertPolicyTest' --tests '*JobExecutorTest'` → 20 tests, 2 failed (`expected: FailureAlert(consecutiveFailures=2, suppressed=1) but was: null`, `Expecting actual: [] to contain exactly ["BATCH_JOB_FAILED"]`)
  - `JobFailureAlertPolicyTest.보내지 못한 실패 알림은 되돌려 다음 같은 원인 실패가 다시 알리고 못 보낸 회차를 억제 건수에 싣는다`
  - `JobExecutorTest.첫 실패 알림 enqueue 가 거절되면 다음 실패 회차가 BATCH_JOB_FAILED 를 다시 보내고 결과는 바뀌지 않는다`
- GREEN: `./gradlew :apps:batch:test --offline` → 544 tests, 0 failed. ktlint·detekt exit 0.
- 남는 위험: `BoundedOperatorAlertAdapter` 는 큐가 차면 예외 없이 버린다(metric `outcome=dropped`). 그 경우는 넘김 성공으로 보여 되돌리지 못한다.

### Gate 2 (2026-12-16, HEAD 8b1fca54 — origin/dev 95cd00aa 에 rebase 한 뒤)

- AC12: `./gradlew test architectureTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon` → exit 0. 모듈별(JUnit XML 합계, 실패 0·skip 0):
  domain 890 · apps:api 177 · apps:batch test 544 · apps:batch integrationTest 153 · infrastructure:batch 313 · infrastructure:common 64 ·
  infrastructure:api 37 · modules:jpa 7 · modules:redis 18 · supports:email 12 · supports:logging 12 · supports:monitoring 25 · architectureTest 46 → 합계 2,298.
  (AC11 필터 실행이 apps:batch integrationTest·infrastructure:batch XML 을 덮어써서, 두 task 만 필터 없이 `./gradlew :apps:batch:integrationTest :infrastructure:batch:test --offline --no-daemon` 로 다시 돌려 153·313 을 셌다. exit 0)
- AC1~AC8: 기준별 테스트 클래스가 AC12 실행 안에서 모두 돌았고 실패 0이다(XML 기준 tests 수): `JobFailureAlertPolicyTest` 8 · `JobExecutorTest` 12 · `domain.job.CancellationTest` 6 · `AccountPnlMonitorJobTest` 41 · `AccountRealizedPnlJobTest` 44 · `AccountPnlMonitorWiringTest` 57 · `AccountRealizedPnlWiringTest` 11 · `OwnerMarketSignalJobTest` 56 · `BatchJobPropertiesTest` 5 · `BatchConfigurationContractTest` 7 · `SchedulingDisabledContextTest` 3 · `ScheduledTriggerValidationContractTest` 1 · `TestOnlyPathRemovalTest` 7 · `ExchangeRateClientTest` 19 · `DiscordWebhookSenderAdapterTest` 21 · `OwnerAlertChannelConfigurationTest` 7.
- AC11: 계약서의 명령 그대로 → exit 0. 52 + 14 tests, 실패 0:
  `DuplicateJobLockIntegrationTest` 2 · `FxIngestionJobIntegrationTest` 4 · `PremiumAggregationJobIntegrationTest` 9 · `PremiumRealtimeJobIntegrationTest` 4 ·
  `TickerAggregationJobIntegrationTest` 8 · `TradePreparationEvaluationJobIntegrationTest` 10 · `TradePreparationReconcileJobIntegrationTest` 8 ·
  `DurableNotificationDeliveryIntegrationTest` 6 · `NotificationDisabledIntegrationTest` 1 · `WebSocketConnectionManagerRegressionTest` 14
- AC9 (rebase 뒤 재실행): 9a 1줄(`domain/.../job/Cancellation.kt:13`) · 9b 1줄(testFixtures `MutableClock.kt:13`) · 9c~9f 출력 없음 ·
  9g 2줄(`WebSocketConnectionManagerRegressionTest.kt:281`·`:310`, mock 서버 메시지 간격) · 9h 디렉터리 없음 · 9i `assertThat` 3줄 → 표의 기대값과 일치.
- AC10: `git diff origin/dev...HEAD -U0 -- apps/batch infrastructure/batch domain` 의 `^\+.*(sleep\(|delay\()` 매치 0건.
- R2: ktlint·detekt(quality-gate 명령 그대로) exit 0. R3: `bash docs/check-documentation.sh` exit 0.
- 판정 뒤 커밋은 `docs/work/issue-220-batch-job-policy/` 문서(README·dod·run.json·understanding)만 바꾼다. gate 결과는 바뀌지 않는다.

## 사람 확인 (T4)

해당 없음 (T4 기준 없음).

## 변경 요청

| 대상 | 변경 전 | 변경 후 | 사유 | 승인 |
|---|---|---|---|---|
| AC2·AC3 (plan T3 테스트) | 비기본 FX pair 를 `fx-base=EUR`·`fx-quote=KRW` 로 주고 `findLatest(EUR, KRW)` 를 단언 | 비기본 pair 를 역방향 `fx-base=KRW`·`fx-quote=USD` 로 주고 `findLatest(KRW, USD)` 를 단언. 기본값 `USD/KRW` 를 하드코딩하면 실패한다는 판별력은 같다 | domain `Currency` enum 이 `KRW`·`USD` 둘뿐이라 `EUR` 은 바인딩·생성 자체가 안 된다. EUR 추가는 승인된 domain 변경 범위(Cancellation·MarketTickerStream·TickerSink) 밖이다 | 승인 (코디네이터 msg_72f4de5ea07e, 조건: KRW/USD 가 운영 바인딩·검증기를 통과함을 테스트로 보임, 단언은 정확히 `(KRW, USD)` 호출과 기본 pair 미호출) |

## 최종 판정

```
DoD VERDICT: issue-220-batch-job-policy @ 8b1fca54
  수용기준 표:     12개  (T1 10 · T2 2 · T3 0 · T4 0)
  T1/T2 자동:      12개 중 12개 PASS
  T3 기록 제출:    0개 중 0건
  T4 사람 확인:    0개 중 0건 완료, 0건 대기
  변경 요청:       1건
  => VERIFIED
```
