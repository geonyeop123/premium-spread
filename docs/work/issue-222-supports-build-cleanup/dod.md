---
feature: supports·빌드 정리 (미사용 metrics·logger 제거, 로그 마스킹, 테스트 timezone, 아키텍처 테스트 구멍, coverage 패턴)
slug: issue-222-supports-build-cleanup
status: FROZEN
frozen_at: 2026-12-16 (코디네이터 승인 msg_16a869cc1628)
verdict_commit:
source: https://github.com/geonyeop123/premium-spread/issues/222
---

## 범위

**포함**

- 삭제: `StructuredLogger`, `MetricsConfig`(+`@Import`), `PremiumMetrics`(+bean), `BatchHealthIndicator`(+테스트)
- 텍스트 appender stack trace 마스킹, `io.premiumspread` DEBUG를 prd 밖 프로필로 이동
- readiness 정책: 모르는 `spring.application.name`이면 기동 실패
- `modules:jpa` → `:domain` 의존 제거
- 테스트 JVM timezone UTC 전환과 그로 인해 깨지는 테스트·코드 수정
- `TestIsolationArchitectureTest` 구멍 3개(템플릿 URL, 대상 0개, 하드코딩 모듈 목록) + task 입력
- coverage exclusion 패턴 정정(루트 `approvedCoverageExclusions` 동기화 포함)
- `modules/redis/build.gradle.kts` 미사용 테스트 의존성, `supports/monitoring` mockwebserver 고정 버전

**제외**

- `modules/redis/src/**`(W2-4), `apps/**` 기능 코드, `infrastructure/batch/.../cache/**`
- `apps/batch`·`infrastructure/batch`의 mockwebserver 고정 버전(맡는 파일 밖)
- 새 metric 갱신 경로(PremiumMetrics 대체) 추가

## 기존 gate 조사

| 찾아본 것 | 있었나 | 쓸 수 있나 |
|---|---|---|
| architecture test | `:architecture-tests:architectureTest` (`GradleDependencyGraphSnapshotTest`, `TestIsolationArchitectureTest` 등) | 예 — modules:jpa 의존 제거는 snapshot 테스트, 격리 검사는 기존 클래스 보강 |
| lint 규칙 | ktlint·detekt (CI job 5) | 회귀 방어선으로만 |
| custom gradle task | `verifyCoverageExclusions`, `verifyTestIsolationPolicy`, `jacocoTestReport`, `jacocoTestCoverageVerification`, `harnessCheck` | 예 — exclusion 집합 검증은 `verifyCoverageExclusions` |
| CI job | `quality-gate.yml` 1~7 | 회귀 방어선 |

## 수용기준

