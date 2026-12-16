# #222 supports·빌드: 쓰지 않는 metrics·logger 제거, 로그 마스킹, 테스트 timezone, 아키텍처 테스트 구멍, coverage 패턴

- 이슈: https://github.com/geonyeop123/premium-spread/issues/222 (상위 #210 wave 2, W2-5)
- 트랙: **L** — 근거: `supports:logging`·`supports:monitoring`·`modules:jpa`·`build-logic`·`architecture-tests`·
  `config/coverage` 6곳에 걸친다. 각 변경은 작고 서로 독립이며 L 위험 영역(동시성·인증·금액·스키마·외부 계약)은 없다.

## 확인한 사실 (dev 9a9e84b 기준)

- `StructuredLogger`, `MetricsConfig`(팩토리 9개), `PremiumMetrics.updatePremium/updateFxRate`, `BatchHealthIndicator`는
  main 코드 어디서도 부르지 않는다(grep: 자기 파일, `MonitoringAutoConfiguration`의 `@Import`/bean 등록, `BatchHealthIndicatorTest`뿐).
- `premium.rate.current`·`ticker.price.current`·`fx.rate.current`(Prometheus 이름 `*_current`)를 쓰는 대시보드·alert rule은 없다.
  `docker/grafana/`에는 `prometheus.yml` scrape 설정과 datasource provisioning만 있다. → 이슈 기본안(삭제).
- prd yml(`apps/*/application-prd.yml`)은 이미 `logging.level.io.premiumspread: INFO`라, logback의 공통 DEBUG는 yml에 덮인다.
  그래도 logback 파일 자체가 prd에 DEBUG를 주지 않게 고친다(이슈 결정).
- JSON appender(`CONSOLE_JSON`/`FILE_JSON`)는 `MaskingJsonGeneratorDecorator`가 stack_trace 문자열까지 마스킹한다(기존 테스트가 증명).
  구멍은 텍스트 appender(`CONSOLE`·`FILE`)의 암묵 `%ex`다.
- 테스트 소스의 URL 중 `URI.create`가 실패하는 것: `http://127.0.0.1:$port$path`(검사 건너뜀), `https:///nohostQ7`(host 없음).
- `config/coverage/exclusions.txt`의 `**/*Dto*.*`·`**/*Dtos*.*`는 파일 이름(`PremiumDtos.kt`)을 노린 패턴인데 jacoco는
  class 파일 이름(`PremiumCriteria`, `PremiumResult$Detail`)으로 매칭하므로 아무것도 제외하지 않는다. Kotlin 컴파일 결과에는
  generated 디렉터리·`*Generated*` 클래스도 없다(kapt·ksp 미사용). 실측 표는 plan.md T7.
- `**/config/**`에만 걸리는 class(다른 패턴에 안 걸림) 17개: validator 2개(`BatchZoneConsistencyValidator`,
  `ProductionDatabaseSettingsValidator`+Companion), `apps/batch` config 패키지의 `*EnabledCondition` 5종(+Companion)과
  `OwnerAlertReadiness`(property 분기 보유), `ClockConfig`·`WebMvcConfig`(순수 wiring).
- 기준선 coverage(dev 9a9e84b, `./gradlew test jacocoTestReport`, LINE): overall 10242/12839 = **79.77%**,
  `io/premiumspread/domain` 4493/4577 = **98.16%**, `io/premiumspread/application` 2342/2628 = **89.12%**.
  첫 실행에서 `infrastructure:api` `RedisRefreshSessionStoreIntegrationTest`가 Ryuk 연결 실패(병렬 Docker 부하)로
  initializationError, 단독 재실행에서 통과.

## 결정

