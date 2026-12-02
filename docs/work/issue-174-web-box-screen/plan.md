# #174 웹 박스 화면 — plan (결정 수준)

- 계약: `dod.md`(FROZEN, CR1 반영), 결정: `design.md` I1~I14. 정본 `docs/work/kimp-box-chart-ui/design.md` D13~D20.
- 모든 경로는 `apps/web/` 기준. 검증은 Node 24(`engines ^24.15.0`)로 `npm --prefix apps/web run test|lint|build`.
- 순서: T1~T4 순수 함수(테스트 먼저, RED 확인) → T5~T6 화면 배선 → T7 캡처.

## T1 박스 API 클라이언트 (AC6)

- 파일: `src/lib/box/boxApi.ts`, `src/lib/box/boxApi.test.ts`
- 시그니처
  - 타입 `BoxLevel {percentile:number; value:number}`, `Box {boxDate:string; windowFrom:string; windowTo:string; entry; mid; exit: BoxLevel; high:number; low:number; sampleCount:number; expectedCount:number; computedAt:string}`, `BoxRange {boxes:Box[]; missingDates:string[]}`, `BoxPosition {kind:'WITHIN'|'ABOVE_HIGH'|'BELOW_LOW'; percentile:number|null}`, `BoxCurrent {rate; observedAt; fresh}`, `BoxToday {boxDate; box:Box|null; current:BoxCurrent|null; position:BoxPosition|null; distanceToEntry:number|null; distanceToExit:number|null}` — `PremiumResponse` 정본과 같은 이름
  - `kstDate(instant: Date): string` (KST `YYYY-MM-DD`, `Intl` 대신 `+9h` 후 UTC 필드 — 시스템 시간대 무관)
  - `kstBoxDateRange(start: Date, end: Date): {from:string; to:string}` — to = kstDate(end)+1일
  - `fetchBoxRange(symbol, from, to): Promise<BoxRange>`, `fetchTodayBox(symbol): Promise<BoxToday>` — `apiClient` 사용
- 테스트: `boxApi.test.ts` — 24h 창 2일, KST 자정 넘김 창 `{12-01, 12-03}`(UTC 날짜로 계산하면 `{11-30, 12-02}` 가 나와 판별), 30일 창 31일, `process.env.TZ` 무관(Date 를 epoch 로 만들고 UTC 필드만 쓰므로 TZ 를 바꿔 같은 결과 단정)

## T2 계단선·시간축 (AC1·AC2·AC3·AC4)

- 파일: `src/lib/chart/boxSeries.ts` + 테스트 4개 `boxSeries.{steps,missing,align,lookup}.test.ts`
- 시그니처
  - `boxDayStart(date: string): UTCTimestamp` = `toKstChartTime(\`${date}T00:00:00+09:00\`)`
  - `type BoxLine = (LineData<UTCTimestamp> | WhitespaceData<UTCTimestamp>)[]`
  - `interface BoxSegment {from: UTCTimestamp; to: UTCTimestamp; box: Box}`
  - `interface BoxOverlay {lines: {entry; mid; exit; high; low: BoxLine}; segments: BoxSegment[]}`
  - `toBoxOverlay(range: BoxRange, premiumTimes: UTCTimestamp[]): BoxOverlay` — 창 = `[premiumTimes[0], premiumTimes.at(-1)]`, 비면 빈 결과
  - `timeAnchor(premiumTimes, overlay): WhitespaceData<UTCTimestamp>[]`
  - `boxAt(segments, time): Box | null` — `from ≤ time < to`, 마지막 구간은 `time ≤ to`
- 알고리즘(비자명)
  1. 날 목록 = 박스 날(box) ∪ 결손 날(null), 날짜 오름차순. `t = boxDayStart(d)`.
  2. `t > end` 인 날은 버린다. `t ≤ start` 인 날은 마지막 하나만 남기고 `t = start`.
  3. 박스 날: 다섯 줄에 값 점 `(t, value)`. 결손 날: 다섯 줄에 whitespace `(t)`.
  4. (I2a) 박스 날 다음이 결손 날이면, 두 시각 사이(열린 구간)의 마지막 김프 시각에 같은 값 점을 하나 더 둔다. 없으면 생략.
  5. 마지막 남은 날이 박스이고 `end > t` 이면 `(end, value)` 를 더한다.
  6. segments: 박스 날마다 `[t, 다음 날 t 또는 end)`, 폭 0 이면 생략.
  - 같은 시각 점이 두 번 생기지 않게 한다(lightweight-charts 는 시각 오름차순·중복 금지).
- (CR2 이후) 3·4 단계는 대체됐다: 결손 날은 whitespace 가 아니라 다섯 줄 모두 `color: 'transparent'` 값 점이고 닫기 점은 없다(design I2a). 구현에는 `BoxSegment.toInclusive`(창 마지막 구간만 `time ≤ to`)와 `BoxOverlay.lastIsMissing`(마지막 날이 결손이면 차트가 박스선 축 라벨을 끈다)가 더 있다
- 테스트가 단정하는 것: AC1(경계 시각 = `toPremiumSeries` 시각, 다섯 줄 값, 창 시작 당김·창 끝 점, 창 뒤 날 없음), AC2(결손 날 다섯 줄 whitespace, 결손 없는 입력과 다름, segments 제외, 결손 앞 날 닫기 점), AC3(CR1: 김프·박스 점 시각 포함·정렬·중복 없음·전부 whitespace), AC4(박스 날 → 박스, 결손 날·첫 구간 전 → null)

