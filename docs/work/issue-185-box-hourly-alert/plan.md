# #185 박스권 시간당 알람 — plan

design.md D1~D12, dod.md AC1~AC5(FROZEN). 순서: Domain 불변식 → 정책 → 본문 → Job → 통합.
`apps/batch` Kotlin을 고치는 태스크는 시작 전에 `.ai/rules/batch.md`를 끝까지 읽는다.

## Task 1: 알림 종류·key·라우팅 env (AC5, R2)

- 파일
  - `domain/.../owneralert/OwnerAlertRouting.kt` — `BOX_HOURLY(OwnerAlertRoute(email = false, discord = DiscordRoute(DiscordTarget.MARKET, DiscordPush.SILENT)))`를 `PREMIUM_BOX_EXTREME` 다음에 추가한다
  - `domain/.../ownermarket/MarketAlertModel.kt` — `MarketKeys.boxHourly(pairKey: String): String = "market.$pairKey.box-hourly"`
  - `apps/batch/src/main/resources/application.yml` — `owner-alert.routes.box-hourly.{email,discord,push}: ${OWNER_ALERT_BOX_HOURLY_{EMAIL,DISCORD,PUSH}:}`. 위치는 `premium-box-extreme` 다음이다
- 테스트
  - `OwnerAlertRoutingTest`에 `` `BOX_HOURLY 기본 경로는 메일 없이 market 무음이고 box-hourly key 로 되돌아온다` `` 추가. `defaultRoute == OwnerAlertRoute(false, DiscordRoute(MARKET, SILENT))`와 `fromKey("box-hourly") == BOX_HOURLY`를 단언한다
  - 기존 테스트 중 "종류 수"나 "전체 종류 목록"을 단언하는 것(`OwnerMarketAlertKindTest`, `OwnerAlertYamlContractTest` 등)이 깨지면 새 종류를 반영해 갱신한다
- 검증: `./gradlew :domain:test --tests io.premiumspread.domain.owneralert.OwnerAlertRoutingTest --offline` (RED/GREEN), 커밋 전 `./gradlew :domain:test :apps:batch:test --offline`

## Task 2: 시간당 판정 정책 (AC1)

- 파일: `domain/.../ownermarket/BoxHourlyPolicy.kt` (신규), `MarketNotice.kt`에 `BoxHourly` 추가
- 공개 시그니처

```kotlin
/** 직전 1시간 [from, from+1h) 의 분봉 OHLC. */
data class HourBar(val from: Instant, val open: BigDecimal, val high: BigDecimal, val low: BigDecimal, val close: BigDecimal)

data class BoxHourlyInput(
    val box: PremiumBox?, val currentRate: BigDecimal?, val lastHour: HourBar?,
    val pnl: AccountPnlLatest?, val openedAt: Instant?,
)

object BoxHourlyPolicy {
    val READY_GRACE: Duration = Duration.ofMinutes(5)
    fun due(state: MarketAlertState, now: Instant, zone: ZoneId): Boolean
    fun ready(minutes: List<PremiumAggregationSnapshot>?, now: Instant, zone: ZoneId): Boolean
    fun lastHour(minutes: List<PremiumAggregationSnapshot>?, now: Instant, zone: ZoneId): HourBar?
    fun decide(state: MarketAlertState, pair: MarketPair, input: BoxHourlyInput,
               settings: MarketAlertSettings, now: Instant, zone: ZoneId): MarketDecision
}
```

- `MarketNotice.BoxHourly(pair, at, hour: Instant, box: PremiumBox?, currentRate: BigDecimal?, lastHour: HourBar?, pnl: SummaryPnl, openedAt: Instant?)`, `kind = BOX_HOURLY`. `hour` = zone 기준 `floorHour(now)`
- 결정
  - `floorHour(t) = t.atZone(zone).truncatedTo(HOURS).toInstant()`
  - due: `state.lastNotifiedAt == null || floorHour(lastNotifiedAt) < floorHour(now)`
  - ready: `minutes`에 `observedAt == floorHour(now) − 1분`인 봉이 있거나 `now >= floorHour(now) + READY_GRACE`
  - lastHour: `observedAt ∈ [floorHour(now) − 1h, floorHour(now))`인 봉을 시간순으로 정렬한다. 개수가 `ceil(60 × 0.8) = 48` 미만이면 null. 근거 판정은 기존 `MarketEvidence`/`MarketObservation`의 80% 헬퍼가 있으면 그것을 쓴다
  - decide: `MarketKeys.requireKey(state, boxHourly(pairKey(pair)))`. 다음 상태는 `state.copy(lastNotifiedAt = now)`, notice 1건. pnl은 `DailySummaryPolicy.summaryPnl(input.pnl, settings, now)`로 바꾼다
- 테스트 `BoxHourlyPolicyTest` (신규, AC1의 경계값을 모두 단언): due 4케이스, ready 4케이스, lastHour(60개 OHLC, 범위 밖 12:59·14:00 제외, 48개 → 값, 47개 → null), decide(notice 1건, hour = 14:00 KST, lastNotifiedAt = now, key가 다르면 IllegalArgumentException)
- 검증: `./gradlew :domain:test --tests io.premiumspread.domain.ownermarket.BoxHourlyPolicyTest --offline`, 커밋 전 `./gradlew :domain:test --offline`

## Task 3: 본문과 eventKey (AC2)

