# #220 구현 계획 (결정 수준)

- 설계: `design.md`(D1~D18, Q1·Q2 제안안 승인), 계약: `dod.md`(FROZEN 2026-12-16)
- 순서: 메인 세션 태스크 T1→T7, T10 / 위임 묶음 W·I 는 병렬. 묶음 결과는 cherry-pick 으로 이 브랜치에 들인다.
- 태스크 커밋 직전: 변경 모듈 테스트(`./gradlew :apps:batch:test` 등). 전체 스위트는 모든 태스크·리뷰 수정 뒤 1회(AC12).
- 위임 판단: 파일이 겹치지 않고 의존이 없는 묶음 2개(W: infra WebSocket·domain MarketPorts, I: apps 통합 테스트 정리)가 있어 병렬로 맡긴다. 둘 다 L 위험 영역(알림 정책 동시성)이 아니다. 나머지는 같은 Job 파일을 여러 태스크가 고치므로 메인 세션이 순서대로 한다.

## T1. Job 실패 알림 억제·복구 (D1) — 메인

- 파일: 신규 `apps/batch/src/main/kotlin/io/premiumspread/application/common/JobFailureAlertPolicy.kt`, 수정 `JobExecutor.kt`
- 시그니처: `class JobFailureAlertPolicy(cooldown: Duration = DEFAULT_COOLDOWN)` — `fun onFailure(jobId: JobId, cause: Class<*>, now: Instant): FailureDecision`, `fun onSuccess(jobId: JobId, now: Instant): Recovery?`. `FailureDecision` = `Alert(consecutiveFailures, suppressed)` | `Suppress`. `Recovery(consecutiveFailures, suppressed, failingSince)`.
- `JobExecutor` 생성자는 바꾸지 않는다(정책은 내부 필드, 시각은 주입된 `clock`). `recordCompletion` 과 같은 결과만 정책에 넣는다: Failure → onFailure, Success → onSuccess, Skipped → 무시, `shuttingDown` → 정책 미경유.
- 테스트: `JobFailureAlertPolicyTest`(5회 동일 원인 → Alert 1·Suppress 4, 새 원인 Alert, cooldown 경과 Alert+suppressed 수, 성공 → Recovery 1·다음 성공 null, JobId 독립), `JobExecutorTest`(연속 실패 5회 → `BATCH_JOB_FAILED` 1회, 성공 → `BATCH_JOB_RECOVERED` 1회, Skipped 중립, timeout → 1회·다음 Success 복구, shutdown 뒤 Success 무알림)
- DoD: AC1
- 검증: `./gradlew :apps:batch:test --tests 'io.premiumspread.application.common.JobFailureAlertPolicyTest' --tests 'io.premiumspread.application.common.JobExecutorTest' --offline --no-daemon`

## T2. isCancellation 1벌 (D9) — 메인

- 파일: 신규 `domain/src/main/kotlin/io/premiumspread/domain/job/Cancellation.kt` (`fun Throwable.isCancellation(): Boolean`, identity 집합 + 깊이 16), apps 6곳·infra `DiscordWebhookSenderAdapter`·`AccountBalanceLog` 의 사본 삭제 후 import. `AccountBalanceLog` 는 `Thread.currentThread().isInterrupted || error.isCancellation()` 유지.
- 테스트: `io.premiumspread.domain.job.CancellationTest`(직접·체인 내 Interrupted/Cancellation true, 없으면 false, 2원소 순환 false, 깊이 17 위치 false), `DiscordWebhookSenderAdapterTest` 기존 순환 케이스
- DoD: AC8, AC9(9a)
- 검증: `./gradlew :domain:test --tests 'io.premiumspread.domain.job.CancellationTest' :infrastructure:batch:test --tests 'io.premiumspread.infrastructure.batch.notification.DiscordWebhookSenderAdapterTest' --offline --no-daemon`

## T3. AccountPnlMonitor·AccountRealizedPnl 실행 정책 (D2·D3·D12, NO_CHANNEL_ROUTING) — 메인

