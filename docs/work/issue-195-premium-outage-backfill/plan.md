# #195 백필 — 구현 계획 (결정 수준)

- 근거: `design.md`, 동결 계약 `dod.md`(AC1~AC8)
- 구현은 메인 세션이 태스크 순서대로 TDD로 한다. 태스크마다 커밋한다.
- 테스트 범위: 반복 중에는 클래스 필터, 커밋 전에는 변경 모듈만 돌린다. 전체 스위트는 모든 태스크와 리뷰 수정이 끝난 뒤 한 번 돌린다.

## 설계를 구현하며 정한 세부 (design.md 4.1절에 같은 내용을 적는다)

| # | 정한 것 | 이유 |
|---|---|---|
| P1 | 공백을 **묶음**으로 받는다: 시작 순으로 정렬한 공백 가운데 앞 묶음 끝과 6시간 이내이고 묶음 길이가 3일 이하이면 같은 묶음이다. 묶음마다 원천을 한 번 받고 공백마다 봉을 만든다 | 실시간 경로의 짧은 결측(배포 재기동 1~2분, 바이낸스 결측 분)이 여러 개면 공백마다 Twelve Data를 부른다. 무료 한도가 분당 8회다 |
| P2 | 한 스캔은 묶음을 최대 `max-batches-per-scan`(기본 3)개까지 처리한다. 남으면 "대기"로 보고 다음 실행(매분)에서 이어 한다. 게이트는 대기가 없을 때만 연다 | 실시간 환율 수집이 같은 키로 분당 약 2회 부른다. 3 + 2 < 8 |
| P3 | 처리한 구간 기억은 공백 그 자체가 아니라 **묶음 구간**이다. 새 공백이 처리한 구간 안에 다 들어 있으면 다시 받지 않는다 | 빗썸 점검·바이낸스 결측 분은 채운 뒤에도 작은 결측으로 남는다. 경계가 바뀐 작은 공백을 스캔마다 다시 받지 않게 한다 |
| P4 | 박스 후보 날짜 D는 lookback 안의 지난 날짜(어제까지) 가운데 박스 행이 없고, `[D−30일, D+1일)`에 count=4 분봉이 있는 날이다. 계산할 수 없는 날(증거 부족 등)은 프로세스 안에서 기억해 다시 계산하지 않는다 | 정지가 D일 00:05 전에 시작해 박스 Job이 못 돈 경우, D의 박스 창 `[D−30, D)`에는 백필 분이 없다. 그 날도 찾으려면 D 당일을 넣어야 한다. 기억은 30일치 분봉 재조회 반복을 막는다 |
| P5 | `insertMinutesIfAbsent`는 `INSERT IGNORE`가 아니라 평범한 `INSERT`를 행마다 실행하고 `DuplicateKeyException`을 "넣지 않음"으로 친다(`JdbcPremiumBoxStore.saveIfAbsent`와 같은 방식) | `INSERT IGNORE`는 strict mode의 값 오류(범위 초과 등)까지 경고로 낮춘다. 중복만 무시하고 다른 오류는 그대로 던지려는 것이다. 결과(이미 있는 행 불변, 넣은 분만 반환)는 AC5와 같다 |
| P6 | 공백 채움과 시간봉·일봉·박스 재계산을 따로 두지 않는다. 채움 뒤 정합 점검(design D7의 1~4)이 count=4 표식으로 시간봉·일봉·박스를 모두 처리한다 | 같은 일을 두 경로로 하지 않는다. 채움 직후와 재기동 뒤가 같은 코드를 탄다 |
| P7 | 실패한 스캔도 마지막 스캔 시각을 남긴다. 다음 스캔은 scan-interval 뒤다. 대기(P2, rollup-settle)가 있을 때만 다음 실행(매분)에 다시 스캔한다 | 외부 API 실패가 매분 재시도로 번지지 않게 한다(D2 "다음 스캔(10분 뒤)") |
| P8 | 원천 adapter가 지원하지 않는 market이면 Job은 `Skipped(unsupported-pair)`를 돌려주고 게이트를 연다 | 백필이 할 수 없는 환경에서 알림을 30분씩 묶지 않는다 |

