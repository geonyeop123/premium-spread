# #159 박스 기준선 — 구현 계획 (결정 수준)

- 설계: `design.md` (B1~B14, Q1) · 완료 기준: `dod.md` (FROZEN 2026-12-01)
- 순서: T1 domain → T2 infrastructure:common → T3 apps:batch → T4 문서. 각 태스크는 TDD(RED 로그를 dod.md 증거 로그에 append).
- 공통 규칙: `.ai/rules/architecture.md`·`testing.md`. 고정 `Clock`, 명시적 `ZoneId.of("Asia/Seoul")`. 앱 main 에 JDBC/infra import 금지.

---

## Task 1 — domain: 박스 모델·계산기·포트·알림 종류·본문

**파일**
- 새로: `domain/src/main/kotlin/io/premiumspread/domain/ownermarket/PremiumBox.kt` (모델·설정·결과·포트를 한 파일 또는 `PremiumBoxCalculator.kt` 로 나눔 — 구현자 판단)
- 새로: `domain/src/main/kotlin/io/premiumspread/domain/ownermarket/PremiumBoxAlertContent.kt`
- 수정: `domain/src/main/kotlin/io/premiumspread/domain/owneralert/OwnerAlertRouting.kt` — enum 마지막에 `BOX_UNAVAILABLE(OwnerAlertRoute(email = false, discord = DiscordRoute(DiscordTarget.OPS, DiscordPush.SOUND)))` **행 추가만**

**공개 시그니처**
- `data class BoxLevel(val percentile: BigDecimal, val value: BigDecimal)`
- `data class PremiumBox(pair: MarketPair, boxDate: LocalDate, windowFrom: Instant, windowTo: Instant, entry: BoxLevel, mid: BoxLevel, exit: BoxLevel, high: BigDecimal, low: BigDecimal, sampleCount: Int, expectedCount: Int, computedAt: Instant)` — init 에서 B1 불변식(`require`) 검사
- `data class PremiumBoxSettings(windowDays: Int = 30, entryPercentile = 0.30, midPercentile = 0.50, exitPercentile = 0.80, minEvidence = 0.8, computeAt: LocalTime = 00:05, computeDeadline: LocalTime = 01:00)` — init 에서 B11 검증(0<entry<mid<exit<1, percentile scale ≤ 3, windowDays ≥ 1, 0<minEvidence≤1, computeAt<computeDeadline). `expectedCount = windowDays × 1440`
- `sealed interface BoxOutcome { data class Computed(box); data object LastMinuteMissing; data class InsufficientEvidence(actual: Int, expected: Int) }`
- `object PremiumBoxCalculator`
  - `fun window(day: LocalDate, settings, zone: ZoneId): AggregationWindow` — `[day−windowDays 00:00, day 00:00)` zone 기준
  - `fun percentile(sorted: List<BigDecimal>, p: BigDecimal): BigDecimal` — numpy linear, scale 6 HALF_UP. 빈 목록·p∉[0,1] 은 `IllegalArgumentException`
  - `fun compute(pair, day, minutes: List<PremiumAggregationSnapshot>, settings, zone, now: Instant): BoxOutcome` — B3 순서. `minutes` 는 다른 pair·구간 밖 행을 무시하지 않고 **거부**(require) — 포트 계약이 pair·[from,to) 를 보장하므로 어긋나면 버그다. close 를 정렬해 백분위, high/low 는 close 의 max/min
  - 근거: `actual.toLong() * 분모 >= ceil(expected × minEvidence)` 를 BigDecimal 로 정확 계산(부동소수 금지)
- `interface PremiumBoxStore { fun find(pair: MarketPair, boxDate: LocalDate): PremiumBox?; fun saveIfAbsent(box: PremiumBox): Boolean }` — KDoc: 기존 행 불변, 유일키 경합 패자는 false, 그 밖 오류는 던진다
- `object PremiumBoxAlertContent { fun eventKey(pair, day): String; fun unavailable(pair, day, outcome: BoxOutcome, window: AggregationWindow, at: Instant, zone): OwnerAlertMessage }` — eventKey `box-unavailable.{MarketKeys.pairKey(pair)}.{yyyy-MM-dd}` (128자 이하, `[a-z0-9._-]`). 본문: 날짜, 사유(LastMinuteMissing → "23:59 분봉 없음" / Insufficient → "표본 n / 기대 m (x%)"), 입력 구간 KST

