# 박스 정시 보고 current 대기 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 정시 보고가 1초짜리 current 공백 때문에 '확인 불가'로 나가지 않도록 대기·TTL·기동 지연·로그를 넣는다.

**Architecture:** 대기 판정은 domain `BoxHourlyPolicy.ready`가 하고, Job은 `observation.current`를 넘기기만 한다. 보류·결측 로그 reason은 Job이 `findLatest` 원값으로 분류한다. TTL은 `modules:redis` 상수와 runbook을 함께 바꾸고 infrastructure:common 계약 테스트로 고정한다. 기동 지연은 typed scheduling property와 `@Scheduled.initialDelayString`이다.

**Tech Stack:** Kotlin 2 · Spring Boot 3 · JUnit5/AssertJ · `OutputCaptureExtension` · Testcontainers(MySQL)

**Spec:** `docs/work/issue-187-box-hourly-current/design.md` (E1~E8), 계약 `dod.md`(FROZEN, AC1~AC7)

## Global Constraints

- 유예 = 기존 `BoxHourlyPolicy.READY_GRACE`(5분). 새 상수를 만들지 않는다.
- 신선도 = `MarketEvidence.CURRENT_MAX_AGE`(10초). 바꾸지 않는다.
- `RedisTtl.PREMIUM` = `Duration.ofSeconds(15)`. `RedisTtl.TICKER`·`PREMIUM_LEGACY_READ_WINDOW`는 그대로 5초다.
- 기동 지연 기본값 10초. yml 키 `batch.scheduling.owner-market-signal.startup-delay: ${OWNER_MARKET_SIGNAL_STARTUP_DELAY:10s}`. `@Scheduled` 기본값 문자열은 `${batch.scheduling.owner-market-signal.startup-delay:10000}`.
- 로그 문구(고정): 보류 INFO `Box hourly deferred: current premium unavailable, reason={}`. 결측 발송 WARN `Box hourly sent without current premium, reason={}`. reason 값은 `unavailable` 또는 `stale(ageMs=<n>)`.
- 현재 시각은 주입한 `Clock`. MarketPair 보존. Scheduler는 Job 1회 호출만 한다.
- 테스트 범위: 반복 중에는 태스크의 클래스 필터 명령, 커밋 전에는 태스크의 모듈 명령만 실행한다. 전체 스위트는 컨트롤러가 마지막에 1회 돌린다.

## Review Focus

1. 같은 시간 안에서 대기 → 발송 → 재실행: 두 번째 발송이 없어야 한다 → Task 1 `(d)` 단계와 통합 테스트가 고정한다.
2. 유예 경계 정확히 14:05:00: current 없어도 참(`>=`) → Task 1 정책 단언.
3. 분봉도 current도 없는 시간: 유예 뒤 1건(분봉 부족 + 확인 불가 표기) → Task 1 정책 `minutes null·current null·14:05:00 → 참`.
4. 관측 시각이 now보다 미래(시계 역행): `MarketEvidence.current`가 age를 0으로 보므로 신선하다 → 기존 동작 유지이며 Task 1은 이 경로를 바꾸지 않는다(테스트 추가 없음, 기존 `MarketEvidence` 테스트가 소유).
5. 박스 기능 꺼짐(`boxSignal == null`): 정시 판정 자체를 하지 않으므로 대기 로그도 없어야 한다 → Task 1에서 로그 단언 테스트는 박스 기능을 켠 Job으로만 만든다. 기존 "박스 꺼짐" 테스트가 회귀를 맡는다.

---

### Task 1: 정시 보고가 current 를 기다리고 보류 사유를 로그로 남긴다 (AC1·AC2·AC3·AC6)

**Files:**
- Modify: `domain/src/main/kotlin/io/premiumspread/domain/ownermarket/BoxHourlyPolicy.kt` (`ready` 시그니처·본문·KDoc, `lastBarReady` 추가)
- Modify: `apps/batch/src/main/kotlin/io/premiumspread/application/job/ownermarket/OwnerMarketSignalJob.kt` (`evaluate`의 current 관측, `hourlyDecision`)
- Test: `domain/src/test/kotlin/io/premiumspread/domain/ownermarket/BoxHourlyPolicyTest.kt`
- Test: `apps/batch/src/test/kotlin/io/premiumspread/application/job/ownermarket/OwnerMarketSignalJobTest.kt` (클래스에 `@ExtendWith(OutputCaptureExtension::class)`, 메서드 추가)
- Test: `apps/batch/src/integrationTest/kotlin/io/premiumspread/application/job/OwnerMarketBoxHourlyIntegrationTest.kt` (메서드 추가)

