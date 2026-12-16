# 개발자 이해문서 — chore: supports·빌드 정리 (#222)

- PR/MR: (생성 전) — Closes #222
- 브랜치: chore/issue-222-supports-build-cleanup ← dev
- 작성: 2026-12-16 · 문맥: warm

## 1. TL;DR
쓰이지 않는 코드를 지웠다. 항상 0이던 Prometheus gauge 3개(`PremiumMetrics`·`MetricsConfig`)와 `StructuredLogger`·`BatchHealthIndicator`가 대상이다.
텍스트 로그 stack trace에도 마스킹을 적용했고, `io.premiumspread` DEBUG는 prd 밖으로 옮겼다. readiness 정책은 모르는 앱 이름이면 기동에 실패한다.
빌드 쪽에서는 세 가지를 막았다. 테스트 JVM 기본 timezone을 UTC로 바꿨고, `TestIsolationArchitectureTest`의 구멍 3개를 닫았고, 실제 매칭과 어긋나던 coverage exclusion을 정정했다.

## 2. 왜
- **항상 0인 gauge**: `PremiumMetrics`는 bean만 있고 값을 갱신하는 경로가 없었다. 그래서 `premium.rate.current`·`ticker.price.current`·`fx.rate.current`는 Prometheus에 늘 0으로 나갔다. 대시보드·alert 어디서도 쓰지 않는다(이슈 확인). 갱신 경로를 새로 만들지 않고 지운다.
- **텍스트 로그 원문 노출**: prd JSON appender는 stack trace를 마스킹했다. local/dev 텍스트 appender는 logback이 암묵으로 붙이는 `%ex`로 예외 메시지 원문(이메일·token)을 그대로 찍었다.
- **readiness 이름 의존**: 정책은 `spring.application.name` 문자열로 정한다. 이름이 바뀌면 조용히 "availability만 보는" 정책으로 떨어져 DB/Redis가 죽어도 UP이었다.
- **foundation이 domain을 앎**: `modules:jpa`는 `ClockDateTimeProvider` 하나 때문에 `:domain`에 의존했다(`.ai/rules/architecture.md` 모듈 경계 위반).
- **테스트 timezone = 업무 timezone**: 테스트 JVM이 Asia/Seoul이라 기본 zone에 기대는 버그가 테스트에서 드러나지 않았다.
- **아키텍처 테스트 구멍 3개**: 이 테스트는 테스트 코드의 외부 URL을 막는 게이트다. 구멍은 셋이었다.
  - path에 `${...}` 템플릿이 들어간 URL은 `URI.create`가 실패해 조용히 건너뛰었다.
  - 스캔 대상이 0개여도 통과했다.
  - 모듈 목록이 하드코딩이라 새 모듈은 검사하지 않았다.
  - task 입력에 테스트 소스가 없어 위반을 넣어도 UP-TO-DATE로 건너뛰었다.
