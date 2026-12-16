# 개발자 이해문서 — refactor: batch Job 실행 정책·테스트 전용 경로 제거·중복 통합 (#220)

- PR/MR: https://github.com/geonyeop123/premium-spread/pull/238 · 이슈 https://github.com/geonyeop123/premium-spread/issues/220
- 브랜치: `refactor/issue-220-batch-job-policy` ← `dev`
- 작성: 2026-12-16 · 문맥: warm (구현 세션이 직접 작성)
- 같은 폴더: [design.md](design.md) · [plan.md](plan.md) · [dod.md](dod.md)

## 1. TL;DR

- Job 실패 Slack 알림(`BATCH_JOB_FAILED`)을 JobId×예외 클래스 단위로 묶는다. 연속 실패 시작과 새 원인은 바로 알리고, 같은 원인은 10분에 한 번만 알린다. 복구하면 `BATCH_JOB_RECOVERED` 를 한 번 보낸다.
- 운영에서 아무도 부르지 않던 경로(`AggregationJob`, 테스트 전용 래퍼, `start(TickerSink)`, `exchange-rate.base/quote` 등)를 지웠다. 계정 손익 Job 의 zone 과 FX pair 는 설정에서 주입한다.
- 8벌이던 `isCancellation` 과 12벌이던 테스트 `MutableClock` 을 한 벌로 모으고, Job lock 기본값은 `DefaultJobConfigProvider` 한 곳에만 둔다. WebSocket client·ingestion 공통부도 기반 클래스로 모았다. 테스트의 고정 sleep 과 system clock 의존을 걷어냈다.

## 2. 왜

- **알림 폭주:** `JobExecutor` 는 실패할 때마다 CRITICAL 을 보냈다. Redis 가 죽으면 1초 주기 Job 4종이 초당 4건을 넣었고, 용량 100짜리 알림 큐가 넘쳐 정작 다른 알림이 버려졌다. 복구됐다는 신호도 없었다.
- **설정과 어긋나는 하드코딩:** `AccountPnlMonitorJob` 은 zone 과 `hourlyReportEnabled` 에 생성자 기본값이 있었다. 그래서 설정이 값을 넘기지 않아도 컴파일됐다. 두 계정 손익 Job 은 FX 를 `USD/KRW` 로 고정해 조회했다.
- **죽은 코드와 중복:** #210 전수조사가 찾은 "테스트만 쓰는 운영 경로"와 복붙 중복(취소 판정 8벌, lock 기본값 3곳, WebSocket 공통부 2벌, `MutableClock` 12벌)이 있었다. 고칠 때마다 한쪽만 바뀌는 위험이 있었다.
- **제약:**
  - 수정 범위는 `apps/batch/**` 와 `infrastructure/batch/**` 다. cache 패키지는 #221 이 맡는다.
  - domain 은 승인받은 3건(`Cancellation.kt` 신규, `MarketTickerStream`·`TickerSink` 삭제)만 고친다.
  - 운영 env 키 이름은 바꾸지 않는다.

## 3. 무엇을 바꿨나

