# #181 구현 계획 (결정 수준)

설계: `design.md` H1~H11 · 계약: `dod.md` AC1~AC7. 모든 명령은 Node 24 로 실행한다.

## T1. 데이터 계층 — 합치기·폴링 공존·과거 조회 (AC1·AC2·AC3)

- 파일: `apps/web/src/lib/box/boxChartData.ts`
- 시그니처
  - `BOX_INTERVALS` 항목에 `chunkMs`(1h 30일·1m 1일), `historyMaxMs`(1h 365일·1m 7일)
  - `BoxChartData` += `windowFrom: string`, `historyLoaded: boolean`, `historyEnd: boolean`, `historyError: boolean`
  - `prependRows(existing: AggregationRow[], incoming: AggregationRow[]): AggregationRow[]`
  - `mergeBoxRange(prev: BoxRange | null, incoming: BoxRange, from: string, to: string): BoxRange` — `[from,to)` 날짜는 incoming, 밖은 prev
  - `loadBoxChart(interval, now, prev, deps)` — 자르기 시각 = `prev?.historyLoaded ? prev.windowFrom : 창 시작`. 박스는 `mergeBoxRange(prev.range, 응답, 요청 from, 요청 to)` 후 자르기 시각의 KST 날짜보다 이른 날짜를 버림. 과거 필드는 prev 에서 이어받음(첫 조회는 `windowFrom = 창 시작`, 나머지 false)
  - `loadBoxHistory(interval, now, prev, deps): Promise<BoxChartData>` — prev 는 행이 있는 스냅숏. 실패해도 거부하지 않고 `historyError: true` 인 prev 를 낸다
- 테스트
  - `boxChartData.merge.test.ts` (AC1): 경계 중복·0행·순서 / 구간 안 새 응답 우선·밖 유지·오름차순
  - `boxChartData.poll.test.ts` (AC2): 과거 로딩 스냅숏에서 폴링 뒤 첫 행·10-03 박스 유지, 박스 요청 구간, 과거 필드 유지 / 미로딩이면 창 밖 행 버림
  - `boxChartData.history.test.ts` (AC3): 1h·1m 요청 구간, 성공 시 windowFrom·historyLoaded, 상한 당김 + historyEnd, 0행 historyEnd·불변, 집계 실패·박스 실패 각각 historyError·불변, 성공 시 historyError 해제
  - 기존 `boxChartData.test.ts` 의 `toEqual` 결과에 새 필드를 더한다(동작 기대는 그대로)
- 검증: `npm --prefix apps/web run test -- src/lib/box/boxChartData.merge.test.ts` 등 AC 별 단일 명령

## T2. 세션 — 직렬화·가드 (AC4)

- 파일: `apps/web/src/lib/box/boxChartSession.ts`
- 시그니처: `class BoxChartSession { constructor(deps: BoxChartDeps, clock: () => Date, interval: BoxInterval); readonly snapshot: BoxChartData | null; readonly historyLoading: boolean; switchInterval(i): void; poll(): Promise<BoxChartData>; loadHistory(): Promise<BoxChartData | null> }`
- 결정: 내부 promise 체인 하나로 poll·loadHistory 직렬화(앞 작업 실패가 체인을 끊지 않게). `loadHistory` 가드는 큐에 넣기 전에 동기로 판단(진행 중·`historyEnd`·스냅숏 없음/0행 → `null`). 세대가 바뀐 결과는 스냅숏에 쓰지 않고 `loadHistory` 는 `null`. `poll` 은 세대가 바뀌어도 결과를 돌려준다(usePolling 이 key 로 버린다)
- 테스트 `boxChartSession.test.ts`: AC4 (a)~(f). 지연은 수동 resolve 되는 deferred 로 만든다
- 검증: `npm --prefix apps/web run test -- src/lib/box/boxChartSession.test.ts`

## T3. 위치 유지 (AC5)

- 파일: `apps/web/src/lib/chart/keepViewAfterPrepend.ts`
- 시그니처: `prependedCount(prevTimes: number[], nextTimes: number[]): number`, `keepViewAfterPrepend(scales: Array<{ setVisibleLogicalRange(r: VisibleRange): void }>, before: VisibleRange | null, n: number): void`
- 트리거: `bindHistoryTrigger(scale: { subscribeVisibleLogicalRangeChange; unsubscribeVisibleLogicalRangeChange }, onTrigger: () => void, opts = { threshold: 10, debounceMs: 300 }): () => void` — 해제 함수가 구독·타이머를 정리한다
- 테스트 `keepViewAfterPrepend.test.ts`: prependedCount·keepViewAfterPrepend 단위 + 연쇄 방지 흐름(가짜 timeScale 이 setVisibleLogicalRange 를 받으면 그 범위를 알린다, 가짜 타이머, 실제 세션·toPremiumSeries·toBoxOverlay·timeAnchor) — 과거 집계 fetch 정확히 1회
- 검증: `npm --prefix apps/web run test -- src/lib/chart/keepViewAfterPrepend.test.ts`

## T4. 상태 문구 (AC6)

- 파일: `apps/web/src/lib/box/boxChartStates.ts` 에 `boxHistoryNote(loading: boolean, error: boolean): string | null`
- 테스트 `boxHistoryNote.test.ts`

## T5. 컴포넌트 연결 (AC7 사전 조건)

- 파일: `apps/web/src/components/BoxChart.tsx`
- 결정: 세션은 `useRef` 로 한 번 만든다(`boxChartApi('BTC')`, `() => new Date()`). 간격 전환 effect 가 `session.switchInterval`. `usePolling(() => session.poll(), …)`. 과거 조회 성공 시 `historyVersion` state 를 올려 다시 그린다. 그리기 effect 는 `session.snapshot ?? data` 를 그리고, 이전 앵커 시각을 ref 에 두어 `prependedCount` → `keepViewAfterPrepend`(그리기 전 김프 패널 `getVisibleLogicalRange()`). 트리거는 차트 생성 effect 에서 `subscribeVisibleLogicalRangeChange`, `from < 10` 이면 300ms debounce 후 `loadHistory`(정리 시 타이머 해제). 상태 문구는 김프 패널 안 `absolute bottom-1 left-1` 오버레이
- 검증: lint·test·build, 로컬 캡처(AC7)
