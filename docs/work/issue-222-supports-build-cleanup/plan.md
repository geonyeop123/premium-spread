# #222 plan

계약: `dod.md`(FROZEN, 승인 msg_16a869cc1628). 결정: `design.md` D1–D13. 구현은 전부 메인 세션(위임 0 — 태스크가 7개이고 각 태스크가 작다).

## T1 — monitoring: 미사용 metric·health 삭제, readiness 정책 bean (D2·D3·D4·D7, D13 일부)

- 삭제: `supports/monitoring/.../MetricsConfig.kt`, `PremiumMetrics.kt`, `BatchHealthIndicator.kt`, `src/test/.../BatchHealthIndicatorTest.kt`.
- `MonitoringAutoConfiguration`: `@Import(MetricsConfig::class)`·`premiumMetrics` bean 삭제. 새 무조건 bean
  `dependencyReadinessPolicy(environment: Environment): DependencyReadinessHealthIndicator.ApplicationPolicy`
  (`ApplicationPolicy.fromApplicationName(name: String?)` — `api`/`premium-spread-batch` 외 `IllegalStateException`).
  `readinessStateHealthIndicator`는 정책 bean을 받는다(`@ConditionalOnMissingBean(name)` 유지).
- `DependencyReadinessHealthIndicator(availability, policy, environment, dataSources, redisTemplates, ingestionHealth)`:
  `ApplicationPolicy`를 public enum(`API`,`BATCH`)으로, `AVAILABILITY_ONLY`·`checkApplication` 삭제.
- `supports/monitoring/build.gradle.kts`: mockwebserver 버전 제거, lockfile 갱신.
- 테스트
  - 신규 `MonitoringAutoConfigurationMetricsTest`: `SimpleMeterRegistry` + `spring.application.name=api`로 띄우면
    `premium.rate.current`·`ticker.price.current`·`fx.rate.current` meter 0, `metricsConfig`·`premiumMetrics` bean 없음 (AC1).
  - 신규 `MonitoringAutoConfigurationReadinessTest`: 이름 없음/`unknown` → `startupFailure` 원인 `IllegalStateException`;
    사용자 `readinessStateHealthIndicator` bean + `unknown` → 실패; `api`·DB/Redis mock → `policy=db_redis`;
    `premium-spread-batch` + `batch.scheduling.enabled=false` → `policy=db_redis_ingestion` (AC5).
  - `DependencyReadinessHealthIndicatorTest`: 생성자 변경 반영, `unknown application uses availability only` 케이스는
    `ApplicationPolicy.fromApplicationName` 실패 케이스로 대체.
  - `MonitoringAutoConfigurationAlertServiceTest`: `spring.application.name=api` 선언.
  - C1 증거: 신규 `apps/batch/src/integrationTest/.../config/BatchReadinessIntegrationTest`(BatchIntegrationTestBase,
    실제 앱 이름 `premium-spread-batch`) — `readinessStateHealthIndicator` health가 UP·`policy=db_redis_ingestion`.
    api는 기존 `ManagementEndpointIntegrationTest`(readiness UP) + 신규 단언 없이 기존 증거 사용.
- 검증: `./gradlew :supports:monitoring:test --offline`, 이어 `:apps:batch:integrationTest --tests '*BatchReadinessIntegrationTest'`.

## T2 — logging: StructuredLogger 삭제, 텍스트 예외 마스킹, DEBUG 프로필 (D1·D5·D6)

- 삭제 `StructuredLogger.kt`.
- 신규 `MaskingThrowableConverter : ExtendedThrowableProxyConverter` — `throwableProxyToString` 결과에 `LogMaskingFilter.mask`.
- `logback-spring.xml`: `conversionRule maskedEx`, `LOG_PATTERN` 끝 `%maskedMsg%n%maskedEx`, `io.premiumspread` DEBUG를 `<springProfile name="!prd">` 안으로.
- 테스트(`LoggingAutoConfigurationTest`): `텍스트 appender는 예외와 cause 메시지의 민감정보를 마스킹한다`(local 프로필 구성, CONSOLE encoder로
  ILoggingEvent를 encode해 이메일·token 원문 없음·`***MASKED***` 있음·스택 프레임 있음) (AC3);
  `io premiumspread DEBUG는 prd에서 적용되지 않는다`(prd 구성 시 logger level != DEBUG, local 구성 시 DEBUG) (AC4).