## 태스크

### T1. domain 순수 함수와 포트 — AC1·AC2·AC3

파일 (`domain/src/main/kotlin/io/premiumspread/domain/premium/backfill/`)
- `MinuteGaps.kt`
  - `data class MinuteGap(val from: Instant, val to: Instant)` — `[from,to)`, 분 정렬, `from < to`
  - `object MinuteGaps { fun find(observed: Collection<Instant>, scanFrom: Instant, scanTo: Instant): List<MinuteGap> }`
  - `[scanFrom, scanTo)` 안의 분봉 시각만 본다. 시작 순으로 돌려준다.
- `PremiumSourceHistory.kt`
  - `data class SourceCandle(val minuteAt: Instant, val open, high, low, close: BigDecimal)`
  - `data class FxPoint(val at: Instant, val rate: BigDecimal)`
  - `data class PremiumSourceHistory(val korea: List<SourceCandle>, val foreign: List<SourceCandle>, val fx: List<FxPoint>)`
  - `interface PremiumSourceHistoryPort { fun supports(market: BatchMarket): Boolean; fun load(market: BatchMarket, from: Instant, to: Instant): PremiumSourceHistory }`
    - load는 3원천을 모두 받거나 예외다.
- `BackfillMinuteBars.kt`
  - `object BackfillMinuteBars { fun build(pair: MarketPair, gap: MinuteGap, history: PremiumSourceHistory, flatFillMaxMinutes: Int): List<PremiumAggregationSnapshot> }`
  - 직전 종가는 `gap.from` 전의 빗썸 봉에서 찾는다.
  - fx 점이 0개면 `IllegalStateException`을 던진다.
- `PremiumRollup.kt`: `object PremiumRollup { fun of(pair: MarketPair, bars: List<PremiumAggregationSnapshot>, observedAt: Instant): PremiumAggregationSnapshot? }`
  - 빈 목록이면 null이다.
- `PremiumBackfillWritePort.kt`
  - `interface PremiumBackfillWritePort { fun insertMinutesIfAbsent(bars: List<PremiumAggregationSnapshot>): List<Instant>; fun cacheMinutes(bars: List<PremiumAggregationSnapshot>) }`
- `domain/job/JobPorts.kt`: `JobId.PREMIUM_BACKFILL("premium_backfill")`를 추가한다.

테스트
- `MinuteGapsTest`(AC1)
  - 양쪽이 막힌 결측은 `[첫 결측, 뒤 첫 분봉)`이다.
  - 마지막 분봉 뒤 결측은 없다.
  - 앞이 막히지 않은 결측은 없다.
  - 결측이 여러 개면 순서대로 나온다.
  - 구간 밖 시각은 무시한다.
- `BackfillMinuteBarsTest`(AC2)
  - 4쌍 값을 `PremiumPolicy`와 대조한다.
  - count=4, avg 4자리 HALF_UP을 확인한다.
  - fx는 as-of 값이고, 앞에 없으면 첫 값이다.
  - 빗썸 5분 연속 결측은 채우고, 6분은 비운다.
  - 바이낸스 결측 분은 비운다.
  - fx가 0개면 예외다.
  - 직전 종가가 gap 앞 봉에서 온다.
- `PremiumRollupTest`(AC3): 공식 6항목, 빈 목록이면 null.

검증
- `./gradlew :domain:test --tests 'io.premiumspread.domain.premium.backfill.*' --offline`
- 커밋 전: `./gradlew :domain:test --offline`

위임: 안 함. 순수 함수 3개이고 뒤 태스크가 모두 이 타입에 의존한다.

### T2. infra common insert-if-absent — AC5