- **coverage 패턴**: `**/config/**`는 config 패키지의 validator(비즈니스 분기)까지 제외했다. generated/Dto 패턴은 매칭이 0건이었다.
- **제약**: wave 2 병렬 PR(#218~#223)과 겹치지 않게 맡는 파일(`supports/**`, `modules/jpa/**`, `build-logic/**`, `architecture-tests/**`, `config/coverage/**`)만 고쳤다.

## 3. 무엇을 바꿨나

| 영역 | 핵심 파일 | 변경 |
|---|---|---|
| metric·health 삭제 | `supports/monitoring/.../MetricsConfig.kt`, `PremiumMetrics.kt`, `BatchHealthIndicator.kt`(+Test) | 삭제. `MonitoringAutoConfigurationMetricsTest`가 meter와 bean이 없음을 단정한다 |
| readiness 정책 | `MonitoringAutoConfiguration.kt`, `DependencyReadinessHealthIndicator.kt` | 무조건 bean `dependencyReadinessPolicy`가 이름을 `API`·`BATCH`로 바꾸고, 그 밖이면 `IllegalStateException`을 낸다. `AVAILABILITY_ONLY`는 제거했다 |
| logger 삭제 | `supports/logging/.../StructuredLogger.kt` | 삭제 |
| 로그 마스킹 | `MaskingThrowableConverter.kt`(신규), `logback-spring.xml` | 패턴 끝에 `%maskedEx`를 쓰고 줄 단위로 `LogMaskingFilter.mask`를 적용한다. DEBUG logger는 `<springProfile name="!prd">` 안으로 옮겼다 |
| jpa 의존 | `modules/jpa/build.gradle.kts`, `JpaAuditingConfiguration.kt`, 의존성 snapshot | `:domain` 의존을 제거했다. `DateTimeProvider { Optional.of(clock.instant()) }` |
| redis 테스트 의존 | `modules/redis/build.gradle.kts`, `modules/redis/gradle.lockfile` | 미사용 testcontainers `testImplementation` 2줄을 지웠다(testFixtures 선언은 유지) |
| 테스트 timezone | `build-logic/.../KotlinLibraryConventionPlugin.java`, `TestJvmTimezoneTest.kt`(신규) | `user.timezone=UTC` |
| 격리 검사 | `TestIsolationScanner.kt`(신규), `TestIsolationScannerTest.kt`(신규), `TestIsolationArchitectureTest.kt`, `architecture-tests/build.gradle.kts` | 정규식으로 host를 뽑는다. 하한은 200개다. settings include를 파싱해 Gradle leaf project와 대조한다. 테스트 소스와 settings를 task 입력으로 선언했다 |
| coverage | `config/coverage/exclusions.txt`, 루트 `build.gradle.kts` `approvedCoverageExclusions` | 아래 5절 |
| 증거용 테스트 | `apps/batch/src/integrationTest/.../BatchReadinessIntegrationTest.kt`(신규) | 실제 이름 `premium-spread-batch`로 readiness UP(`policy=db_redis_ingestion`)을 확인한다. 코디네이터 승인 조건 C1 |

맡는 파일 밖을 고친 곳은 세 군데다. 루트 `build.gradle.kts`의 approved 블록은 코디네이터 승인 [A]를 받았다. `modules/redis/gradle.lockfile`은 의존을 지운 데 따른 결과다. `BatchReadinessIntegrationTest`는 C1 증거다.

## 4. 설계

readiness 정책 결정 — 이름 검증이 readiness bean 재정의로 우회되지 않게 별도 무조건 bean에 둔다.

```mermaid
flowchart TD
  N["spring.application.name"] --> P{"dependencyReadinessPolicy bean<br/>(무조건 생성)"}
  P -->|api| A["API: db_redis"]
  P -->|premium-spread-batch| B["BATCH: db_redis_ingestion"]
  P -->|그 밖 / 미설정| F["IllegalStateException → 기동 실패"]
  A --> R["readinessStateHealthIndicator<br/>(@ConditionalOnMissingBean)"]
  B --> R
```

TestIsolation 게이트 — 스캔 대상 결정과 판정.

```mermaid
flowchart LR
  S["settings.gradle.kts include 파싱"] --> C{"Gradle leaf project 목록과 같은가<br/>(system property)"}
  C -->|다름| X1["실패: 동적 include"]
  C -->|같음| D["각 모듈 src/test·testFixtures·integrationTest·architectureTest"]
  D --> M{"파일 수 ≥ 200"}
  M -->|아니오| X2["실패: 대상 부족"]
  M -->|예| U["URL 정규식 → authority에서 host"]
  U --> H{"host"}
  H -->|"loopback·localhost·테스트 host"| OK["통과"]
  H -->|"외부 또는 $ · { 포함"| X3["위반"]
```

## 5. 주요 결정과 버린 대안
- **readiness: 모르는 이름이면 기동 실패.** 대안은 정책을 명시 property로 받는 것이었다. 그러려면 `apps/**` yml을 고쳐야 해서 병렬 PR(#219·#220)과 충돌하므로 버렸다. 검증을 조건부 readiness bean 안에만 두는 안도 버렸다. 사용자가 그 bean을 재정의하면 검증이 사라진다(codex 스펙 리뷰 ISSUE-1).
- **gauge: 삭제.** 갱신 경로를 새로 만드는 안은 범위 밖이다. 쓰는 곳이 없다.
- **coverage 패턴: `**/config/**/*Config.*`.** 처음 적은 `**/*Config.*`는 config 패키지 밖의 `JobConfig`(require 검증), domain `ForeignPerpSymbolConfig`, `ExchangeWebClientConfig`·`WebSocketConnectionConfig`·`RedisConfig`·`RedissonConfig`를 새로 제외했다. class 비교로 이를 발견해 config 패키지로 좁혔다. 지금 제외되는 config 클래스는 `ClockConfig`·`WebMvcConfig`뿐이다.
- **host 추출: `URI.create` 대신 정규식.** `URI.create`는 템플릿이 든 path에서 예외를 내고, 그 URL은 건너뛰어졌다. authority만 직접 잘라 host를 본다. host 자체에 `$`·`{`가 있으면 정적으로 격리를 증명할 수 없으므로 위반이다. host가 비면 연결 대상이 아니므로 건너뛴다.
- **모듈 목록: settings 파싱 + Gradle 대조.** 파싱만으로는 변수·반복문으로 만든 include를 놓친다(codex 집중 리뷰). 그래서 Gradle이 계산한 leaf project 목록을 system property로 넘겨 두 집합이 같은지 본다. 중간 project(`:apps` 등)는 소스가 없어 제외한다.
- **로그 마스킹: 줄 단위.** 출력 전체에 한 번에 mask를 적용하면 메시지가 `token`으로 끝날 때 값 패턴이 줄바꿈을 넘어 다음 줄 `\tat`를 `***MASKED***`로 가렸다(리뷰 지적, RED 확인).
- **보류한 리뷰 지적 2건.**
  - 문자열 연결로 쪼갠 URL(`"htt" + "ps://..."`)은 정적 텍스트 스캐너로는 판정할 수 없다. 이 문제는 설계 D10 범위 밖이다.
  - `TestJvmTimezoneTest`는 architectureTest JVM 하나만 확인한다. 설정은 `withType(Test).configureEach`로 모든 Test task에 걸리고 덮어쓰는 모듈은 없다. 모든 task를 교차 검사하려면 루트 `verifyTestIsolationPolicy`를 고쳐야 하는데, 이는 맡는 파일 밖이다.

## 6. 동작 확인 방법
```bash
./gradlew :supports:monitoring:test :supports:logging:test :modules:jpa:test :modules:redis:test --offline
./gradlew :architecture-tests:architectureTest --offline     # TestIsolationScannerTest, TestJvmTimezoneTest, GradleDependencyGraphSnapshotTest
./gradlew :apps:batch:integrationTest --tests '*BatchReadinessIntegrationTest' --offline   # Docker 필요
./gradlew verifyCoverageExclusions jacocoTestReport jacocoTestCoverageVerification --offline
# 이슈 완료 기준 전체
./gradlew test architectureTest harnessCheck :infrastructure:common:integrationTest :apps:api:integrationTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon
```
- 게이트가 실제로 도는지 보려면 `supports/logging/src/test/kotlin`에 외부 URL 문자열 파일을 하나 둔다. architectureTest가 UP-TO-DATE로 건너뛰지 않고 실패한다. 확인 후 지운다.
- coverage(LINE, `./gradlew test` exec 기준):

| 범위 | 전 (dev 9a9e84b) | 후 |
|---|---|---|
| overall | 10242/12839 = 79.77% | 10292/12774 = 80.57% |
| domain | 4493/4577 = 98.16% | 98.16% |
| application | 2342/2628 = 89.12% | 89.12% |

## 7. 후속·리스크·함정
- **앱 이름을 바꾸면 기동이 멈춘다.** 의도된 동작이다. `spring.application.name`을 바꿀 때는 `DependencyReadinessHealthIndicator.ApplicationPolicy`도 같이 바꾼다. `MonitoringAutoConfiguration`을 띄우는 새 테스트 컨텍스트에는 이름을 선언해야 한다.
- **UTC 테스트 JVM.** 업무 zone이 필요한 테스트는 `ZoneId.of("Asia/Seoul")`를 명시한다. `ZoneId.systemDefault()`에 기대는 새 테스트는 KST와 UTC 날짜 경계에서 틀린다.
- **settings.gradle.kts include는 문자열 리터럴로 쓴다.** 변수로 include하면 `TestIsolationArchitectureTest`가 Gradle 목록과 다르다며 실패한다. 실패 메시지가 그렇게 안내한다.
- **테스트 소스 하한 200개.** 테스트를 대량으로 지우면 하한 미만이 되어 실패한다. 그때는 `MINIMUM_TEST_SOURCE_FILES`를 근거와 함께 내린다.
- **logback-spring.xml은 CRLF/LF 혼합 파일이다.** 편집기가 줄바꿈을 통째로 바꾸면 diff가 파일 전체로 커진다.
- **후속**
  - domain `ClockDateTimeProvider`는 이제 쓰는 곳이 없다. 코디네이터가 후속으로 정리한다(승인 [B]).
  - `apps/batch`·`infrastructure/batch`의 mockwebserver 고정 버전은 맡는 파일 밖이라 남겼다.