## T3 타일 문구·표 (AC5·AC7)

- 파일: `src/lib/box/boxTiles.ts`(+test), `src/lib/box/boxTable.ts`(+test)
- 시그니처
  - `type TileSpec = Pick<StatTileProps, 'label'|'value'|'sub'|'tone'|'status'|'href'>`
  - `positionText(p: BoxPosition): string` — `약 P38` / `30일 최고 위` / `30일 최저 아래`
  - `boxTodayTiles(today: BoxToday, symbol = 'BTC'): TileSpec[]` — 4개, 박스 없음 2개
  - `dashboardBoxTile(today: BoxToday | null, error: boolean): TileSpec` — href `/box`
  - `toBoxTableRows(range: BoxRange, today: string, count = 7): BoxTableRow[]` — `{date; today:boolean; missing:boolean; entry?; mid?; exit?; high?; low?; samples?; window?; computedAt?}` 문자열은 표시용으로 이미 포맷
- 문구 정본(AC5): 현재 김프 상태 `실시간`(ok)·`지연`(warn)·`시세 없음`(crit), 값 없음 `—`. 박스 없음 타일 label `박스`, value `오늘 박스 없음`, sub `00:05 계산`. position null 사유 sub: current null → `시세 없음`, stale → `시세 지연`.

## T4 상태 처리 (AC9)

- 파일: `src/lib/box/boxChartStates.ts`(boxLegend), `src/lib/usePolling.ts`, `src/components/chart/ChartPanelState.tsx`, 테스트 `src/lib/box/boxChartStates.test.tsx`
- 시그니처
  - `boxLegend(boxCount: number, boxError: boolean): LegendItem[]` — `{key; label; swatch: 'premium'|'entry'|'mid'|'exit'|'extreme'|null}`
  - `usePolling<T>(fetcher: () => Promise<T>, intervalMs: number, key: string): {data: T | null; error: boolean; loading: boolean}` — key 가 바뀌면 data 를 비우고 즉시 다시 시작, 언마운트·key 전환 뒤 늦은 응답은 버린다
  - `ChartPanelState({status: 'loading'|'error', height})`
- 테스트: 0건 overlay·legend, 실패 문구, 가짜 타이머로 실패 → 다음 주기 재호출 → 성공 시 error false, 스켈레톤 `style.height === '280px'`, 오류 문구

## T5 차트 (AC8 — 사람 확인)

- 파일: `src/components/chart/ChartParts.tsx`(PremiumChart 에서 `bindTooltip`·`bindCrosshairSync`·`ChartTooltip`·`PanelLabel` 이동, 동작 불변 — `bindTooltip`·`ChartTooltip` 은 선택 `extraRows` 만 더함), `src/components/PremiumChart.tsx`(import 만), `src/lib/chart/boxZonesPrimitive.ts`, `src/components/BoxChart.tsx`
- `BoxZonesPrimitive implements ISeriesPrimitive<Time>`: `setSegments(segments)`, `setColors(entry, exit)`; `paneViews()` 하나, zOrder `bottom`, renderer 는 `useBitmapCoordinateSpace` 로 구간마다 두 직사각형(12% 불투명). 토큰 hex → rgba 변환 함수는 문자열 리터럴 hex 를 쓰지 않는다
- `BoxChart`: I6~I8 대로. 데이터 흐름: 집계 행(`mergeAggregationRows`) + 박스 구간 → `toPremiumSeries` → `toBoxOverlay(range, premium times)` → 김프 패널(김프 + 다섯 줄 + primitive), 환율 패널(환율 + `timeAnchor` 보이지 않는 계열). 첫 데이터 뒤 `setSharedTimeRange`. 툴팁은 `boxAt` 으로 P30·P50·P80 줄 추가
- 검증: lint·build, 캡처 (a)(b)

## T6 화면 배선 (AC8)

- 파일: `src/components/BoxTodayTiles.tsx`, `src/components/BoxTable.tsx`, `src/components/DashboardBoxTile.tsx`, `src/app/box/page.tsx`, `src/components/PremiumDisplay.tsx`(`trailing?: ReactNode`, `lg:grid-cols-5`), `src/app/page.tsx`, `src/components/Header.tsx`(NAV_ITEMS 한 줄)
- 폴링: 타일 5초(`usePolling(fetchTodayBox)`), 표 5분, 대시보드 타일 5초
- 검증: 전체 test·lint·build

## T7 캡처 (AC8 (a)(b), R4)

- 로컬 api 를 이 worktree 에서 빈 포트로 띄운다(`SPRING_PROFILES_ACTIVE=local`, `server.port`·`management.server.port` 지정). `next dev` 도 빈 포트. 캡처 스크립트는 `$CLAUDE_JOB_DIR/tmp/` 에 두고 Playwright(`~/.cache/ms-playwright` Chromium)로 `/api/v1/**` 요청을 api 포트로 넘긴다.
- (a) `**/premiums/box/BTC?*` 를 30일 목 응답(가운데 하루 결손)으로 바꿔 1시간봉 다크·라이트.
- (b) 목 없이 1분봉·1시간봉 다크·라이트, pan(drag)·zoom(wheel) 뒤 두 패널의 같은 시각 x 좌표를 `timeToCoordinate` 로 재서 같은지 기록. 대시보드 다크·라이트.
- 끝나면 api·next 를 내린다. PNG 는 커밋하지 않는다.
