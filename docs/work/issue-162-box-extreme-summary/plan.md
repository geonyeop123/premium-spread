# #162 박스 밖 극단·요약 박스 정보 — 구현 계획 (결정 수준)

결정 근거는 `design.md` C1~C11, 완료 기준은 `dod.md` AC1~AC7. 패키지: domain = `io.premiumspread.domain.ownermarket`(종류는 `...owneralert`), batch = `io.premiumspread.application.job.ownermarket`·`io.premiumspread.config`.

## T1 — 종류·key·설정 (AC6·AC7)

- `OwnerAlertKind` 끝에 `PREMIUM_BOX_EXTREME(email=false, MARKET, SILENT)` 행 추가만
- `MarketKeys.boxExtreme(pairKey, direction)` = `market.{pairKey}.box-extreme-{high|low}`
- `BoxSignalSettings.extremeCooldown: Duration = 1d`(> 0), `OwnerMarketBoxProperties.extremeCooldown` → `toSignalSettings()`
- `application.yml`: `box.extreme-cooldown: ${OWNER_ALERT_BOX_EXTREME_COOLDOWN:1d}`, routes `premium-box-extreme` 세 줄
- 테스트: `OwnerAlertRoutingTest`(기본 경로·fromKey), `OwnerMarketBoxPropertiesTest`(기본 1d·env 12h·0 실패)

## T2 — 극단 정책 (AC1)

- `BoxExtremeInput(pair, box, close, barAt)`, `BoxExtremeStates(high, low: MarketAlertState)`
- `BoxExtremePolicy.decide(input, states, cooldown, now): MarketDecision` — 방향별 독립, `close > box.high`(UP)·`close < box.low`(DOWN), 쿨다운 = `lastNotifiedAt == null || now − last ≥ cooldown`. 알리면 `lastNotifiedAt = now`
- `MarketNotice.BoxExtreme(pair, at, box, direction, close, barAt, cooldown, current: PremiumSnapshot? = null)` kind = PREMIUM_BOX_EXTREME. reference = high/low (notice 에서 계산)
- 테스트 `BoxExtremePolicyTest`: AC1 시퀀스, 경계 같음 0건, 위 쿨다운 중 아래 1건, key 불일치 예외, pair 불일치 예외

## T3 — 박스 내 위치 (AC3)

- `sealed interface BoxPosition { Within(percentile: Int), AboveHigh, BelowLow }`, `PremiumBoxPosition.of(box, rate): BoxPosition`
- 점 (low,0)·(entry.value, entry.pct×100)·(mid…)·(exit…)·(high,100). 같은 값의 점이 여럿이면 가장 큰 백분위. 구간 선형 보간 `DECIMAL64` → 정수 HALF_UP
- 테스트 `PremiumBoxPositionTest`: AC3 값 + 같은 값 점

## T4 — 본문 (AC4)

- `BoxSignalAlertContent` 에 극단 본문(⬆️/⬇️, "김프 30일 최고 돌파 x%"·"30일 최저 이탈", 판정 김프·현재 김프, 30일 최고(최저)·차이, P30·P80, 쿨다운 안내). eventKey `owner-market.{pairKey}.box-extreme-{high|low}.{barAt epochSecond}`
- `MarketNotice.DailySummary` 에 `box: PremiumBox? = null`, `boxPosition: BoxPosition? = null`, `openedAt: Instant? = null`. `DailySummaryInput` 에 `box`, `currentRate: BigDecimal?`, `openedAt` (기본 null). 정책이 위치를 계산해 notice 에 담는다
- 요약 본문: "박스" 절(P30·P80·폭·위치) 또는 "박스 없음", 실계정 절에 `SummaryPnl.Value` 일 때 "보유 기간" 줄
- 테스트 `OwnerMarketAlertContentTest` 메서드 추가

## T5 — Job 배선 (AC2·AC5)

- 박스 읽기를 `attempt("box")` 한 번으로: 박스 신호·극단은 성공값만, 요약은 실패면 보류
- 극단 판정은 boxSignal != null · 박스 있음 · 직전 완성 분봉 있음일 때만. 포지션 무관. key 2개 load 목록에 추가
- 요약 입력: 박스 결과, `observation.current?.premiumRate`, `openEpisodes?.findOpenEpisode()?.openedAt`(attempt "episode", 실패면 보류)
- 생성자 끝에 `openEpisodes: AccountOpenEpisodeReadPort? = null`, `OwnerMarketAlertConfiguration` 에서 `ObjectProvider.ifAvailable`
- 테스트: `OwnerMarketSignalJobTest` 메서드 추가(AC5), 통합 `OwnerMarketBoxExtremeIntegrationTest`(AC2, `OwnerMarketBoxSignalIntegrationTest` 와 같은 base)

## T6 — 문서

- `message-spec.md` 극단 절·요약 추가 줄, `docs/runbooks/owner-market-alert.md` 극단·요약 절과 env 2종