**백분위 알고리즘** (비자명 — 그대로 구현)
```
n = size; h = (n - 1) * p
lo = floor(h); hi = min(lo + 1, n - 1); frac = h - lo
value = sorted[lo] + (sorted[hi] - sorted[lo]) * frac   // BigDecimal, 중간 계산 MathContext.DECIMAL128
return value.setScale(6, HALF_UP)
```

**테스트**
- `io.premiumspread.domain.ownermarket.PremiumBoxCalculatorTest` (AC1·AC2)
  - `percentile matches numpy linear for fixed samples` — n=1·홀수(7)·짝수(10)·비정렬 입력 × p∈{0, 0.3, 0.5, 0.8, 1}. 기대값은 `uv run --with numpy python -c "import numpy as np; ..."` 로 미리 계산해 리터럴로 넣고 주석에 생성 명령을 남긴다(numpy 미설치 시 위 공식으로 손계산 후 1회 numpy 대조)
  - `insufficient at 34559 of 43200 and computed at 34560` — 마지막 분 포함 표본
  - `last minute missing wins over sufficient sample`
  - `window is 30 days before day midnight in KST` — 월 경계(3월 1일) 포함
  - `rejects minutes of another pair`
- `io.premiumspread.domain.ownermarket.PremiumBoxSettingsTest` — 각 검증 위반이 `IllegalArgumentException`(AC8 의 도메인 쪽)
- `io.premiumspread.domain.ownermarket.PremiumBoxTest` — low>entry 등 불변식 위반 거부
- `io.premiumspread.domain.owneralert.OwnerAlertRoutingTest` 메서드 추가 `box unavailable default route is ops sound without email` (AC6)
- `io.premiumspread.domain.ownermarket.PremiumBoxAlertContentTest` — eventKey 형식, 두 사유 본문 문구

**DoD**: AC1, AC2, AC6 (AC8 일부)
**검증**: `./gradlew :domain:test --offline`

---

## Task 2 — infrastructure:common: V32 + JDBC adapter

**파일**
- 새로: `infrastructure/common/src/main/resources/db/migration/V32__create_premium_box_baseline.sql`
- 새로: `infrastructure/common/src/main/kotlin/io/premiumspread/infrastructure/common/persistence/jdbc/ownermarket/JdbcPremiumBoxStore.kt`
- 수정: `CommonInfrastructureAutoConfiguration.kt` — `PremiumBoxStore` bean 등록(기존 `JdbcOwnerMarketAlertStore` 등록 방식과 같게)
- 수정: `apps/batch/src/integrationTest/resources/batch-schema.sql` — 같은 테이블 정의(B6, S24)

**V32 스키마**
```sql
CREATE TABLE premium_box_baseline (
    id               BIGINT AUTO_INCREMENT PRIMARY KEY,
    korea_exchange   VARCHAR(50)   NOT NULL,
    foreign_exchange VARCHAR(50)   NOT NULL,
    symbol           VARCHAR(10)   NOT NULL,
    box_date         DATE          NOT NULL,
    window_from      DATETIME      NOT NULL,
    window_to        DATETIME      NOT NULL,
    entry_percentile DECIMAL(4,3)  NOT NULL,
    entry_value      DECIMAL(12,6) NOT NULL,
    mid_percentile   DECIMAL(4,3)  NOT NULL,
    mid_value        DECIMAL(12,6) NOT NULL,
    exit_percentile  DECIMAL(4,3)  NOT NULL,
    exit_value       DECIMAL(12,6) NOT NULL,
    high             DECIMAL(10,4) NOT NULL,
    low              DECIMAL(10,4) NOT NULL,
    sample_count     INT           NOT NULL,
    expected_count   INT           NOT NULL,
    computed_at      DATETIME(6)   NOT NULL,
    created_at       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_premium_box_baseline_pair_date UNIQUE (korea_exchange, foreign_exchange, symbol, box_date),
    CONSTRAINT ck_premium_box_baseline_window CHECK (window_from < window_to),
    CONSTRAINT ck_premium_box_baseline_percentile CHECK (
        entry_percentile > 0 AND entry_percentile < mid_percentile
        AND mid_percentile < exit_percentile AND exit_percentile < 1),
    CONSTRAINT ck_premium_box_baseline_value CHECK (
        low <= entry_value AND entry_value <= mid_value AND mid_value <= exit_value AND exit_value <= high),
    CONSTRAINT ck_premium_box_baseline_sample CHECK (sample_count >= 1 AND sample_count <= expected_count)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
```
- 시각 컬럼은 `Timestamp.from(instant)` 로 쓰고 읽는다(기존 premium 테이블과 같은 규약). `box_date` 는 `java.sql.Date.valueOf(LocalDate)`.