- `PremiumAggregationRepository.insertMinutesIfAbsent(pair: MarketPair, minutes: List<Pair<Instant, PremiumAggregation>>): List<Instant>` (P5)
- 테스트: `infrastructure/common/src/integrationTest/.../persistence/jdbc/premium/PremiumMinuteInsertIfAbsentIntegrationTest`
  - 기존 행의 값과 count가 그대로인지 확인한다.
  - 없는 분만 들어가는지 확인한다.
  - 반환값이 넣은 분 목록과 같은지 확인한다.
  - 다른 pair의 같은 분은 별개 행인지 확인한다.
- 검증: `./gradlew :infrastructure:common:integrationTest --tests '*PremiumMinuteInsertIfAbsentIntegrationTest' --offline`

위임: 안 함. 파일 하나다.

### T3. infra batch 원천 adapter — AC4

- `infrastructure/batch/.../backfill/PremiumBackfillSourceProperties.kt`
  - `@ConfigurationProperties("premium-backfill.source")`
  - `bithumbBaseUrl` 기본 `https://api.bithumb.com`, `binanceBaseUrl` 기본 `https://fapi.binance.com`
  - `connectTimeout` 3s, `readTimeout` 10s, `maxRetries` 3, `initialBackoff` 1s, `maxBackoff` 10s, `requestPause` 200ms
- `PremiumSourceHistoryAdapter(properties, exchangeRate: ExchangeRateClientProperties) : PremiumSourceHistoryPort`
  - WebClient를 원천마다 만든다. 블로킹 호출은 기존 `ExchangeRateClient`처럼 `.block(deadline)`이다.
  - 빗썸: `GET /v1/candles/minutes/1?market=KRW-BTC&count=200&to=<KST yyyy-MM-dd HH:mm:ss>`
    - cursor는 가장 오래된 봉이다.
    - 빈 페이지 또는 cursor가 전진하지 않으면 끝이다. 이건 원천에 데이터가 없는 것이지 실패가 아니다.
  - 바이낸스: `GET /fapi/v1/klines?symbol=BTCUSDT&interval=1m&startTime&endTime&limit=1500`
    - `t = 마지막 openTime + 60s`로 이어 받는다.
  - Twelve Data: `GET {exchange-rate.endpoint}/time_series?symbol=USD/KRW&interval=1min&timezone=UTC&start_date&end_date&outputsize=5000`
    - Authorization 헤더는 `apikey …`다.
    - 3일 단위로 나누고, 첫 조각만 30분 앞에서 시작한다.
    - `status != ok`이면 예외다.
  - 재시도 대상은 5xx·429·연결 오류다. 4xx(429 제외)는 바로 예외다.
  - `supports`는 BITHUMB/BINANCE·BTC·KRW/USD·USD/KRW만 true다. load에서 지원하지 않는 market이면 `IllegalArgumentException`이다.
- 등록: `BatchInfrastructureAutoConfiguration`에 `BatchBackfillAdapterConfiguration`을 추가한다.
  - `@ConditionalOnBean(ExchangeRateClientProperties 사용 조건과 같은 MeterRegistry, JdbcExchangeRateWriteRepository)`
  - `@EnableConfigurationProperties(PremiumBackfillSourceProperties, ExchangeRateClientProperties)`
- 테스트: `infrastructure/batch/src/test/.../backfill/PremiumSourceHistoryAdapterTest` (MockWebServer, Dispatcher)
  - 빗썸 2페이지
  - 바이낸스 1500+일부
  - Twelve Data 7일이 3조각이고 Authorization 헤더가 있는지
  - 503 두 번 뒤 성공하면 결과를 돌려준다
  - 503이 계속되면 예외
  - status=error면 예외
  - 기본 외 pair면 예외이고 supports=false
- 검증: `./gradlew :infrastructure:batch:test --tests '*PremiumSourceHistoryAdapterTest' --offline`

위임: 안 함. 묶음이 T4와 모듈·등록 파일(`BatchInfrastructureAutoConfiguration`)을 공유하고 남은 태스크가 8개 미만이다.

### T4. infra batch 쓰기 adapter

- `infrastructure/batch/.../cache/PremiumBackfillWriteAdapter(repository: PremiumAggregationRepository, cache: PremiumCacheService) : PremiumBackfillWritePort`
  - insert는 T2에 위임한다.
  - cacheMinutes는 `cache.saveAggregation(MINUTES, pair, minuteAt, agg)`를 봉마다 부른다.
