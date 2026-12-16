# Testing Rules

## Test task와 명령

로컬은 기존 cache만 사용한다. 전체 검증은 Gradle을 한 번만 부른다.

```bash
./gradlew test architectureTest :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest :apps:api:integrationTest :apps:batch:integrationTest :infrastructure:api:integrationTest --parallel --continue --offline --no-daemon
```

실패한 task만 다시 돌릴 때:

```bash
./gradlew test architectureTest --parallel --offline --no-daemon
./gradlew :infrastructure:common:integrationTest --offline --no-daemon
./gradlew :apps:api:integrationTest --offline --no-daemon
./gradlew :apps:batch:integrationTest --offline --no-daemon
./gradlew :infrastructure:api:integrationTest --offline --no-daemon
./gradlew :infrastructure:common:verifyMigrations --offline --no-daemon
```

- 각 모듈 `test`: unit/context/contract test, `integration` tag 제외
- root `architectureTest`: 독립 architecture source set의 모듈 dependency, source/import, bytecode 경계
- `*:integrationTest`: `@Tag("integration")`, Docker/Testcontainers 필요
  - `:infrastructure:api:integrationTest`는 별도 source set 없이 같은 `test` source set에서 `integration` 태그만 고른다. unit `test`는 그 태그를 뺀다.
- `--parallel`이면 서로 다른 모듈의 unit·통합 task가 동시에 돈다. task끼리 컨테이너·DB·포트를 공유한다고 가정하지 않는다.
- `--continue`는 실패한 task가 있어도 나머지를 끝까지 실행해 실패 전체를 한 번에 보여 준다.

## 격리 규칙

- unit은 fake/mock으로 외부 I/O를 차단한다.
- integration은 MySQL/Redis Testcontainers와 deterministic fixture를 사용한다.
- 실제 거래소/FX/SMTP/Slack 주소를 test에 넣지 않는다. HTTP/WebSocket은 local mock server를 사용한다.
- system default timezone/current time에 의존하지 말고 고정 `Clock`과 명시적 zone을 사용한다.
- 테스트 JVM 기본 timezone은 UTC다. build-logic `KotlinLibraryConventionPlugin`이 모든 Test task에 `user.timezone=UTC`를 주고
  `TestJvmTimezoneTest`(architectureTest)가 이를 확인한다. 업무 zone(Asia/Seoul)이 필요한 테스트는 명시적 zone을 쓴다.
- 테스트 종료 뒤 executor, scheduler, socket, container resource를 정리한다.
- timeout/leaked thread 검출 실패를 retry로 숨기지 않는다.
- `@Disabled`로 계약을 미루지 않는다.
- 같은 테스트 JVM 안의 Testcontainers singleton(모듈 공용 컨테이너)은 허용한다. 정리는 JVM 종료 시 Ryuk가 맡는다(명시적 stop 없음).
  Redis도 JVM당 컨테이너 1개이며, Spring에는 컨테이너를 bean으로 노출하지 않고 `spring.data.redis.host/port` property로만
  연결한다(context close 시 stop되지 않게).
- run 사이의 reuse는 금지다. 수단은 모든 Test task의 환경 변수 `TESTCONTAINERS_REUSE_ENABLE=false`이고
  `verifyTestIsolationPolicy`가 이 env를 검사한다. Testcontainers는 system property `testcontainers.reuse.enable`을
  읽지 않고(env → `~/.testcontainers.properties` 순), 개발자의 `~/.testcontainers.properties`가 reuse를 켜 두면 api·batch
  JVM이 한 컨테이너를 공유해 서로의 데이터를 지운다. fixture는 `withReuse`를 쓰지 않는다.
- 테스트 MySQL 컨테이너는 내구성 튜닝(`MySqlTestTuning`: tmpfs datadir, flush-log-at-trx-commit=0, doublewrite=0, sync-binlog=0)을
  허용한다. 트랜잭션 가시성·락·제약·charset·시간대 의미는 바꾸지 않고 crash 내구성만 포기한다. `--skip-log-bin`은 쓰지 않는다.
- common 통합 테스트 클래스는 공용 MySQL에서 `SharedMySqlContainer.database(...)`로 자기 database를 따로 받는다.
- 공용 Spring context를 쓰는 batch 통합 테스트는 매 테스트 전에 base가 공용 상태(DB·Redis·MockWebServer)를 초기화한다.
  상태를 남기는 공용 bean을 새로 추가하면 base 초기화에 넣는다.

## 검증 범위

- Domain 계산/validation은 순수 unit test로 경계값을 검증한다.
- JPA/JDBC/Redis adapter는 실제 MySQL/Redis transaction, TTL, corrupt payload, fallback을 검증한다.
- 인증은 refresh rotation/concurrent loser/reuse/logout 후 Access 유효 계약을 E2E로 검증한다.
- notification은 concurrent enqueue/claim, rollback, retry, stale owner fencing, redrive, PII scrub을 검증한다.
- migration은 빈 DB latest와 이전 version→latest 경로, version uniqueness/destructive SQL gate를 검증한다.
- management endpoint는 별도 port에서 readiness/Prometheus가 열리고 application port에서는 닫히는지 검증한다.

## Coverage와 exclusion

Quality Gate line 기준은 overall 70%, Domain 85%, Application 80%다. exclusion은 generated code,
순수 configuration wiring, field-only DTO로 제한한다. 비즈니스 분기, adapter, error handling을 exclusion에
추가하지 않는다. coverage 결과는 해당 commit SHA의 CI artifact가 최종 증거다.

실제 pattern SSOT는 `config/coverage/exclusions.txt`이며 현재 허용 범위는 application entrypoint
(`PremiumSpreadApplication*`, `PremiumSpreadBatchApplication*`), `config` 패키지 안의 `*Config`,
`*Configuration`/`*AutoConfiguration`/`*Properties`, `interfaces/api` 아래 Request/Response다. generated 패턴과
`config` 패키지 전체 제외는 없으므로 config 패키지의 validator 같은 로직도 측정 대상이다. pattern을 넓힐 때는
제외 대상이 비즈니스 분기를 갖지 않는다는 review 근거와 coverage 전후 수치를 남긴다.

## 실패 처리

- flaky 의심 실패도 clean rerun 근거 없이 무시하지 않는다.
- 실패 원인을 재현하고 단일 가설로 수정한 뒤 관련 task와 상위 gate를 다시 실행한다.
- Docker/network/tool artifact 부재로 실행하지 못한 항목은 green으로 기록하지 않는다.