| # | 결정 | 근거 |
|---|---|---|
| D1 | `StructuredLogger.kt`를 지운다 | 이슈 "정해진 것" |
| D2 | `MetricsConfig.kt`와 `MonitoringAutoConfiguration`의 `@Import(MetricsConfig::class)`를 지운다 | 이슈 "정해진 것" |
| D3 | `PremiumMetrics.kt`와 `premiumMetrics` bean을 지운다. 갱신 경로를 새로 만들지 않는다 | 대시보드·alert 사용처 0 → 이슈 기본안 |
| D4 | `BatchHealthIndicator.kt`와 `BatchHealthIndicatorTest.kt`를 지운다 | 이슈 "정해진 것" |
| D5 | 텍스트 패턴 끝에 `%maskedEx`를 명시한다. `MaskingThrowableConverter`는 logback `ExtendedThrowableProxyConverter`를 상속해 출력 문자열에 `LogMaskingFilter.mask`를 적용한다 | `ThrowableHandlingConverter`가 패턴에 있으면 logback이 `%ex`를 암묵 추가하지 않는다. 예외 메시지·cause 메시지 모두 같은 마스킹 정책을 탄다 |
| D6 | `<logger name="io.premiumspread" level="DEBUG"/>`를 `<springProfile name="!prd">` 블록 안으로 옮긴다 | prd만 빼면 local·test·dev·default의 현재 동작이 그대로다 |
| D7 | readiness 정책은 `MonitoringAutoConfiguration`의 **무조건 bean** `dependencyReadinessPolicy`(타입 `DependencyReadinessHealthIndicator.ApplicationPolicy`)가 한 번 정한다. `spring.application.name`이 `api`→API, `premium-spread-batch`→BATCH, 그 밖(미설정 포함)은 `IllegalStateException`으로 **기동 실패**. `AVAILABILITY_ONLY` 정책은 없앤다. `readinessStateHealthIndicator` bean(`@ConditionalOnMissingBean` 유지)은 이 정책 bean을 생성자로 받는다. 따라서 readiness bean을 다른 곳에서 재정의해도 이름 검증은 건너뛰지 않는다. 기존 `MonitoringAutoConfigurationAlertServiceTest` 컨텍스트는 `spring.application.name=api`를 선언하도록 고친다(MonitoringAutoConfiguration을 띄우는 테스트는 이것뿐 — grep 확인) | 이슈가 허용한 두 안 중 "모르는 이름이면 기동 실패". 명시 property 안은 `apps/**` yml을 고쳐야 해 병렬 PR(#219·#220)과 충돌 지점이 생긴다. 이름이 바뀌면 조용히 UP으로 떨어지는 대신 기동이 멈춘다. 검증을 조건부 bean 안에만 두면 재정의로 우회된다(codex 스펙 리뷰 ISSUE-1) |
| D8 | `modules:jpa`의 `implementation(project(":domain"))`을 지우고, `JpaAuditingConfiguration`은 `DateTimeProvider { Optional.of(clock.instant()) }`를 직접 만든다. architecture snapshot의 `:modules:jpa [implementation] -> :domain` 줄을 지운다 | foundation 모듈은 domain을 모른다(`.ai/rules/architecture.md` 모듈 경계) |
| D9 | 테스트 JVM `user.timezone`을 `UTC`로 바꾼다. 깨지는 테스트는 원인(기본 zone 의존)을 고친다. 깨진 곳이 #221(cache·redis·`infrastructure/common/**`)·#220(batch) 소유 운영 코드면 운영 코드는 고치지 않고 테스트 쪽(고정 Clock·명시 zone)으로 푼다. 운영 코드를 고쳐야만 풀리면 고치기 전에 코디네이터에게 알린다(승인 조건 C2) | 이슈 "정해진 것". 업무 zone 기본값(Asia/Seoul)과 다르게 둬야 기본 zone 의존 버그가 드러난다 |
| D10 | `TestIsolationArchitectureTest`: (a) URL host를 `URI.create` 대신 정규식으로 authority에서 직접 뽑는다 — path·query의 템플릿과 무관하게 host를 검사하고, host 자체가 템플릿(`$`·`{`)이면 위반으로 본다(정적으로 격리를 증명 못 함). host가 비면 연결 대상이 아니므로 건너뛴다. (b) 스캔한 테스트 소스 파일 수가 하한(현재 수의 절반 수준 고정값) 미만이면 실패. (c) 모듈 목록은 `settings.gradle.kts`의 `include(...)`를 파싱해 얻고, 파싱 결과가 비거나 디렉터리가 없으면 실패. (d) `architectureTest` task 입력에 모든 subproject의 테스트 소스 디렉터리와 `settings.gradle.kts`를 추가한다 | 이슈 세 구멍 + (d)는 같은 구멍의 Gradle 측: 지금은 production source만 입력이라 테스트 파일에 위반을 넣어도 UP-TO-DATE로 건너뛴다 |
| D11 | 순수 로직(host 추출·격리 host 판정·settings 파싱·하한 판정)은 `TestIsolationScanner` object로 빼고 `TestIsolationScannerTest`가 픽스처로 세 위반(템플릿 외부 URL, 대상 0개, settings에 새 모듈)을 잡는지 확인한다. 픽스처 문자열은 스캐너 자신에게 걸리지 않게 scheme을 분리해 조립한다 | 완료 기준 "픽스처로 확인" |
| D12 | coverage exclusion: `**/generated/**`, `**/*Generated*.*`, `**/*Dto*.*`, `**/*Dtos*.*`를 지운다(매칭 0). `**/config/**`를 `**/config/**/*Config.*`로 바꾼다(구현 중 정정: 처음 적은 `**/*Config.*`는 config 패키지 밖의 `JobConfig`(require 검증)·domain `ForeignPerpSymbolConfig`·`RedissonConfig` 등 6개를 새로 제외해 아래 의도와 어긋났다)(`ClockConfig`·`WebMvcConfig`만 유지 제외, validator 2개·Condition 5종·`OwnerAlertReadiness`는 측정 대상). 루트 `build.gradle.kts`의 `approvedCoverageExclusions`를 같은 집합으로 맞춘다 | testing.md: exclusion은 generated·순수 wiring·field-only DTO로 제한, 비즈니스 분기(validator·condition)는 넣지 않는다. application `*Criteria`/`*Result`는 `from()` 매핑이 있어 field-only가 아니므로 새 DTO 패턴을 만들지 않는다. `approvedCoverageExclusions`는 `verifyCoverageExclusions` 게이트의 짝이라 같이 바꿔야 한다(맡는 파일 밖이지만 이 블록만 고친다) |
| D13 | `modules/redis/build.gradle.kts`의 `testImplementation("org.testcontainers:testcontainers")`·`("org.testcontainers:junit-jupiter")`를 지운다(테스트에서 import 0, testFixtures는 자기 선언 유지). `supports/monitoring`의 mockwebserver는 버전 없이 Spring Boot BOM 관리 버전을 쓴다. 바뀐 lockfile만 `--write-locks`로 갱신한다 | 이슈 "정해진 것". `apps/batch`·`infrastructure/batch`의 같은 하드코딩은 맡는 파일 밖이라 남긴다 |

## 영향 밖

- `domain/.../ClockDateTimeProvider.kt`: D8 뒤 main 사용처가 0이 된다. `domain/**`은 맡는 파일이 아니다 → 승인 결과: 남긴다. 정리는 코디네이터 후속(#218이 domain을 병렬 수정 중).
- `modules/redis/src/**`(W2-4), `apps/**` 기능 코드, `infrastructure/batch/.../cache/**`는 건드리지 않는다.
- `.ai/rules/testing.md` Coverage 절의 "현재 허용 범위" 문구는 문서 최신화 단계에서 실제 패턴에 맞춘다.

## codex 스펙 리뷰 (1라운드)

- ISSUE-1 [high] readiness 이름 검증이 `@ConditionalOnMissingBean` bean 안에만 있으면 재정의로 우회되고, 기존 `MonitoringAutoConfigurationAlertServiceTest`가 앱 이름 없이 컨텍스트를 띄워 깨진다 → **ACCEPT**: D7을 무조건 정책 bean으로 바꾸고 AlertService 테스트 fixture 갱신을 명시, AC5에 재정의 우회 케이스 추가. REBUT 없음 → 재디스패치 없음.