- `BatchCacheAdapterConfiguration` `@Import`에 추가한다.
- 검증은 AC8 통합 테스트가 한다. 별도 단위 테스트는 쓰지 않는다. 위임 메서드 두 개라 mock 테스트가 구현을 되풀이할 뿐이다.
- 검증 명령: `./gradlew :infrastructure:batch:test --offline`

### T5. apps batch 게이트·Job·설정 — AC6·AC7

- `application/job/premium/PremiumBackfillGate.kt`
  - `class PremiumBackfillGate(clock: Clock, maxWait: Duration, initiallyOpen: Boolean)`
  - `fun isOpen(): Boolean`: 열렸거나, 기동 후 maxWait가 지났으면 degraded로 열고 warn 1회를 남긴다.
  - `fun open()`
  - `companion object { val OPEN }`
- `application/job/premium/PremiumBackfillSettings.kt`
  - `data class PremiumBackfillSettings(lookback=7d, scanInterval=10m, rollupSettle=2m, flatFillMaxMinutes=5, maxBatchesPerScan=3, batchJoinGap=6h, batchMaxSpan=3d, redisMinuteRetention=25h)`
- `application/job/premium/PremiumBackfillJob.kt`

  생성자 인자:
  ```
  aggregations: PremiumAggregationReadPort,
  aggregates: PremiumAggregatePort,
  sources: PremiumSourceHistoryPort,
  writes: PremiumBackfillWritePort,
  market: BatchMarketProvider,
  gate: PremiumBackfillGate,
  executor: JobExecutor,
  clock: Clock,
  windows: AggregationWindowPolicy,
  settings: PremiumBackfillSettings,
  box: BackfillBoxTarget?,
  jobConfigs: JobConfigProvider
  ```

  `data class BackfillBoxTarget(val store: PremiumBoxStore, val settings: PremiumBoxSettings, val zone: ZoneId)`

  `run(): JobResult`의 순서는 다음과 같다.
  1. supports 확인 (P8)
  2. 주기 확인 (P7)
  3. 7일 분봉 읽기
  4. 기동 뒤 실시간 분봉 확인. 첫 성공 정리 전까지만 한다.
  5. 공백 → 묶음 (P1, P3) → 최대 3묶음 load → build → insert → 25h 이내 cache
  6. 넣은 것이 있으면 분봉을 다시 읽는다
  7. 시간봉 정합
  8. 시간봉을 다시 읽고 일봉 정합
  9. 박스 (P4)
  10. Redis 재쓰기: 첫 스캔이거나 직전 Redis 실패 뒤일 때
  11. 결과:
      - 실패가 있으면 `Failure`이고, 원인은 첫 예외에 나머지를 `suppressed`로 붙인다.
      - 대기가 있으면 `Success`이고 게이트는 그대로다.
      - 그 밖에는 `gate.open()`을 하고 `Success`다.

  나머지 규칙:
  - 단계마다 예외를 잡아 실패 목록에 넣고 다음 단계로 간다. 다만 분봉 읽기가 실패하면 바로 `Failure`다.
  - 취소(`isCancellation`)는 다시 던진다.
- `application/common/JobConfig.kt`: `PREMIUM_BACKFILL`은 `lock:premium:backfill`, lease 11m, timeout 10m이다.
- `config/PremiumBackfillProperties.kt`: `@ConfigurationProperties("premium-backfill")`. enabled, lookback, scan-interval, gate-max-wait(30m), rollup-settle, flat-fill-max-minutes, max-batches-per-scan다.
- `config/PremiumBackfillConfiguration.kt`
  - gate bean은 항상 만든다. `enabled=false`이면 처음부터 열려 있다.
  - Job bean은 `@ConditionalOnBatchScheduling` + `enabled=true`일 때 만든다. 원천·쓰기 port는 필수 의존이다.
    - 구현 중 변경: 사용자 `@Configuration`의 `@ConditionalOnBean`은 infrastructure auto-configuration보다 먼저 평가돼 bean을 못 본다. 그래서 조건 대신 필수 의존으로 두고, adapter 없는 환경에서는 `enabled=false`로 끈다.
  - 박스 target은 `ObjectProvider<PremiumBoxStore>`와 `ObjectProvider<OwnerMarketBoxProperties>`로 만든다.