| # | 수용기준 (관찰 가능) | 근거 | 출처 | 티어 | 검증 수단 | 검증 명령 | 통과 조건 |
|---|---|---|---|---|---|---|---|
| AC1 | `MonitoringAutoConfiguration`을 `SimpleMeterRegistry`와 함께 띄우면 registry에 `premium.rate.current`·`ticker.price.current`·`fx.rate.current` meter가 없고 `metricsConfig`·`premiumMetrics` bean이 없다 | 항상 0인 gauge 제거 | `요구` | T1 | `신규테스트` `io.premiumspread.monitoring.MonitoringAutoConfigurationMetricsTest` | `./gradlew :supports:monitoring:test --tests 'io.premiumspread.monitoring.MonitoringAutoConfigurationMetricsTest' --offline` | exit 0 |
| AC2 | `StructuredLogger.kt`, `MetricsConfig.kt`, `PremiumMetrics.kt`, `BatchHealthIndicator.kt`, `BatchHealthIndicatorTest.kt`가 저장소에 없고 전체 컴파일이 성공한다 | 죽은 코드 삭제 | `요구` | T2 | `기존` `git ls-files` + `compileTestKotlin` | `git ls-files '*StructuredLogger.kt' '*MetricsConfig.kt' '*PremiumMetrics.kt' '*BatchHealthIndicator*.kt'` | 출력 0줄, AC8 통과 |
| AC3 | local 프로필 텍스트 appender(`CONSOLE`)가 예외(cause 포함) 메시지의 이메일·`token=` 값을 `***MASKED***`로 바꿔 출력하고 원문을 출력하지 않는다 | `%ex` 원문 노출 | `요구` | T1 | `신규테스트` `io.premiumspread.logging.LoggingAutoConfigurationTest` 의 `텍스트 appender*` | `./gradlew :supports:logging:test --tests 'io.premiumspread.logging.LoggingAutoConfigurationTest.텍스트 appender*' --offline` | exit 0 |
| AC4 | `logback-spring.xml`을 prd 프로필로 구성하면 `io.premiumspread` logger의 level이 DEBUG가 아니고, local 프로필이면 DEBUG다 | DEBUG가 prd에 적용됨 | `요구` | T1 | `신규테스트` `io.premiumspread.logging.LoggingAutoConfigurationTest` 의 `io premiumspread DEBUG*` | `./gradlew :supports:logging:test --tests 'io.premiumspread.logging.LoggingAutoConfigurationTest.io premiumspread DEBUG*' --offline` | exit 0 |
| AC5 | `spring.application.name`이 `api`·`premium-spread-batch`가 아니거나 비어 있으면 `MonitoringAutoConfiguration` context가 기동에 실패하고(사용자가 `readinessStateHealthIndicator` bean을 따로 등록한 경우에도), `api`면 readiness detail `policy=db_redis`, `premium-spread-batch`면 `policy=db_redis_ingestion`을 낸다 | 앱 이름 문자열 의존. 재정의 우회 케이스는 codex 스펙 리뷰 ISSUE-1 | `요구`·`리뷰` | T1 | `신규테스트` `io.premiumspread.monitoring.MonitoringAutoConfigurationReadinessTest` | `./gradlew :supports:monitoring:test --tests 'io.premiumspread.monitoring.MonitoringAutoConfigurationReadinessTest' --offline` | exit 0 |
| AC6 | 프로젝트 의존성 그래프에 `:modules:jpa [implementation] -> :domain` 간선이 없고 snapshot이 그것과 일치한다 | foundation 규칙 | `요구` | T1 | `기존` `io.premiumspread.architecture.GradleDependencyGraphSnapshotTest` | `./gradlew :architecture-tests:architectureTest --tests 'io.premiumspread.architecture.GradleDependencyGraphSnapshotTest' --offline` | exit 0 (snapshot 줄 삭제 후) |
| AC7 | 테스트 JVM의 `ZoneId.systemDefault()`가 `UTC`다 | 업무 zone과 다른 테스트 zone | `요구` | T1 | `신규테스트` `io.premiumspread.architecture.TestJvmTimezoneTest` | `./gradlew :architecture-tests:architectureTest --tests 'io.premiumspread.architecture.TestJvmTimezoneTest' --offline` | exit 0 |
| AC8 | UTC 테스트 JVM에서 이슈의 검증 명령이 통과한다 | 이슈 완료 기준 | `요구` | T1 | `기존` gradle tasks | `./gradlew test architectureTest harnessCheck :infrastructure:common:integrationTest :apps:api:integrationTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon` | exit 0 |
| AC9 | `TestIsolationScanner`가 (a) path에 템플릿이 있는 외부 host URL을 위반으로 내고, (b) 스캔 대상 수가 하한 미만이면 실패를 내고, (c) settings 텍스트에 새로 include한 모듈을 스캔 목록에 넣는다 | 이슈 세 구멍 픽스처 | `요구` | T1 | `신규테스트` `io.premiumspread.architecture.TestIsolationScannerTest` | `./gradlew :architecture-tests:architectureTest --tests 'io.premiumspread.architecture.TestIsolationScannerTest' --offline` | exit 0 |
| AC10 | `TestIsolationArchitectureTest`가 settings에서 읽은 모듈의 테스트 소스를 하한 이상 스캔하고 현재 저장소에서 통과한다 | 실제 게이트가 새 스캐너를 씀 | `요구` | T1 | `기존` `io.premiumspread.architecture.TestIsolationArchitectureTest` | `./gradlew :architecture-tests:architectureTest --tests 'io.premiumspread.architecture.TestIsolationArchitectureTest' --offline` | exit 0 |
| AC11 | `verifyCoverageExclusions`가 새 패턴 집합으로 통과하고, `jacocoTestReport` XML에 `BatchZoneConsistencyValidator`·`ProductionDatabaseSettingsValidator` class가 측정 대상으로 나온다 | validator가 제외되던 구멍 | `요구` | T2 | `기존` `verifyCoverageExclusions` + `jacocoTestReport` | `./gradlew verifyCoverageExclusions jacocoTestReport --offline` 후 `grep -c 'ZoneConsistencyValidator\|ProductionDatabaseSettingsValidator' build/reports/jacoco/jacocoTestReport/jacocoTestReport.xml` | exit 0, 각 class 1건 이상. 전후 coverage 수치를 증거 로그·PR에 남긴다 |
| AC12 | `modules:redis`·`supports:monitoring` 테스트가 정리된 의존성으로 컴파일·통과하고 lockfile이 해석 결과와 일치한다 | 미사용·고정 버전 의존성 | `요구` | T1 | `기존` module test | `./gradlew :modules:redis:test :supports:monitoring:test --offline` | exit 0 (`MonitoringAutoConfigurationAlertServiceTest`는 앱 이름 선언 후 통과) |

