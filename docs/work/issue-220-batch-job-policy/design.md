# #220 batch Job 실행 정책 · 테스트 전용 경로 제거 · 중복 통합 — 설계

- 이슈: https://github.com/geonyeop123/premium-spread/issues/220 (상위 #210 wave 2)
- 트랙: **L** — JobExecutor 실패 알림 상태(동시 실행되는 Job 간 공유 상태) 변경과 apps:batch·infrastructure:batch·domain 3모듈 변경
- 범위: `apps/batch/**`, `infrastructure/batch/**` (cache 패키지 제외). domain 은 아래 D9·D11 의 최소 변경만
- PR: 1개, 태스크마다 커밋 (이슈가 2개 분할을 허용하지만 실행 정책과 삭제·통합이 같은 Job 파일을 만지므로 한 PR 이 충돌이 적다)

이슈 "정해진 것"은 사용자 결정이다. 이 문서는 그 결정을 코드로 옮길 때 남는 선택과 근거만 적는다.

## 1. 실행 정책

### D1. Job 실패 알림 중복 억제

`JobExecutor` 는 실패마다 `BATCH_JOB_FAILED` CRITICAL 을 보낸다(lock 획득 실패 :72, timeout :93, 완료 :194). Redis 가 죽으면 1초 Job 4종이 초당 4건을 넣고 용량 100 큐가 넘친다.

새 클래스 `application/common/JobFailureAlertPolicy`(순수, 시각을 인자로 받는다)가 JobId별 상태를 가진다. `JobExecutor` 는 결과마다 정책에 물어 알림을 보낼지 정한다.

| 사건 | 판정 | 알림 |
|---|---|---|
| 성공 상태에서 실패 | 연속 실패 시작 | `BATCH_JOB_FAILED` CRITICAL (지금과 같은 메시지·attribute) |
| 실패 중 실패, 원인 유형이 이 streak 에서 처음 | 새 원인 | 같은 CRITICAL |
| 실패 중 실패, 같은 원인, 마지막 알림 후 cooldown 미경과 | 억제 | 없음 (억제 건수 누적, debug 로그) |
| 실패 중 실패, 같은 원인, cooldown 경과 | 지속 | CRITICAL, attribute 에 `consecutive_failures`·`suppressed` 추가 |
| 실패 중 성공 | 복구 | `BATCH_JOB_RECOVERED` INFO, attribute `job`·`consecutive_failures`·`suppressed`·`failing_since` |
| `Skipped`(lock 미획득·shutdown) | 상태 불변 | 없음 |

- **원인 유형** = `exception.javaClass.name`. 메시지는 매번 다를 수 있어(타임스탬프, 주소) 키로 쓰지 않는다.
- **cooldown** = 10분, `JobFailureAlertPolicy.DEFAULT_COOLDOWN` 상수. 운영 설정 키는 만들지 않는다(과도한 추상화 금지, 바꿀 요구가 생기면 그때 property 로 올린다).
- **Skipped 는 streak 을 바꾸지 않는다.** lock 미획득은 다른 인스턴스가 돌고 있다는 뜻이고 shutdown 은 장애가 아니다. 둘 다 건강 신호가 아니다.
- **상태는 프로세스 메모리**(`ConcurrentHashMap<JobId, State>` + `compute`)다. 같은 JobId 의 결과는 직렬로 오지만(lock), timeout 경로(:93)는 action 이 끝나기 전에 결과를 내므로 원자 갱신이 필요하다. 재기동하면 상태가 비어 첫 실패를 다시 알린다 — 재기동 직후 1건은 허용한다.
- 정책 판정이 예외를 내면 알림을 보낸다(억제가 알림을 삼키는 쪽으로 실패하지 않게).
- **정책에 넣는 결과는 `recordCompletion` 에 넘기는 결과와 같은 것 하나뿐이다.** 실행 경로별로 정리하면 다음과 같다(codex 스펙 리뷰 ISSUE-1).
  - lock 획득 예외(:66-73)·정상 완료(:101, release 실패 포함): 그 결과를 넣는다.
  - timeout(:87-98): 즉시 만든 `Failure(JobExecutionTimeoutException)` 를 넣는다. 그 뒤 남은 action 의 최종 결과는 지금도 기록하지 않으므로 정책에도 넣지 않는다. 이 streak 은 **다음 회차의 Success** 로 복구된다. timeout 으로 lock 을 쥔 동안의 회차는 `Skipped("lock")` 이라 streak 을 바꾸지 않는다.
  - shutdown: `shuttingDown` 이 true 이면 정책을 아예 거치지 않는다. Failure 는 지금처럼 `Skipped(SHUTDOWN)` 으로 바뀌고, 종료 신호 뒤 끝난 **Success 도 복구 알림을 내지 않는다**(종료 중 알림은 운영 신호가 아니다).