**Interfaces:**
- Produces (domain):
  - `fun lastBarReady(minutes: List<PremiumAggregationSnapshot>?, now: Instant, zone: ZoneId): Boolean` — 정시−1분 봉이 있으면 참. 기존 `ready`의 분봉 조건을 이 함수로 뺀다.
  - `fun ready(minutes: List<PremiumAggregationSnapshot>?, current: PremiumSnapshot?, now: Instant, zone: ZoneId): Boolean` — `(lastBarReady && current != null) || now >= 정시 + READY_GRACE`. `current`는 호출자가 이미 신선도를 거른 값이다.
- Job 결정:
  - `evaluate`에서 `premiums.findLatest(pair)` 원값을 `rawCurrent`로 한 번 읽고 `MarketEvidence.current(rawCurrent, pair, now)`로 `observation.current`를 만든다. 예외는 기존 `observe("current")` 규칙을 그대로 따른다(예외면 둘 다 null, 기존 WARN 로그).
  - `hourlyDecision(…, rawCurrent)`: `due`가 거짓이면 null. `ready(observation.minutes, observation.current, now, zone)`가 거짓이면, `observation.current == null && lastBarReady(...)`일 때만 보류 INFO 1줄을 남기고 null을 돌려준다(분봉 때문에 보류하는 회차는 로그 없음). 박스·손익·에피소드 읽기 규칙은 그대로다. decide 직전 `observation.current == null`이면 결측 발송 WARN 1줄을 남긴다.
  - reason: `rawCurrent == null` → `unavailable`. 그 밖에는 `stale(ageMs=<now − observedAt 밀리초>)`. pair 분기는 두지 않는다(design E7).

- [ ] **Step 1: Job 단위 테스트 먼저** (기존 `atHourly()`·`summaryBoxJob()`·`hourlyRows()`·`hourlyFields()`·`key("box-hourly")` 재사용, `premiums.next` 교체)
  - `시간당 - current 가 없으면 14시 0분 30초는 보류하고 14시 1분에 값이 채워진 1건이며 14시 1분 30초 재실행은 0건`: (a) `premiums.next = { null }` → run → `hourlyRows()` 비어 있음, `store.states.keys`에 `key("box-hourly")` 없음. (c) `premiums.next`를 기본(clock−1초)으로 되돌리고 clock +30초 → run → DISCORD 행 1건, `hourlyFields()["현재 김프"]`가 `"확인 불가"` 아님, `store.states[key("box-hourly")]!!.lastNotifiedAt == clock.instant()`. (d) +30초 → run → DISCORD 행 여전히 1건.
  - `시간당 - 15초 지난 current 는 없는 것과 같아 보류한다`: `premiums.next = { snapshot(rate, clock.instant().minusSeconds(15), pair) }` → 행 0건, 상태 없음.
  - `시간당 - 유예 5분이 지나도 current 가 없으면 확인 불가로 1건`: `atHourly()` 뒤 clock +270초(14:05:00), `premiums.next = { null }` → DISCORD 행 1건, `hourlyFields()["현재 김프"] == "확인 불가"`.
  - `시간당 - 보류와 결측 발송은 reason 로그를 남긴다`(`CapturedOutput`): null 보류 → 출력에 `Box hourly deferred: current premium unavailable, reason=unavailable`. 15초 값 보류 → `reason=stale(ageMs=15000)`. 14:05 null 발송 → `Box hourly sent without current premium, reason=unavailable`.