| 묶음 | 핵심 파일 | 내용 |
|---|---|---|
| 실패 알림 정책 | `apps/batch/.../application/common/JobFailureAlertPolicy.kt`(신규), `JobExecutor.kt` | 억제·복구 판정. 알림을 넘기다 예외가 나면 그 결정을 되돌린다(`onAlertNotSent`) |
| zone·FX 주입 | `AccountPnlMonitorJob.kt`, `AccountRealizedPnlJob.kt`, `config/AccountPnlMonitorConfiguration.kt`, `config/AccountRealizedPnlConfiguration.kt` | zone 과 `hourlyReportEnabled` 를 필수 인자로 바꿨다. `accountAlerts` 는 non-null 이다. FX 는 `BatchMarketProvider` 의 fxBase/fxQuote 로 조회한다 |
| 스케줄링 조건 | `interfaces/scheduling/ConditionalOnBatchScheduling.kt`, infra `OwnerAlertChannelConfiguration`·`AccountPnlMonitorAdapterConfiguration` | bare `scheduling.enabled` 를 더 이상 보지 않는다. `batch.scheduling.enabled` 만 본다 |
| trigger 검증 | `config/BatchSchedulingProperties.kt`, `ScheduledTriggerValidationContractTest` | account-pnl 두 trigger 를 양수로 검증한다. 모든 `@Scheduled` 키가 검증되는 properties 에 매핑되는지 계약 테스트로 확인한다 |
| 삭제 | `AggregationJob`, `NotificationDeliveryTransactionService.scrubSentPii/redriveFailed`, `ExchangeRateClient.fetchConfiguredRate`, `ExchangeRateClientProperties.base/quote`, `OwnerAlertProperties.isAnyConfigured`, WebSocket `start(sink)`, `NO_CHANNEL_ROUTING`, domain `MarketTickerStream`·`TickerSink` | 운영 호출 0건을 grep·컴파일·테스트로 확인한 뒤 지웠다. 리플렉션 테스트 `TestOnlyPathRemovalTest` 가 다시 생기지 않게 막는다 |
| 취소 판정 1벌 | `domain/.../job/Cancellation.kt` | identity 집합으로 순환을 끊고 깊이 16까지 본다. 앱·infra 8곳이 이 하나를 쓴다 |
| lock 기본값 1곳 | `config/BatchJobProperties.kt`, `application.yml` `batch.jobs` | 필드는 nullable override 다. yml 은 `${FX_JOB_LEASE:}` 처럼 빈 placeholder 만 둔다 |
| WebSocket 공통부 | infra `websocket/AbstractExchangeWebSocketClient`, `ingestion/AbstractTickerIngestion` 계열 | 생명주기, parse 오류 카운터, 5회 연속 실패 CRITICAL, 단조 CAS 를 기반 클래스로 옮겼다 |
| 회차당 1회 읽기 | `application/job/ownermarket/OwnerMarketSignalJob.kt` | 손익·열린 에피소드를 lazy 로 한 번만 읽는다. evaluate 는 관측·결정·저장 helper 로 나눴다 |
| 테스트 정리 | `src/integrationTest/.../application/job/*JobIntegrationTest`(이름 변경), `DuplicateJobLockIntegrationTest`, `WebSocketConnectionManagerRegressionTest`, infra `src/testFixtures/.../MutableClock.kt` | sleep 을 latch·Awaitility 로 바꿨다. Clock 은 고정이다. `MutableClock` 은 testFixtures 한 벌이다 |

## 4. 설계

실패 알림 판정 흐름(종료 신호 전):

```mermaid
sequenceDiagram
    participant E as JobExecutor
    participant P as JobFailureAlertPolicy
    participant A as OperatorAlert
    E->>E: recordCompletion(result)
    alt Failure
        E->>P: onFailure(jobId, 예외 FQN, now)
        alt 새 streak / 새 원인 / cooldown 경과
            P-->>E: FailureAlert(연속 실패, 억제 수)
            E->>A: send(BATCH_JOB_FAILED)
            opt send 예외
                E->>P: onAlertNotSent(...) 결정 되돌림
            end
        else cooldown 안 같은 원인
            P-->>E: null (억제 수 +1)
        end
    else Success
        E->>P: onSuccess(jobId)
        P-->>E: Recovery 또는 null
        opt Recovery
            E->>A: send(BATCH_JOB_RECOVERED)
        end
    else Skipped
        Note over E,P: 정책을 부르지 않는다
    end
```

알림 동작 전후:

| 상황 | 변경 전 | 변경 후 |
|---|---|---|
| 첫 실패 | CRITICAL 1건 | CRITICAL 1건(같은 메시지·attribute) |
| 같은 원인 연속 실패, 10분 안 | 매번 CRITICAL | 억제(debug 로그, 억제 수 누적) |
| 같은 원인, 마지막 알림 뒤 10분 경과 | 매번 CRITICAL | CRITICAL 1건 + `consecutive_failures`·`suppressed` |
| 같은 streak 안 다른 예외 클래스 | 매번 CRITICAL | 그 원인 첫 실패에 CRITICAL 1건 |
| 실패 뒤 첫 성공 | 없음 | `BATCH_JOB_RECOVERED` INFO 1건 (`consecutive_failures`·`suppressed`·`failing_since`) |
| Skipped(lock 미획득·shutdown) | 없음 | 없음. streak 을 시작하지도 끝내지도 않는다 |
| 종료 신호 뒤 결과 | 알림 없음 | 알림 없음(정책도 부르지 않는다) |
| 알림 enqueue 예외 | 로그만 | 로그 + 결정을 되돌려 다음 실패가 다시 알린다 |

## 5. 주요 결정과 버린 대안

