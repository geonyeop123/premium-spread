# plan — #199 대시보드 차트 통합

결정은 design.md D1~D11, 완료 기준은 dod.md(FROZEN). 모든 web 명령은 Node 24 로 `apps/web` 에서 실행한다.
위임: 0건. 태스크가 6개이고 T5 가 T1~T4 산출물을 모두 소비해 병렬로 나눌 묶음이 없다 — 메인 세션이 순서대로 구현한다.

## T1 데이터 — 1일 간격·KST 내림·행 타입 (AC5)

- 파일: `lib/chart/premiumSeries.ts`(필드 추가만), `lib/box/boxChartData.ts`, 테스트 `lib/box/boxChartData.daily.test.ts`(새)·`boxChartData.test.ts`(BOX_INTERVALS 단정 갱신)
- `AggregationRow` += `open?`·`high?`·`low?`·`avg?`·`count?: number | null`
- `BOX_INTERVALS` 순서 1m·1h·1d, 1d = `{refreshMs 300_000, windowMs 56d, tailMs 3d, unitMs DAY, chunkMs 56d, historyMaxMs 365d}`; `unitMinutes` 필드를 더해 백필 판정이 쓴다(1·60·1440)
- `floorTo` → KST 기준 내림(`floor((t+9h)/unit)*unit − 9h`)
- 테스트: 1d 첫 조회 집계·박스 인자, 1m·1h 첫 조회 from 불변, 세 간격 박스 요청 ≤ 60일(창·덩어리), 1d 과거 덩어리 인자
- 검증: `npm run test -- src/lib/box/boxChartData.daily.test.ts src/lib/box/boxChartData.test.ts`

## T2 봉·백필 판정 (AC1·AC2)

- 파일: `lib/chart/premiumCandles.ts`(새), 테스트 `premiumCandles.backfill.test.ts`·`premiumCandles.test.ts`
- `BACKFILL_MAX_PER_MINUTE = 4`; `isBackfillBucket(count: number | null | undefined, unitMinutes: number): boolean`
- `toPremiumCandles(rows, unitMinutes): { candles: CandlestickData<UTCTimestamp>[]; backfillRuns: BackfillRun[]; isBackfillAt(time: number): boolean }`
  - `BackfillRun = { from: UTCTimestamp; to: UTCTimestamp }`
- 검증: `npm run test -- src/lib/chart/premiumCandles.backfill.test.ts src/lib/chart/premiumCandles.test.ts`

## T3 토글 (AC3·AC4 일부)

- 파일: `lib/chart/chartToggles.ts`(새), 테스트 `chartToggles.test.ts`·`chartToggles.visibility.test.ts`
- `TOGGLE_KEYS = ['premium','entry','mid','exit','extreme','mine','fx']`, `Toggles = Record<ToggleKey, boolean>`, `DEFAULT_TOGGLES`, `TOGGLES_STORAGE_KEY`
- `parseToggles(raw: string | null): Toggles`, `loadToggles(storage: Pick<Storage,'getItem'> | null | undefined)`, `saveToggles(storage, toggles): void`
- `ChartStyle = 'candle' | 'line'`; `seriesVisibility(t, style, hasEntry): { premiumLine, premiumCandle, entry, mid, exit, high, low, mine, entryZone, exitZone, backfill }`
- 검증: `npm run test -- src/lib/chart/chartToggles.test.ts src/lib/chart/chartToggles.visibility.test.ts`

## T4 그리기 부품 (AC4 나머지·AC6)

- `lib/chart/boxLineOptions.ts`: high·low 의 `autoscaleInfoProvider` 제거(`autoscale` 필드 삭제). 테스트 갱신
- `lib/chart/boxZonesPrimitive.ts`: `zoneRects(segments, timeToX, priceToY, shown = {entry: true, exit: true})`, `BoxZonesPrimitive.setShown(entry, exit)`. 테스트 추가
- `lib/chart/backfillPrimitive.ts`(새): `backfillRects(runs, timeToX, halfBar)`, `BackfillPrimitive`(`setRuns`·`setColor`·`setVisible`, 배경 8% + 라벨 "백필 구간"). 테스트 `backfillPrimitive.test.ts`
- `lib/box/boxChartStates.ts`: `boxTooltipRows(box, unavailable, backfill = false)` 맨 앞 `백필`; `boxChartView` 가 `legend` 대신 `boxStatus` — `boxStatusText(boxCount, unavailable)`. 테스트 `boxTooltipRows.test.ts`·`boxChartStates.test.tsx` 갱신
- `lib/chart/chartTheme.ts`: `warn: '--status-warn'`
- 검증: `npm run test -- src/lib/chart/backfillPrimitive.test.ts src/lib/box/boxTooltipRows.test.ts src/lib/chart/boxLineOptions.test.ts src/lib/chart/boxZonesPrimitive.test.ts src/lib/box/boxChartStates.test.tsx`

## T5 BoxChart 연결 (AC7)

- `components/BoxChart.tsx`: `BoxChart({ entryPremium }: { entryPremium?: number | null })`
  - 계열: 김프 선(기준) · 김프 봉 · 박스선 5 · 내 진입 선 · 환율 · 앵커. primitive: 음영·백필 → 김프 선에 붙인다
  - 상태: `toggles`(마운트 뒤 `loadToggles(window.localStorage)`), `style`('candle'), 간격. 바뀔 때 `seriesVisibility` 결과를 `applyOptions({visible})` 로
  - 칩 버튼 `aria-pressed`, 봉/선 `role=group aria-label="봉 모양"`, 간격 1분·1시간·1일
  - 환율: 래퍼 `aria-hidden`·높이 0·`invisible`, 차트 상자 크기 유지
- 테스트 `components/BoxChart.test.tsx`: `vi.mock('lightweight-charts')` 가짜 차트·계열(applyOptions 기록), `boxChartApi` 는 실패하지 않는 가짜 fetch(`apiClient` mock)
- 검증: `npm run test -- src/components/BoxChart.test.tsx`

## T6 화면 확인 (AC8)

- web dev 서버 3211(`API` 프록시는 상시 api 8080, 읽기만), headless Chromium(playwright-core + `~/.cache/ms-playwright/chromium-1234`) 스크립트는 scratchpad 에 둔다
- 캡처: 1시간봉 12-09~12-15 구간(봉), 백필 봉 툴팁, 1일봉, 최고/최저 켬, 선 모드, 환율 끔
- 띄운 dev 서버는 끝나면 내린다