- 파일: `AccountPnlMonitorJob.kt`, `AccountRealizedPnlJob.kt`, `AccountPnlMonitorConfiguration.kt`, `AccountRealizedPnlConfiguration.kt`, 신규 `application/common/MarketDataFreshness.kt`, `TickerFlushJobs.kt`, `TradePreparationEvaluationProperties.kt`, 생성 호출부 테스트
- 시그니처: 두 Job 생성자에 `market: BatchMarketProvider` 추가. `AccountPnlMonitorJob` 의 `zone`·`hourlyReportEnabled` 기본값 삭제, `accountAlerts: AccountAlertSettings`(non-null). `AccountRealizedPnlConfiguration` 은 `routing: OwnerAlertRouting` 직접 주입. `MarketDataFreshness.MAX_OBSERVATION_AGE: Duration = 10s`.
- 테스트: `AccountPnlMonitorWiringTest`(aggregation.zone·batch.scheduling.zone=UTC → bean zone UTC, fx-base=EUR → `findLatest(EUR,KRW)`, 생성자 파라미터 optional 아님·accountAlerts non-null 리플렉션), `AccountPnlMonitorJobTest`·`AccountRealizedPnlJobTest`(EUR/KRW provider → `findLatest(EUR,KRW)`), `AccountRealizedPnlWiringTest`(routing bean 없으면 context 실패)
- DoD: AC2, AC3, AC9(9c)
- 검증: AC2·AC3 명령

## T4. 스케줄 조건·trigger 검증·yml 주석 (D4·D5·D6) — 메인

- 파일: `ConditionalOnBatchScheduling.kt`, infra `OwnerAlertChannelConfiguration.kt`, `AccountPnlMonitorAdapterConfiguration.kt`, `BatchSchedulingProperties.kt`(FixedRate 2개 추가·KDoc), `application.yml`(:161 주석), 테스트
- 테스트: `SchedulingDisabledContextTest`(bare `scheduling.enabled=false` 는 비활성화하지 않음), `BatchConfigurationContractTest`(두 fixed-rate=0s 실패), 신규 `ScheduledTriggerValidationContractTest`(scheduler 클래스의 모든 `@Scheduled` placeholder 키 → 검증 소스 매핑, 매핑된 키 0 이면 바인딩 실패), `OwnerAlertChannelConfigurationTest`
- DoD: AC4, AC9(9d)
- 검증: AC4 명령

## T5. 테스트 전용 경로 삭제 (§2, WS 제외) — 메인

- 삭제: `AggregationJob`+`AggregationJobTest`, `NotificationDeliveryTransactionService.scrubSentPii`·`redriveFailed`, `ExchangeRateClient.fetchConfiguredRate`·`ExchangeRateClientProperties.base/quote`·yml `exchange-rate.base/quote`, `OwnerAlertProperties.isAnyConfigured`. 삭제 직전 main 호출부 grep 0 확인. `ObservedNotificationDeliveryPort` 는 고치지 않는다(port 메서드는 domain 에 남는다).
- 테스트: 신규 `io.premiumspread.TestOnlyPathRemovalTest`(리플렉션 부재 단언 + yml 키 부재 — WS 항목은 묶음 W 반영 뒤 같은 테스트에 추가), `ExchangeRateClientTest` 를 `fetch(base, quote)` 로
- DoD: AC5
- 검증: AC5 명령

## T6. Job lock 기본값 한 곳 (D10) — 메인

- 파일: `BatchJobProperties.kt`(nullable override), `JobConfig.kt`(정본 유지), `application.yml` `batch.jobs` 블록(빈 env placeholder)
- 테스트: `BatchJobPropertiesTest` — yml 로 바인딩(env 없음) 20개 JobId 전부 `DefaultJobConfigProvider` 와 같음, env override(`FX_JOB_LEASE=40s`, `FX_JOB_LOCK_KEY=lock:fx2`) 는 그 필드만 바꾸고 나머지는 기본값(승인 조건 1), 빈 lockKey 는 미지정
- DoD: AC6
- 검증: AC6 명령