- **원인 키는 예외 클래스 FQN 이다.** 메시지에는 시각·주소가 섞여 매번 달라진다. 같은 클래스 안의 다른 원인(예: 다른 Redis 명령 실패)은 한 원인으로 묶인다. 버린 대안은 메시지 해시다. 이 방식은 억제가 거의 일어나지 않는다.
- **cooldown 10분은 상수다.** 설정 키를 만들지 않았다(과도한 추상화 금지). 바꿀 요구가 생기면 그때 property 로 올린다.
- **억제 상태는 프로세스 메모리다.** 재기동하면 진행 중 장애의 첫 실패를 한 번 더 알린다. 이 중복은 의도했다. Redis·DB 에 상태를 두면 바로 그 저장소 장애 때 알림이 막힌다.
- **enqueue 실패는 되돌리고, 조용히 버려진 알림은 못 잡는다.** codex 리뷰가 "넘기지 못한 첫 알림이 10분 억제를 연다"고 지적했다. domain `OperatorAlert.send` 는 `Unit` 을 돌려주는 계약이다. 그래서 예외만 실패로 본다. `BoundedOperatorAlertAdapter` 가 큐 포화로 버린 알림은 성공처럼 보인다. 이건 남는 한계다(metric `outcome=dropped` 로 본다). 버린 대안은 포트가 수락 여부를 돌려주게 바꾸는 것이다. 이번 승인된 domain 범위 밖이다.
- **isCancellation 은 domain 에 둔다.** apps 와 infra 가 함께 보는 모듈은 domain 뿐이다. 순수 Kotlin 확장 함수라 domain 의존 규칙에 맞는다. 버린 대안은 apps 1벌 + infra 1벌(8→2)이다.
- **trigger 키는 옮기지 않았다.** poll·scrub·retention trigger 는 운영 env 가 이미 쓰는 키다. 키를 옮기면 env·runbook 이 바뀐다. 그래서 각 소유 properties 의 검증을 두고, 모든 `@Scheduled` 키를 훑는 계약 테스트로 빠진 검증을 잡는다.
- **비기본 FX pair 테스트는 `KRW/USD` 역방향으로 했다.** domain `Currency` 는 KRW·USD 둘뿐이라 EUR 을 쓸 수 없다. 기본 pair(`USD/KRW`)를 하드코딩하면 실패한다는 판별력은 같다. 이 변경 요청은 승인받았다(dod `## 변경 요청`).

## 6. 동작 확인 방법

- 알림 정책: `./gradlew :apps:batch:test --tests 'io.premiumspread.application.common.JobFailureAlertPolicyTest' --tests 'io.premiumspread.application.common.JobExecutorTest' --offline`
- lock 기본값 동등성(env 를 비웠을 때와 줬을 때): `./gradlew :apps:batch:test --tests 'io.premiumspread.config.BatchJobPropertiesTest' --offline`
- 삭제 회귀 방지: `./gradlew :apps:batch:test --tests 'io.premiumspread.TestOnlyPathRemovalTest' --offline`
- 회차당 1회 읽기: `./gradlew :apps:batch:test --tests 'io.premiumspread.application.job.ownermarket.OwnerMarketSignalJobTest' --offline`
- 전체: `./gradlew test architectureTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon` (Docker 필요)
- 기준별 명령과 RED/GREEN 기록은 [dod.md](dod.md) 증거 로그에 있다.

## 7. 후속·리스크·함정

- **조용히 버려진 알림:** 위 5절. 큐 포화로 첫 알림이 버려지면 그 원인은 최대 10분 동안 다시 알리지 않는다.
- **streak 은 Success 로만 끝난다.** 계속 Skipped 만 나는 Job(lock 을 다른 인스턴스가 쥠)은 이전 streak 을 그대로 들고 있다. 성공하면 그때 복구 알림이 간다.
- **빈 `BATCH_SCHEDULING_ENABLED`:** 전에는 apps 쪽 SpEL 이 빈 값에서 기동 실패했다. 지금은 `ConditionalOnProperty(havingValue = "true")` 라 스케줄링이 꺼진다. infra 쪽 조건은 원래 이 의미였고, 이제 두 쪽이 같다.
- **빈 lockKey env:** 이제 기본 lockKey 로 떨어진다. 전에는 빈 키로 기동에 실패했다.
- **로그 문자열이 바뀌었다.**
  - `OwnerMarketSignalJob` 읽기 실패 source 가 `pnl-latest` 에서 `pnl` 로 바뀌었다.
  - WebSocket 로그의 거래소 이름이 소문자 tag 로 바뀌었다.
  - 이 문자열로 거는 로그 검색이 있으면 고쳐야 한다.
- **`application.yml` 줄바꿈:** CRLF 가 LF 로 바뀌었다. diff 에는 47줄로 크게 보이지만 내용 변경은 `batch.jobs` 블록과 주석, `exchange-rate.base/quote` 삭제뿐이다.
- **WebSocket 테스트 시간 창:** "일어나지 않아야 하는 일" 단언은 `during(750ms)` 이다. 실제 동작 간격과의 여유는 250ms 다. 느린 CI 에서 흔들리면 창을 늘리지 말고 원인을 본다.
- **Premium/Ticker 통합 테스트:** 시스템 Clock 을 autowire 하는 곳이 남아 있다(이번 대상 밖).