- 운영 신호 Job 의 JobRunRecorder 연속 실패 감시(#91)는 `runRecorder` 기록을 읽으므로 영향이 없다. 기록은 지금처럼 매 회차 남긴다.

### D2. `AccountPnlMonitorJob` zone 주입과 생성자 기본값

- `AccountPnlMonitorConfiguration` 이 `@Value("\${aggregation.zone:Asia/Seoul}")` 로 받은 `ZoneId` 를 넘긴다(다른 owner Job 설정과 같은 방식). `BatchZoneConsistencyValidator` 가 `batch.scheduling.zone == aggregation.zone` 을 강제하므로 검증 테스트는 두 키를 같은 값(UTC)으로 준다.
- 생성자에서 `zone`·`hourlyReportEnabled` 기본값을 **모두** 없앤다. zone 기본값을 남기면 이번 결함(설정이 안 넘겨도 컴파일됨)이 다시 생길 수 있다.
- `accountAlerts: AccountAlertSettings?` 를 non-null 필수로 바꾸고 `?: AccountAlertDecision(loaded.account, emptyList())` 분기를 지운다(이슈 "운영에서 닿지 않는 분기"). null 을 넘기던 테스트는 계정 알림이 발생하지 않는 설정이나 결과 단언 조정으로 고친다.

### D3. FX 통화쌍을 설정에서

`AccountPnlMonitorJob`·`AccountRealizedPnlJob` 생성자에 `market: BatchMarketProvider` 를 추가하고, FX 조회 시점마다 `market.defaultMarket().fxBase/fxQuote` 를 쓴다(`OwnerMarketSignalJob` 과 같은 방식). `STALE_FX` 메시지의 "USD/KRW" 도 실제 pair 로 바꾼다.

### D4. yml 주석

`application.yml:161` 의 "compute-at(aggregation.zone)" 을 "`PremiumBoxBaselineJob.BOX_ZONE`(KST 고정)" 으로 고친다.

### D5. bare `scheduling.enabled` 제거

`@ConditionalOnExpression("\${batch.scheduling.enabled:true} and \${scheduling.enabled:true}")` 3곳(apps `ConditionalOnBatchScheduling`, infra `OwnerAlertChannelConfiguration:33`, `AccountPnlMonitorAdapterConfiguration:102`)을 `@ConditionalOnProperty(prefix = "batch.scheduling", name = ["enabled"], havingValue = "true", matchIfMissing = true)` 로 바꾼다. legacy alias 를 검증하던 `SchedulingDisabledContextTest` 케이스는 지우고, `scheduling.enabled=false` 를 쓰던 테스트(`AccountPnlMonitorWiringTest:119`, infra `OwnerAlertChannelConfigurationTest:74`)는 `batch.scheduling.enabled=false` 로 바꾼다. yml 에는 이 키가 없으므로 운영 영향이 없다.

### D6. 스케줄 trigger 검증 누락

- `BatchSchedulingProperties` 에 `accountPnlMonitor: FixedRate(60s)`, `accountRealizedPnl: FixedRate(300s)` 를 추가한다. 키(`batch.scheduling.account-pnl-monitor.fixed-rate` 등)는 이미 스케줄러가 읽는 그대로다.
- notification poll(`notification.delivery.poll-interval`), PII scrub(`notification.delivery.scrub-interval`), 관측 retention(`account-pnl-monitor.position-history.retention.interval`) 은 prefix 가 `batch.scheduling` 이 아니라 `BatchSchedulingProperties` 로 바인딩할 수 없다. 키를 옮기면 운영 env·runbook 이 바뀐다. **키는 그대로 두고** 각 소유 properties(`NotificationDeliveryProperties`, `NotificationRetentionProperties`, `AccountObservationRetentionProperties`)의 기존 양수 검증을 유지한다. 대신 **계약 테스트**를 둔다: 모든 `@Scheduled` 의 placeholder 키를 리플렉션으로 모아, 각 키가 `BatchSchedulingProperties` 필드이거나 위 3개 소유 properties 중 하나에 매핑되는지 단언한다. 새 trigger 가 검증 없이 추가되면 이 테스트가 깨진다. `BatchSchedulingProperties` KDoc 의 "모든 trigger 를 한 곳에서" 문장은 이 구조에 맞게 고친다. — **열린 결정 Q2**

## 2. 삭제 (운영 사용 0)

삭제 직전에 태스크마다 `grep -rn` 으로 main 호출부 0건을 다시 확인하고, 컴파일·테스트로 증명한다.

| 대상 | 처리 |
|---|---|
| `AggregationJob<T>` + `AggregationJobTest` | 삭제 |
| `NotificationDeliveryTransactionService.scrubSentPii`·`redriveFailed` | 삭제. Retention 서비스의 동명 메서드는 그대로 |
| `ExchangeRateClient.fetchConfiguredRate`, `ExchangeRateClientProperties.base/quote`, yml `exchange-rate.base/quote` | 삭제. `ExchangeRateClientTest` 는 `fetch(base, quote)` 로 다시 쓴다. `batch.market.fx-base/quote` 의 `EXCHANGE_RATE_BASE/QUOTE` env 는 그대로 |
| `OwnerAlertProperties.isAnyConfigured` | 삭제 (테스트만 사용) |
| WebSocket `start(sink)`·externalSink 분기 | 삭제. `WebSocketClientShutdownTest` 의 "외부 sink" 2건은 내부 ingestion 경로 검증으로 바꾸거나 지운다. → domain `MarketTickerStream`·`TickerSink` 가 구현체 없는 interface 가 된다 — **D11** |
| `AccountPnlMonitorJob` `accountAlerts == null` 분기 | D2 |
| `AccountRealizedPnlConfiguration.NO_CHANNEL_ROUTING` | 삭제. 설정은 `OwnerAlertRouting` 을 non-null 로 주입받는다(`ifAvailable` 제거). 필요한 테스트는 test fake 로 |

## 3. 중복 통합

### D9. `isCancellation` 8벌 → 1벌

8벌의 의미를 대조했다.
- apps 6벌: `generateSequence(this) { it.cause.takeUnless { c -> c === it } }.take(16).any { InterruptedException || CancellationException }`. 자기 참조 cause 만 끊고, 더 긴 순환은 깊이 16에서 끊는다.
- `DiscordWebhookSenderAdapter`: identity 집합으로 순환을 끊고 깊이 16. 순환 cause 에서 false (테스트 존재).
- `AccountBalanceLog`: 체인 판정 + `Thread.currentThread().isInterrupted`.

체인 판정의 답은 셋이 같다(깊이 제한이 있어 순환에서도 끝나고, 순환 안에 취소 예외가 있으면 둘 다 true, 없으면 둘 다 false). 하나로 모은 구현은 identity 집합 + 깊이 16 으로 한다(불필요한 반복을 하지 않는다). `AccountBalanceLog` 의 스레드 interrupt 검사는 체인과 별개 의미라 그 파일에 `Thread.currentThread().isInterrupted || error.isCancellation()` 으로 남긴다.

apps 와 infra 가 함께 컴파일하는 모듈은 domain 뿐이다. **domain 에 새 파일 `domain/job/Cancellation.kt`**(`fun Throwable.isCancellation(): Boolean`, 순수 Kotlin, 프레임워크 의존 없음)을 추가한다. 기존 domain 파일·시그니처는 바꾸지 않으므로 #218·#219 와 충돌하지 않는다. — **열린 결정 Q1**

### D10. Job lock 기본값 한 곳

지금 `DefaultJobConfigProvider`(JobConfig.kt), `BatchJobProperties`(필드 기본값), yml(`${FX_JOB_LEASE:35s}` 식) 세 곳이 같은 20개 Job 값을 반복한다.

- 값의 정본은 `DefaultJobConfigProvider` 하나다.
- `BatchJobProperties` 필드를 nullable override(`lockKey: String?`, `lease: Duration?`, `executionTimeout: Duration?`, 기본 null)로 바꾸고, `get(jobId)` 가 기본값 위에 override 를 덮는다. 빈 문자열 lockKey 는 "미지정"으로 본다. 범위 검증은 `JobConfig` init 이 그대로 한다.
- yml 은 운영 env 이름을 유지하고 기본값을 비운다(`"${FX_JOB_LEASE:}"`). 실험으로 확인한 바인딩: 빈 placeholder 는 `Duration?` → null, `String?` → `""`.
- 테스트: env/property 로 준 override 가 반영되는지, 아무것도 안 주면 `DefaultJobConfigProvider` 와 같은지 20개 전부 단언.
- runbook 의 env 이름은 바뀌지 않는다. 기본값 표기가 yml 을 가리키는 곳이 있으면 문서 최신화에서 `JobConfig.kt` 로 고친다.

### D11. WebSocket 공통부 추출

- client: infra `websocket` 패키지에 추상 기반 클래스를 두고 생명주기(@PostConstruct 시작, @PreDestroy·root `ContextClosedEvent` 정지, `stopped` 멱등, `HIGHEST_PRECEDENCE`), payload 처리, parse 오류 카운터(`ws.parse.error{exchange}`)와 5회 연속 실패 CRITICAL 을 옮긴다. Binance/Bithumb 는 parse, 구독 메시지, ping 정책(Bithumb client ping 30s / Binance server ping 응답)만 가진다. bean 타입·이름·메트릭 태그·알림 code 는 그대로다.
- `start(sink)` 를 지우면 `MarketTickerStream`(start(sink)/stop)과 `TickerSink` 는 구현·사용처가 없다. **domain `MarketPorts.kt` 에서 두 타입을 지운다**(해당 블록만; #218 이 같은 파일의 `TickerWritePort` 를 지우지만 hunk 가 다르다). — **열린 결정 Q1**
- ingestion: infra `ingestion` 패키지에 추상 기반 클래스(단조 CAS, out-of-order 메트릭, lag 메트릭, 저장 연속 실패 5회 CRITICAL, `latest()`)를 두고 Binance/Bithumb 는 exchange 이름만 넘긴다. `cache.TickerCacheService` 는 import 만 하고 cache 패키지는 고치지 않는다.

### D12. 10초 신선도 상수

apps `application/common/MarketDataFreshness.MAX_OBSERVATION_AGE = 10s` 하나를 두고 `TickerFlushJobs.MAX_TICK_AGE`, `AccountPnlMonitorJob.MAX_QUOTE_AGE`, `TradePreparationEvaluationProperties.maxAge` 기본값이 이를 참조한다. 값은 바꾸지 않는다.

### D13. `OwnerMarketSignalJob.evaluate` 회차당 1회 읽기와 분할

- 회차 시작 시 `pnlLatest.find()`·`openEpisodes?.findOpenEpisode()` 를 각각 lazy 1회 읽는 회차 입력 객체를 만든다. 읽기 실패의 의미는 지금 소비처별 의미를 보존한다: 박스는 실패 시 null 관측(`observe`), hourly·summary 는 실패 시 그 결정만 보류(`attempt`). 취소 예외는 지금처럼 다시 던진다.
- evaluate 를 키·입력 적재 / 관측 / 결정 / 저장 helper 로 나눈다. 결정 순서와 저장 결과는 바꾸지 않는다(기존 통합 테스트가 회귀 방어선).
- 단위 테스트: 박스·hourly·summary 가 모두 필요한 회차에서 `pnlLatest.find()` 1회, `findOpenEpisode()` 1회 호출.

## 4. 테스트 정리

### D14. sleep → latch/await

- `DuplicateJobLockIntegrationTest`: 두 스레드가 각자 `tryAcquire` 를 마친 뒤 내리는 `attempted` latch 를 기다린 다음 release. 두 번째 테스트의 TTL 증가는 sleep 대신 acquire 보다 긴 lease 로 renew 해 단언한다.
- `WebSocketConnectionManagerRegressionTest`: 의미 없는 대기(:110, :132)는 지운다. "일어나야 하는 일"은 latch·Awaitility, "일어나지 않아야 하는 일"(:112, :166, :323, :384)은 Awaitility `during(window)` 유지 단언으로 바꾸고 window 는 설정된 backoff/timeout 에서 유도한다. :114 `isLessThanOrEqualTo(3)` 은 정확한 기대 횟수로 바꾼다. mock 서버 내부 메시지 간격용 sleep(:273, :302)은 대기 단언이 아니라 범위 밖이다.
- 완료 기준 "신규 고정 sleep 0건": diff 의 추가 줄에 `Thread.sleep`·`TimeUnit.*.sleep`·`delay(` 가 없음을 grep 으로 확인한다.

### D15. "Scheduler E2E" 이름

`src/integrationTest/.../scheduler/*E2ETest.kt` 4개는 Job 을 직접 호출한다. `ExchangeRateSchedulerE2ETest` → `FxIngestionJobIntegrationTest`, `PremiumSchedulerE2ETest` → `PremiumRealtimeJobIntegrationTest`, `PremiumAggregationE2ETest` → `PremiumAggregationJobIntegrationTest`, `TickerAggregationE2ETest` → `TickerAggregationJobIntegrationTest` 로 바꾸고 디렉터리·패키지를 `application/job` 으로 맞춘다. startup 중복 케이스(:123-131)는 #215(8fc873a3)에서 이미 지워졌다. 남은 `drainRecordedRequests()` 는 base 가 매 테스트 전 MockWebServer 를 초기화하므로 지운다.

### D16. 고정 Clock

공용 context 의 Clock 은 `Clock.systemUTC()` 다. 대상 테스트(`PremiumSchedulerE2ETest:20`, `DurableNotificationDeliveryIntegrationTest:99,111`(+211,305), `DuplicateJobLockIntegrationTest:27,49`(+61,64), `NotificationDisabledIntegrationTest:80`)는 `FixedClockTestConfig` 를 import 해 Job 과 테스트가 같은 고정 Clock 을 쓴다. 같은 import 조합은 Spring context cache 를 공유하므로 추가 context 는 1개다. DB `UTC_TIMESTAMP()` 로 준비 상태를 만드는 helper(`makeReady`)는 고정 Clock 시각을 쓰도록 바꾼다. Job 이 Clock 을 읽지 않는 순수 데이터 시각은 `FixedClockTestConfig.FIXED_INSTANT` 상수를 쓴다.

### D17. `MutableClock` 12벌 → 1벌

`infrastructure/batch` 에 `java-test-fixtures` 를 켜고 `src/testFixtures/kotlin/io/premiumspread/testing/MutableClock.kt` 하나를 둔다. infra test 는 자동으로, apps test·integrationTest 는 `testImplementation(testFixtures(project(":infrastructure:batch")))` 로 본다(apps 는 이미 infra:batch 를 testImplementation 으로 쓴다). infra 가 apps 를 보지 않으므로 이 방향만 12벌을 1벌로 만든다. 다른 테스트 클래스의 inner `MutableClock` import(12곳)는 모두 이 클래스로 바꾼다. `lockAllConfigurations` 때문에 두 모듈의 `gradle.lockfile` 을 `--write-locks --offline` 으로 갱신한다(외부 의존 추가는 없다).

### D18. assert 없는 테스트

`NotificationDeliveryPropertiesTest` "default timing relation is valid" 에 기본값 관계(lease > poll 등 init 이 검사하는 관계)를 값으로 단언한다.

## 5. 위험

- **#218(domain) 과 `MarketPorts.kt` 동시 편집** — hunk 가 달라 자동 병합될 가능성이 높다. 먼저 머지되는 쪽 뒤에 rebase 한다.
- **#222(supports/build) 와 lockfile** — 이 PR 은 apps/batch·infra/batch lockfile 만 바꾼다.
- **알림 억제 상태가 메모리** — 재기동하면 진행 중 장애의 첫 실패를 다시 알린다(의도).
- **accountAlerts non-null** — 이전에 null 로 돌던 테스트가 계정 알림 행을 더 만들 수 있다. 테스트 단언을 실제 운영 경로 기준으로 고친다.

## 6. 열린 결정 (계약 승인에서 묻는다)

- **(승인: 제안안) Q1 domain 최소 변경 2건**: (a) 새 파일 `domain/job/Cancellation.kt`(isCancellation 1벌), (b) `MarketPorts.kt` 의 미사용 `MarketTickerStream`·`TickerSink` 삭제. 대안: domain 무변경 — isCancellation 은 apps 1벌 + infra 1벌(8→2), domain interface 는 구현 없이 남김.
- **(승인: 제안안, env 키 유지) Q2 poll·scrub·retention trigger 검증**: 키를 옮기지 않고 소유 properties 검증 유지 + 모든 `@Scheduled` 키 커버리지 계약 테스트. 대안: `batch.scheduling.*` 아래로 키 이동(운영 env·runbook 변경).