- `interfaces/scheduling/PremiumBackfillScheduler.kt`
  - cron은 `${batch.scheduling.premium-backfill.cron:40 * * * * *}`, zone은 `${batch.scheduling.zone:Asia/Seoul}`이다.
    - 구현 중 변경: `ScheduledTriggerValidationContractTest`는 모든 trigger 키가 `batch.scheduling.*` 등 소유 properties에서 검증되기를 요구한다. 그래서 키를 `batch.scheduling.premium-backfill.cron`으로 두고 `BatchSchedulingProperties.premiumBackfill`이 검증한다.
- 게이트 확인
  - `OwnerMarketSignalJob`에 생성자 인자 `backfillGate: PremiumBackfillGate = PremiumBackfillGate.OPEN`를 추가한다. 일일 요약 due와 hourlyDecision 앞에서 `backfillGate.isOpen()`을 본다.
  - `PremiumBoxBaselineJob`에 같은 인자를 추가한다. 마감 뒤 enqueue 앞에서 본다.
  - 두 Configuration은 `ObjectProvider<PremiumBackfillGate>`로 받는다.
- `application.yml`
  - `premium-backfill.*` 기본값
  - `batch.jobs.premium-backfill` env override
  - test 프로필의 `premium-backfill.source.*`
- 테스트
  - `apps/batch/src/test/.../application/job/premium/PremiumBackfillJobTest`(AC6 a~f): 가짜 포트, MutableClock, 직렬 executor(mockk 패턴은 `PremiumBoxBaselineJobTest`를 따른다)
  - `apps/batch/src/test/.../application/job/ownermarket/BackfillGateAlertTest`(AC7): `OwnerMarketTestFakes`를 쓴다. 게이트 단위 동작(성공에서만 열림, 30분 degraded)도 여기에 둔다.
- 검증
  - 반복 중: `./gradlew :apps:batch:test --tests '*PremiumBackfillJobTest' --tests '*BackfillGateAlertTest' --offline`
  - 커밋 전: `./gradlew :apps:batch:test --offline`

위임: 안 함. 게이트 순서·멱등 쓰기라는 L 위험 영역이고, 앞 태스크 타입에 순서대로 의존한다.

### T6. 통합 테스트 — AC8

- `apps/batch/src/integrationTest/.../application/job/PremiumBackfillJobIntegrationTest`
  - MockWebServer 3원천을 쓴다. `premium-backfill.source.*`와 `exchange-rate.endpoint`를 덮어쓴다.
  - 시나리오:
    - 2일 공백 앞뒤에 실시간 분봉(count≠4)을 넣는다.
    - 이미 있는 박스 한 날과 없는 날을 둔다.
    - 고정 Clock으로 Job을 1회 실행한다.
  - 확인할 것:
    - (a) DB 분봉
    - (b) Redis minutes의 score 범위와 TTL > 0
    - (c) DB와 Redis의 hours/days, 일봉 score가 KST 자정인지
    - (d) 박스
- 검증: `./gradlew :apps:batch:integrationTest --tests '*PremiumBackfillJobIntegrationTest' --offline`

위임: 안 함. T5 산출물에 의존한다.

### T7. 문서

`tech-docs` 에이전트가 맡는다. 대상은 다음과 같다.
- `docs/runbooks/redis-contract.md`: count=4 백필 분봉 설명만 넣는다. 계약은 바꾸지 않는다.
- `.ai/PROJECT_STATUS.md`: 필요한 줄만 고친다.
- `.ai/architecture/ARCHITECTURE_DESIGN.md`: 백필 Job과 게이트를 넣는다.
- 설정 runbook이 있으면 거기에도 반영한다.