- 파일: `domain/.../ownermarket/OwnerMarketAlertContent.kt`
- 결정
  - eventKey 분기: `"$base.box-hourly.${notice.hour.epochSecond}"`
  - `message`의 `when`에 `is MarketNotice.BoxHourly -> hourly(notice, zone)`을 추가한다(일반 Parts 경로, author `시장 · BTC …`)
  - emoji `📦`, core `박스 정시 보고 HH:00`(HH = hour의 zone 시각), color는 `SUMMARY_COLOR`
  - footer `매시 정각 발송 · 대상 {HH−1}:00 ~ {HH}:00 {zoneAbbreviation}`
  - Embed rows (순서 고정)
    1. `현재 김프`(`AlertFormat.percent` / `확인 불가`), `박스 내 위치`(`positionText` 재사용, 박스 없음이면 `박스 없음`)
    2. 거리 P30·P50·P80 — 셀 이름 `P30 {값}` 등, 셀 값 `AlertFormat.percentPoint(current − level)` / `확인 불가`
    3. 거리 30일 최고·30일 최저 (같은 규칙). 박스 null이면 2·3행 대신 `박스 없음` 한 셀
    4. 직전 1시간 시가·고가·저가·종가 (`AlertFormat.percent`). null이면 `직전 1시간 집계 부족` 한 셀
    5. 실계정 순수익률(일일 요약의 `pnlValue` 규칙과 같은 표기) + 보유 중일 때만 `보유 기간`(`holdingText`)
  - 메일 blocks는 같은 내용을 Section·Pairs로 만든다(일일 요약 패턴)
  - 일일 요약 코드와 겹치는 pnl 표기·셀 조립은 private 헬퍼로 뽑아서 둘이 같이 쓴다. 일일 요약 출력은 바꾸지 않는다
- 테스트 `OwnerMarketAlertContentTest`에 추가: 제목·footer·eventKey 정확 문자열, 위치·거리 5개 값(표본 박스·현재 1.25), OHLC 셀, 보유 중 보유 기간, 결측 5종(박스 null / 현재 null / lastHour null / Unavailable / NoPosition에는 보유 기간 셀 없음)
- 검증: `./gradlew :domain:test --tests io.premiumspread.domain.ownermarket.OwnerMarketAlertContentTest --offline`, 커밋 전 `./gradlew :domain:test --offline`

## Task 4: Job 배선 (AC3)

- 파일: `apps/batch/.../job/ownermarket/OwnerMarketSignalJob.kt`
- 결정
  - `boxSignal != null`일 때만 `MarketKeys.boxHourly(pairKey)`를 load 목록에 넣는다
  - 판정 순서: 다른 정책 뒤에 `state(boxHourly, BOX_HOURLY)` → `BoxHourlyPolicy.due` → `ready(observation.minutes, …)` → 입력 읽기 → `decide`
  - 입력: 박스는 회차의 `boxRead`(Result)를 재사용한다. pnl은 `attempt("pnl") { pnlLatest.find() }`, 에피소드는 `attempt("episode") { openEpisodes?.findOpenEpisode() }`. **세 Result 중 하나라도 failure면 보류**(decision 없음). 현재 김프 = `observation.current?.premiumRate`, lastHour = `BoxHourlyPolicy.lastHour(observation.minutes, …)`
  - due·ready가 모두 참일 때만 pnl·episode를 읽는다(매 30초 불필요한 읽기 방지). 같은 회차에 요약도 due면 읽기가 중복될 수 있는데, 이것은 허용한다(단순함 우선)
- 테스트 `OwnerMarketSignalJobTest`에 추가(기존 `OwnerMarketTestFakes` 사용): 14:00:30 1건 + 상태 저장 + notice 필드, 14:01:00 재실행 0건, 박스·pnl·에피소드 예외 각각 0건 + `box-hourly` 상태 미기록 후 다음 회차 1건, `boxSignal` null이면 0건이고 load key에 `box-hourly`가 없다
- 검증: `./gradlew :apps:batch:test --tests io.premiumspread.application.job.ownermarket.OwnerMarketSignalJobTest --offline`, 커밋 전 `./gradlew :apps:batch:test --offline`

## Task 5: 실제 MySQL 통합 (AC4)

- 파일: `apps/batch/src/integrationTest/.../application/job/OwnerMarketBoxHourlyIntegrationTest.kt` (신규). `OwnerMarketBoxSignalIntegrationTest`의 base·fixture(박스 행, 분봉, 현재 김프, 고정 Clock)를 그대로 쓴다
- 테스트: 14:00:30 회차 → `BOX_HOURLY` outbox 행이 DISCORD·MARKET·SILENT로 1개, EMAIL 0개. 14:30:00 회차 → 1개 유지. 15:00:30 회차(14:59 분봉 준비) → 2개
- 검증: `./gradlew :apps:batch:integrationTest --tests io.premiumspread.application.job.OwnerMarketBoxHourlyIntegrationTest --offline`

## 마무리 (컨트롤러)

- 전체 gate 1회: `./gradlew test architectureTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon` (R1, R2 포함)
- 문서: tech-docs 에이전트 — `docs/runbooks/owner-market-alert.md`(알림 표 행, 라우팅 표, override env 목록, 노출 범위에 시간당 보고 추가, 한계: 00시 박스 없음·하루 24건·grace 5분), `docs/runbooks/account-pnl-alert.md` override `{KIND}` 목록(26 → 27), `.ai/PROJECT_STATUS.md`. 끝나면 `bash docs/check-documentation.sh`(R3)