**기준 개수**: 12개

**분할하지 않는 이유**: 사용자가 이슈 #222 하나로 묶어 정한 범위다(#210 wave 2 W2-5). 각 항목이 수십 줄 규모이고 서로 독립이라 PR을 나누면 병렬 wave의 PR·CI 수만 늘어난다.

**티어 강등 사유**

- AC2 → T2: "파일이 없다"는 사실은 테스트가 참조할 수 없는 대상이다. `git ls-files` 출력 0줄로 재현한다.
- AC11 → T2: `verifyCoverageExclusions`는 집합 일치만 보고, validator가 측정 대상인지는 report XML을 봐야 한다. 새 gate를 만들면 루트 build 파일(맡는 파일 밖)을 더 고쳐야 한다.

## 승인 조건 (msg_16a869cc1628)

- C1: readiness 이름 검증 — 테스트 컨텍스트가 `spring.application.name`을 다른 값으로 쓰는지 grep으로 확인하고, api·batch를 실제 이름으로 띄운 컨텍스트 테스트가 readiness UP을 보이는 것을 증거 로그에 남긴다.
- C2: UTC 전환으로 깨진 곳이 #221(cache·redis·`infrastructure/common/**`)이나 #220(batch) 소유 운영 코드면 운영 코드를 고치지 않고 테스트 쪽(고정 Clock·명시 zone)으로 푼다. 운영 코드를 고쳐야만 풀리면 고치기 전에 코디네이터에게 알린다. (design D9의 "최소 수정"을 이 조건이 대체한다.)
- C3: coverage 변경 전후 수치(overall·domain·application)를 PR 본문에 남긴다.
- [A] 루트 `build.gradle.kts` `approvedCoverageExclusions` 블록 수정 승인. [B] domain `ClockDateTimeProvider`는 남긴다(코디네이터 후속).

## 회귀 방어선

| # | 지켜야 할 동작 | 검증 명령 |
|---|---|---|
| R1 | prd JSON appender의 message·MDC·stacktrace 마스킹 | `./gradlew :supports:logging:test --offline` (기존 `prd JSON appender는…` 테스트) |
| R2 | API·Batch readiness/management endpoint 계약 | `./gradlew :apps:api:integrationTest --offline` (`ManagementEndpointIntegrationTest`) |
| R3 | JPA auditing이 주입된 `Clock` 시각을 쓴다 | `./gradlew :modules:jpa:test :infrastructure:common:integrationTest --offline` |
| R4 | coverage gate 70/85/80 | `./gradlew jacocoTestCoverageVerification --offline` |
| R5 | ktlint·detekt | CI job 5 명령 그대로 |

## 증거 로그

> 구현 중 append only.

## 사람 확인 (T4)

없음.

## 변경 요청

| 대상 | 변경 전 | 변경 후 | 사유 | 승인 |
|---|---|---|---|---|

## 최종 판정

```
DoD VERDICT: issue-222-supports-build-cleanup @ <commit SHA>
  수용기준 표:     12개  (T1 10 · T2 2 · T3 0 · T4 0)
  T1/T2 자동:      12개 중 <p>개 PASS
  T3 기록 제출:    0개 중 0건
  T4 사람 확인:    0개 중 0건 완료, 0건 대기
  변경 요청:       <k>건
  =>
```