- [ ] **Step 2: Job RED.** `./gradlew :apps:batch:test --tests io.premiumspread.application.job.ownermarket.OwnerMarketSignalJobTest --offline`. 현재 코드는 current 없이도 보내므로 (a)가 `hourlyRows()` 1건으로, 로그 테스트가 문구 없음으로 실패해야 한다. 이 출력을 dod AC2·AC3 RED로 기록한다.
- [ ] **Step 3: 통합 테스트 먼저** — `OwnerMarketBoxHourlyIntegrationTest`에 `current 가 없는 14시 0분 30초는 행이 없고 14시 1분에 확인 불가 없는 1행 14시 1분 30초에도 1행`을 추가한다. `run()`이 `PremiumReadPort`를 인자로 받게 하고(기본 `FakeCurrent(clock)`), 결측 회차에는 `PremiumReadPort { null }`을 넘긴다. 단언: outbox `BOX_HOURLY` 행 0 → (clock +30초, 기본 current) DISCORD 1행이고 body에 `현재 김프: 확인 불가` 없음 → (+30초) 여전히 1행.
- [ ] **Step 4: 통합 RED.** `./gradlew :apps:batch:integrationTest --tests io.premiumspread.application.job.OwnerMarketBoxHourlyIntegrationTest --offline` → 첫 단언(0행)이 1행으로 실패. dod AC6 RED.
- [ ] **Step 5: 정책 시그니처 + 정책 테스트.** `ready`에 `current` 파라미터를 추가하되 본문은 아직 current를 무시한다. `lastBarReady`도 추가하고 Job 호출처는 `observation.current`를 넘기게 고친다(컴파일 유지). 기존 ready 두 테스트를 새 시그니처로 옮긴다(current = 유효 snapshot 표본). 새 테스트 `ready 는 13시 59분 봉이 있어도 current 가 없으면 유예 5분 전까지 거짓이다`: 봉 있음·current null → 14:00:10 거짓, 14:04:59 거짓, 14:05:00 참. 추가로 `minutes null·current null·14:05:00 → 참`, `봉 없음·current 있음·14:04:59 → 거짓, 14:05:00 → 참`, `lastBarReady` 봉 있음 참·없음 거짓.
- [ ] **Step 6: 정책 RED.** `./gradlew :domain:test --tests io.premiumspread.domain.ownermarket.BoxHourlyPolicyTest --offline` → `봉 있음·current null·14:00:10` 단언이 `expected false but was true`로 실패. dod AC1 RED.
- [ ] **Step 7: 구현.** 정책 본문에 current 조건을 넣고 KDoc을 고친다. Job에 `rawCurrent`·보류/결측 로그를 넣고 `hourlyDecision` KDoc에 "current 가 없으면 정시+유예 전까지 보류"를 추가한다.
- [ ] **Step 8: GREEN.** Step 6·Step 2·Step 4 명령 모두 exit 0.
- [ ] **Step 9: 모듈 명령.** `./gradlew :domain:test :apps:batch:test --offline`.
- [ ] **Step 10: 커밋** `fix: #187 정시 보고가 현재 김프를 기다리고 보류 사유를 로그로 남긴다`. dod AC1·AC2·AC3·AC6 증거(RED·GREEN) append.

### Task 2: premium current TTL 15초와 계약 테스트 (AC4·AC7 일부)

**Files:**
- Modify: `modules/redis/src/main/kotlin/io/premiumspread/redis/RedisTtl.kt` (`PREMIUM` 15초, 주석에 "신선도 판정(10초)보다 길어야 한다 — PremiumCacheTtlContractTest" 근거)
- Create: `infrastructure/common/src/test/kotlin/io/premiumspread/infrastructure/common/cache/premium/PremiumCacheTtlContractTest.kt`
- Modify: `docs/runbooks/redis-contract.md` 19행 `premium:{korea}:{foreign}:{symbol}` TTL `5초` → `15초`(필요하면 표 아래에 신선도 10초는 `observed_at`으로 판정한다는 한 줄)

**Interfaces:**
- Consumes: `io.premiumspread.redis.RedisTtl.PREMIUM`, `io.premiumspread.domain.ownermarket.MarketEvidence.CURRENT_MAX_AGE`.

- [ ] **Step 1: 테스트 작성** — `PremiumCacheTtlContractTest`(형태는 `FxCacheTtlContractTest`):
  - `premium current 캐시 TTL 은 15초다`: `assertThat(RedisTtl.PREMIUM).isEqualTo(Duration.ofSeconds(15))`
  - `캐시가 현재값 신선도 판정보다 먼저 만료되지 않는다`: `RedisTtl.PREMIUM.minus(MarketEvidence.CURRENT_MAX_AGE)` ≥ `Duration.ofSeconds(5)`
  - `redis 계약 runbook 의 premium current TTL 이 코드와 같다`: 저장소 루트 기준 `docs/runbooks/redis-contract.md`를 읽어(테스트 작업 디렉터리 기준 상대경로 해석은 구현자가 정한다 — 이 모듈 테스트에서 다른 runbook을 읽는 선례가 있으면 따른다) `` | `premium:{korea}:{foreign}:{symbol}` | 15초 | `` 행이 있는지 단언한다.
- [ ] **Step 2: RED.** `./gradlew :infrastructure:common:test --tests io.premiumspread.infrastructure.common.cache.premium.PremiumCacheTtlContractTest --offline` → `expected PT15S but was PT5S`, margin 단언 실패, runbook 행 없음.
- [ ] **Step 3: 구현.** 상수·runbook을 고친다.
- [ ] **Step 4: GREEN.** 같은 명령 exit 0. 이어서 `./gradlew :infrastructure:common:test --tests io.premiumspread.infrastructure.common.cache.premium.PremiumCacheCutoverTest --offline`(R2).
- [ ] **Step 5: 모듈 명령.** `./gradlew :modules:redis:test :infrastructure:common:test --offline`.
- [ ] **Step 6: 커밋** `fix: #187 premium current 캐시 TTL 을 신선도 기준보다 길게 (15초)`. dod AC4·AC7 증거 append.