## T7. OwnerMarketSignalJob 회차당 1회 읽기·분할 (D13) — 메인

- 파일: `OwnerMarketSignalJob.kt`
- 결정: 회차 입력 객체가 `pnlLatest.find()`·`findOpenEpisode()` 를 lazy 1회 읽는다. 박스는 실패 시 null 관측, hourly·summary 는 실패 시 그 결정 보류, 취소 예외는 재던짐. evaluate 를 적재/관측/결정/저장 helper 로 분리. 결정 순서·저장 결과 불변.
- 테스트: `OwnerMarketSignalJobTest`(세 결정이 모두 필요한 회차에 find 1회·findOpenEpisode 1회, find 예외 시 박스 진행·hourly/summary 보류)
- DoD: AC7
- 검증: AC7 명령

## W. WebSocket client·ingestion 공통부, start(sink) 삭제, 회귀 테스트 sleep (D11, §2 WS, D14 일부) — 위임

- 파일: infra `exchange/binance/BinanceWebSocketClient.kt`, `exchange/bithumb/BithumbWebSocketClient.kt`, 신규 `websocket/` 추상 client 기반, `ingestion/binance|bithumb/*TickerIngestion.kt`, 신규 `ingestion/` 추상 기반, domain `market/MarketPorts.kt`(`MarketTickerStream`·`TickerSink` 블록만 삭제), infra 테스트 `exchange/WebSocketClientShutdownTest.kt`, `websocket/WebSocketConnectionManagerRegressionTest.kt`
- 결정: bean 타입·이름·메트릭 이름/태그·알림 code·ping 정책 불변. sleep 은 latch/Awaitility, 부정 단언은 Awaitility `during`, :114 는 정확한 횟수. :273·:302 mock 서버 메시지 간격 sleep 은 유지. cache 패키지 미수정.
- DoD: AC9(9e·9g WS 부분), AC10, AC11(WS 회귀 테스트), R4
- 검증: `./gradlew :domain:test :infrastructure:batch:test --offline --no-daemon`

## I. apps 통합 테스트 정리 (D14 일부·D15·D16) — 위임

- 파일: `apps/batch/src/integrationTest/.../scheduler/*E2ETest.kt` 4개 → `application/job/{FxIngestion,PremiumRealtime,PremiumAggregation,TickerAggregation}JobIntegrationTest.kt`, `application/common/DuplicateJobLockIntegrationTest.kt`, `application/notification/DurableNotificationDeliveryIntegrationTest.kt`, `NotificationDisabledIntegrationTest.kt`
- 결정: `@Import(FixedClockTestConfig)` 로 고정 Clock, `Instant.now()` 제거, `makeReady` 는 고정 시각, `drainRecordedRequests()` 제거, DuplicateJobLock sleep → latch·lease renew 단언
- DoD: AC9(9f·9g DuplicateJobLock·9h), AC10, AC11
- 검증: `./gradlew :apps:batch:integrationTest --tests 'io.premiumspread.application.job.*JobIntegrationTest' --tests 'io.premiumspread.application.common.DuplicateJobLockIntegrationTest' --tests 'io.premiumspread.application.notification.*' --offline --no-daemon`

## T10. MutableClock 1벌·assert 없는 테스트 (D17·D18) — 메인, W·I 반영 뒤

- 파일: `infrastructure/batch/build.gradle.kts`(`java-test-fixtures`), 신규 `infrastructure/batch/src/testFixtures/kotlin/io/premiumspread/testing/MutableClock.kt`, `apps/batch/build.gradle.kts`(`testImplementation(testFixtures(project(":infrastructure:batch")))`), 두 모듈 `gradle.lockfile`(`--write-locks --offline`), 12개 사본 삭제·import 교체, `NotificationDeliveryPropertiesTest` 기본값 관계 단언
- DoD: AC9(9b·9i)
- 검증: `./gradlew :apps:batch:test :infrastructure:batch:test --offline --no-daemon` + `:apps:batch:compileIntegrationTestKotlin`