- 검증: `./gradlew :supports:logging:test --offline`.

## T3 — modules:jpa → domain 제거 (D8)

- `modules/jpa/build.gradle.kts` `implementation(project(":domain"))` 삭제, lockfile 갱신.
- `JpaAuditingConfiguration.auditingDateTimeProvider(clock)` = `DateTimeProvider { Optional.of(clock.instant()) }`.
- snapshot `:modules:jpa [implementation] -> :domain` 줄 삭제.
- 테스트: 기존 `GradleDependencyGraphSnapshotTest`(AC6). RED = 의존 제거 전 snapshot 줄만 지우고 실패 확인. modules:jpa auditing 테스트(R3).
- 검증: `./gradlew :modules:jpa:test :architecture-tests:architectureTest --tests '*GradleDependencyGraphSnapshotTest' --offline`.

## T4 — modules:redis 미사용 테스트 의존성 (D13)

- `modules/redis/build.gradle.kts` 22–23행만 삭제, lockfile 갱신.
- 검증: `./gradlew :modules:redis:test --offline` (AC12).

## T5 — 테스트 JVM UTC (D9)

- `KotlinLibraryConventionPlugin.java:46` `Asia/Seoul` → `UTC`. root `architectureTest`·각 `integrationTest` task도 같은 convention을 타는지 확인.
- 신규 `io.premiumspread.architecture.TestJvmTimezoneTest`: `ZoneId.systemDefault()==UTC`, `TimeZone.getDefault().id=="UTC"` (AC7).
- 깨지는 테스트: 기본 zone 의존을 고정 Clock·명시 zone으로 고친다. #221(`infrastructure/common/**` cache·redis)·#220(batch) 소유
  운영 코드를 고쳐야만 풀리면 고치기 전에 코디네이터에게 알린다(C2).
- 검증: `./gradlew test architectureTest --parallel --continue --offline`, 통합 영향은 최종 전체 실행에서.

## T6 — TestIsolation 구멍 (D10·D11)

- 신규 `architecture-tests/.../TestIsolationScanner.kt` object:
  - `externalHostViolations(source: String): List<String>` — scheme `(https?|wss?)://` 뒤 authority에서 host 추출, 템플릿 host 위반, 빈 host 건너뜀.
  - `isIsolatedTestHost(host)` 기존 규칙 이동.
  - `includedProjectPaths(settingsText: String): List<String>` — `include(` 블록의 `"…"` 문자열, `//` 주석 제외.
  - `requireMinimumTargets(count: Int, minimum: Int)`.
- `TestIsolationArchitectureTest`: settings 파싱 모듈 목록 사용(빈 목록·디렉터리 없음 실패), 스캔 파일 하한 `MINIMUM_TEST_SOURCE_FILES = 200`.
- `architecture-tests/build.gradle.kts`: architectureTest 입력에 모든 subproject 테스트 소스 디렉터리와 `settings.gradle.kts`.
- 신규 `TestIsolationScannerTest`: 템플릿 외부 URL → 위반, 대상 0 → 실패, settings에 새 include → 목록 포함 (AC9). 픽스처 URL은 scheme을 분리해 조립.
- 검증: `./gradlew :architecture-tests:architectureTest --tests '*TestIsolation*' --offline` (AC9·AC10).

## T7 — coverage 패턴 (D12)

- `config/coverage/exclusions.txt`·루트 `build.gradle.kts` `approvedCoverageExclusions`: generated 2·Dto 2 삭제, `**/config/**` → `**/config/**/*Config.*` (D12 구현 중 정정).
- 검증: `./gradlew verifyCoverageExclusions jacocoTestReport --offline`, XML에서 validator 2개 확인, 전후 수치 기록 (AC11), `jacocoTestCoverageVerification`(R4).