### Task 3: 시장 신호 스케줄러 기동 지연과 runbook (AC5·AC7 일부)

**Files:**
- Modify: `apps/batch/src/main/kotlin/io/premiumspread/interfaces/scheduling/BatchSchedulingProperties.kt` — `ownerMarketSignal` 타입을 `OwnerMarketSignal(fixedRate: Duration = 30초, startupDelay: Duration = 10초)`로 바꾼다. init에서 fixedRate 양수, startupDelay 음수 불가(`"ownerMarketSignal.startupDelay must not be negative."`)를 검사한다.
- Modify: `apps/batch/src/main/kotlin/io/premiumspread/interfaces/scheduling/OwnerMarketSignalScheduler.kt` — `@Scheduled(fixedRateString = …, initialDelayString = "\${batch.scheduling.owner-market-signal.startup-delay:10000}")`
- Modify: `apps/batch/src/main/resources/application.yml` — `owner-market-signal:` 아래 `startup-delay: ${OWNER_MARKET_SIGNAL_STARTUP_DELAY:10s}`
- Modify: `docs/runbooks/owner-market-alert.md` — 114행 아래 env 행 `` | `OWNER_MARKET_SIGNAL_STARTUP_DELAY` | `batch.scheduling.owner-market-signal.startup-delay` | `10s` | 기동 후 첫 회차까지 지연(첫 premium 계산 뒤에 돌게) | ``. "박스 시간당 보고" 절의 발송 시점·결측·한계를 design E1~E3·E7대로 고친다(현재 김프는 정시+5분까지 기다림, 로그 문구 2개).
- Test: `apps/batch/src/test/kotlin/io/premiumspread/config/OwnerMarketJobConfigTest.kt`

**Interfaces:**
- Produces: `BatchSchedulingProperties.OwnerMarketSignal` (`fixedRate`, `startupDelay`). 기존 `scheduling.ownerMarketSignal.fixedRate` 접근은 그대로 컴파일된다.

- [ ] **Step 1: 테스트 추가** (`OwnerMarketJobConfigTest`)
  - `시장 신호 기동 지연 기본값은 10초다`: `BatchSchedulingProperties().ownerMarketSignal.startupDelay == 10초`
  - 기존 `yml 바인딩도 같은 값과 30초 주기`에 `scheduling.ownerMarketSignal.startupDelay == 10초` 단언을 추가한다
  - `기동 지연이 음수면 생성을 거부한다`: `assertThatThrownBy { BatchSchedulingProperties.OwnerMarketSignal(startupDelay = Duration.ofSeconds(-1)) }` → `IllegalArgumentException`, 메시지에 `ownerMarketSignal.startupDelay`
  - `시장 신호 스케줄러는 기동 지연 설정을 쓴다`: `OwnerMarketSignalScheduler::class.java.getMethod("evaluate").getAnnotation(Scheduled::class.java).initialDelayString == "\${batch.scheduling.owner-market-signal.startup-delay:10000}"`
  - `runbook 은 박스 정시 보고의 현재 김프 대기와 기동 지연 env 를 적는다`: `docs/runbooks/owner-market-alert.md` 내용에 `OWNER_MARKET_SIGNAL_STARTUP_DELAY`와 `Box hourly deferred` 포함
- [ ] **Step 2: RED.** `./gradlew :apps:batch:test --tests io.premiumspread.config.OwnerMarketJobConfigTest --offline`. 먼저 `OwnerMarketSignal` 클래스를 startupDelay 없이(또는 기본 0으로) 만들어 컴파일을 맞춘 뒤, 기본값·annotation·runbook 단언 실패를 RED로 기록한다.
- [ ] **Step 3: 구현.** 프로퍼티·스케줄러·yml·runbook을 고친다.
- [ ] **Step 4: GREEN.** 같은 명령 exit 0. 그리고 `bash docs/check-documentation.sh`(R3).
- [ ] **Step 5: 모듈 명령.** `./gradlew :apps:batch:test --offline`.
- [ ] **Step 6: 커밋** `fix: #187 시장 신호 스케줄러 기동 지연 10초`. dod AC5·AC7 증거 append.

## 태스크 순서와 의존

세 태스크는 서로 독립이다. 다만 같은 브랜치에서 순차로 실행한다. 문서 `.ai/PROJECT_STATUS.md`는 모든 태스크 뒤 문서 최신화 단계에서 다룬다.