**adapter 결정**
- `saveIfAbsent`: 평범한 `INSERT` 후 `DuplicateKeyException` 만 잡아 false. `INSERT IGNORE` 금지(CHECK 위반까지 경고로 삼킨다).
- `find`: pair 3열 + box_date 로 조회. 행의 pair 가 요청과 다르면(있을 수 없음) 예외.

**테스트** — `io.premiumspread.infrastructure.common.persistence.jdbc.ownermarket.JdbcPremiumBoxStoreIntegrationTest` (`@Tag("integration")`, `SharedMySqlContainer.database(...)`, 기존 같은 패키지 통합 테스트 셋업을 따른다) (AC7)
- `second save of same pair and date returns false and keeps first row`
- `concurrent saves leave exactly one row` — 두 스레드 + `CountDownLatch`, 결과 true 1·false 1, `count(*) = 1`. executor 는 finally 에서 종료
- `find with another market pair returns null`
- `rejects value order violation` / `rejects percentile order violation` — `JdbcTemplate` 로 직접 INSERT 해 `DataIntegrityViolationException`
- `round trips all columns` — Instant·BigDecimal scale 보존

**DoD**: AC7, AC9
**검증**: `./gradlew :infrastructure:common:integrationTest --tests '*JdbcPremiumBoxStoreIntegrationTest' --offline`, `./gradlew :infrastructure:common:verifyMigrations --offline`

---

## Task 3 — apps:batch: Job·Scheduler·설정

**파일**
- 수정: `domain/.../job/JobPorts.kt` — `JobId.PREMIUM_BOX_BASELINE("premium_box_baseline")`
- 수정: `apps/batch/.../application/common/JobConfig.kt`, `apps/batch/.../config/BatchJobProperties.kt`, `application.yml`(`batch.jobs.premium-box-baseline: { lock-key: lock:owner-market:box-baseline, lease: 50s, execution-timeout: 40s }` — env `PREMIUM_BOX_BASELINE_*`) — JobId 를 쓰는 모든 `when` 에 등록. 기존 `when` 이 exhaustive 라 컴파일러가 누락을 잡는다
- 수정: `BatchSchedulingProperties.kt` — `premiumBox: Cron(cron = "30 * * * * *")`, `CronExpression.isValidExpression` 검증(기존 PremiumAggregation 방식)
- 새로: `apps/batch/.../config/OwnerMarketBoxProperties.kt` — `@ConfigurationProperties("owner-alert.market.box")`, 필드는 `PremiumBoxSettings` 와 같은 이름·기본값, `toSettings()`. `enabled` 는 조건만 읽는다
- 새로: `apps/batch/.../config/OwnerMarketBoxConfiguration.kt` — `@ConditionalOnBatchScheduling`, `@Conditional(OwnerMarketAlertEnabledCondition::class)`, `@ConditionalOnProperty("owner-alert.market.box.enabled", havingValue = "true", matchIfMissing = true)`, `PremiumBoxBaselineJob` bean
- 새로: `apps/batch/.../application/job/ownermarket/PremiumBoxBaselineJob.kt`
- 새로: `apps/batch/.../interfaces/scheduling/PremiumBoxBaselineScheduler.kt` — `@Scheduled(cron = "\${batch.scheduling.premium-box.cron:30 * * * * *}", zone = "\${batch.scheduling.zone:Asia/Seoul}")`, `job.run()` 한 번
- 수정: `application.yml` — `owner-alert.market.box.*` 키와 env(`OWNER_ALERT_BOX_*`) 기본값

**Job 생성자**: `(aggregations: PremiumAggregationReadPort, market: BatchMarketProvider, boxes: PremiumBoxStore, outbox: OwnerAlertOutbox, routing: OwnerAlertRouting, executor: JobExecutor, clock: Clock, settings: PremiumBoxSettings, zone: ZoneId, jobConfigs: JobConfigProvider)`

**Job 한 회차** (`run(): JobResult = executor.execute(jobConfigs.get(JobId.PREMIUM_BOX_BASELINE)) { evaluate() }`)
1. now, day = now 의 zone 날짜. now < day.atTime(computeAt) → `Skipped("before-compute-at")`
2. pair = `market.defaultMarket().pair`. `boxes.find(pair, day)` 있음 → `Skipped("already-computed")`
3. window = `PremiumBoxCalculator.window(day, settings, zone)`. 선행조건: `aggregations.read(pair, [to−1m, to), MINUTE)` 에 observedAt == to−1m 행이 없으면 outcome = LastMinuteMissing (전체 조회 생략)
4. 있으면 `aggregations.read(pair, window, MINUTE)` → `PremiumBoxCalculator.compute(...)`
5. Computed → `boxes.saveIfAbsent(box)`; true/false 모두 `Success`(false 는 다른 실행이 먼저 저장 — 로그 INFO)
6. 그 밖 → now ≥ day.atTime(computeDeadline) 이면 `outbox.enqueue(emptyList(), OwnerAlertRows.expand(PremiumBoxAlertContent.unavailable(...), routing.resolve(BOX_UNAVAILABLE)))`. 반환 `Skipped("box-not-ready")` (Failure 로 돌려 연속 실패 알림을 울리지 않는다)
7. 읽기·저장 예외는 `Failure`(B13). 취소는 interrupt 복구 후 다시 던진다(OwnerMarketSignalJob 의 `isCancellation` 규약)

**테스트**
- `io.premiumspread.application.job.ownermarket.PremiumBoxBaselineJobTest` (unit, fake 포트, 고정 Clock)
  - `skips before compute at` — 00:04:30, 읽기 호출 0
  - `skips when today's box exists` — 저장 호출 0
  - `does not read full window when last minute missing`
  - `saves computed box with window of previous 30 days`
  - `no alert before deadline` / `alert after deadline for missing minute and for insufficient evidence`
  - `save conflict is success`
- `io.premiumspread.config.OwnerMarketBoxPropertiesTest` (AC8) — `ApplicationContextRunner` 로 기본값 바인딩, entry ≥ mid / min-evidence 0 / 1.1 / deadline ≤ compute-at 각각 기동 실패
- `io.premiumspread.application.job.PremiumBoxBaselineIntegrationTest` (`@Tag("integration")`, 기존 batch 통합 base 를 상속 — base 초기화에 `premium_box_baseline` 정리를 추가) (AC3·AC4·AC5)
  - 고정·조정 가능한 Clock 을 쓰는 기존 방식(다른 batch 통합 테스트 참고)으로 시각을 옮기며 `job.run()` 직접 호출
  - `midnight race saves on the run after the last minute appears` — 23:59 결측 00:05 → 행 0, 삽입 후 00:06 → 행 1
  - `late last minute after deadline still saves` — 01:10 에 삽입 → 행 1 (Q1)
  - `saved row keeps window and is not changed by rerun` — window_from/to 단정, 재실행 후 computed_at 동일
  - `unavailable alert is one row per channel after deadline` — 00:59 → outbox 0, 01:00·01:01 → 채널당 1행
  - `insufficient evidence takes the same path` — 79% 표본

**DoD**: AC3, AC4, AC5, AC8
**검증**: `./gradlew :apps:batch:test --offline`, `./gradlew :apps:batch:integrationTest --tests '*PremiumBoxBaselineIntegrationTest' --offline`, `./gradlew architectureTest --offline`

---

## Task 4 — 문서

- `docs/runbooks/owner-market-alert.md` — 박스 기준선 절: 실행 시각·재시도·마감, BOX_UNAVAILABLE 대응(23:59 분봉 / 표본 부족 구분, 근거 기준을 낮추지 말 것), 설정 키와 env, 테이블 이름·조회 SQL 예시
- `.ai/PROJECT_STATUS.md` 등 정본 문서는 완료 단계에서 `tech-docs` 에이전트가 갱신
- **검증**: `bash docs/check-documentation.sh`

---

## 최종 gate (R1)

```bash
./gradlew test architectureTest :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon
```
