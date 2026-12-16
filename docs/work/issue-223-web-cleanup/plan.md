# #223 plan

설계: `design.md`, 계약: `dod.md`(FROZEN). 모든 명령은 `apps/web`에서 Node 24(`export PATH=$HOME/.cache/node24/node-v24.24.0-linux-x64/bin:$PATH`)로 실행한다.
태스크 커밋 전 검증은 `npm run lint` + 바꾼 파일의 테스트다. 전체 `npm test`·`npm run build`는 리뷰 수정까지 끝난 뒤 한 번 돌린다.

위임: 하지 않는다. 통합 태스크(T5~T7)가 화면 파일(`StatsCurrent`·`PnlScreen`·`PositionCard`·`BoxChart`)을 공통으로 고쳐 묶음끼리 파일이 겹친다.

순서: 공용 모듈(T1·T5·T6·T7)을 먼저 만들고, 그 위에서 화면 파일을 정리(T2·T8·T9)한다. 삭제(T4)·테스트 정리(T10)는 마지막.

## T1 서버 시각 (AC1·AC2·AC3)

- 신규 `src/lib/serverClock.ts`
  - `recordServerDate(res: Pick<Response, 'status' | 'headers'>, receivedAt = Date.now()): void` — 304이거나 `Age` 헤더가 있으면 아무것도 하지 않는다. `Date` 헤더가 없거나 `Date.parse`가 NaN이면 offset = 0. 그 밖은 offset = `Date.parse(date) − receivedAt`.
  - `serverNow(): number` = `Date.now() + offset`. 테스트용 `resetServerClock()`.
- `src/lib/api.ts` `send()`: `fetch` 응답을 받으면(본문 파싱·오류 판정 전) `recordServerDate(res)`.
- `src/components/dashboard/PremiumCard.tsx`: `useNow`가 `serverNow()`로 시각을 잰다.
- 테스트
  - `src/lib/serverClock.test.ts`: `Date 헤더로 서버 시각 차이를 기록한다`, `Date 헤더가 없거나 깨졌으면 브라우저 시계로 돌아간다`, `304 응답의 Date 로는 갱신하지 않는다`, `캐시가 낸 응답(Age)의 Date 로는 갱신하지 않는다`
  - `src/lib/api.test.ts`: `응답 Date 헤더로 서버 시각을 기록한다` (성공·4xx 둘 다)
  - `src/components/dashboard/PremiumCard.test.tsx`: `신선도는 PC 시계가 아니라 서버 시각으로 판정한다` — fetch mock이 Date 헤더를 PC보다 30초 앞으로 주고, observedAt이 서버 시각 5초 전/15초 전일 때 실시간/지연.
- 검증: `npx vitest run src/lib/serverClock.test.ts src/lib/api.test.ts src/components/dashboard/PremiumCard.test.tsx`

## T5 포맷터 통합 (AC12·AC13)

- `src/lib/format.ts`
  - `toneOf(value: number | null | undefined, digits = 2): Tone` — `digits` 자리 반올림 값으로 판정, null·undefined·NaN이면 `flat`.
  - 추가: `EMPTY_AMOUNT`, `orDash<T>(value: T | null | undefined, format: (v: T) => string): string`, `formatSignedKrw(v)`(정수 반올림 후 부호; 0이면 부호 없음), `formatSignedUsdt`, `formatSignedAmount`, `formatUsdtPrice`, `formatFxRate`.
- 소비자 교체: `PositionCard`(krwTone), `StatsCurrent`(krwTone·signedUsdt·usdt·usdtAmount), `pnlView`(krwTone·formatSignedKrw·formatKrwOrDash·EMPTY_AMOUNT), `positionView`(signTone·signedAmount·formatUsdtPrice), `PnlScreen`(num·인라인 tone), `BoxChart` 환율 툴팁, `premiumCard.marketLine` 환율.
- 원래 위치의 테스트(`pnlView.test.ts`·`positionView.test.ts`)에서 옮긴 함수 테스트는 `format.test.ts`로 옮긴다.
- 테스트(`format.test.ts`): `toneOf 는 보이는 자릿수로 반올림해 판정한다`, `formatSignedKrw 는 정수로 반올림한 뒤 부호를 붙인다`, `formatFxRate 는 원/달러 환율을 소수 둘째 자리로 보인다`, `orDash 는 값이 없으면 대시를 보인다`
- 검증: `npx vitest run src/lib/format.test.ts src/lib/pnl src/lib/account src/components`

## T6 KST 통합 (AC14)

- `src/lib/chart/time.ts` → `src/lib/time.ts`. `KST_OFFSET_MS`, `KST_OFFSET_SEC = KST_OFFSET_MS / 1000`, `toKstChartTime`, `formatChartTime`, `kstDay(instant: Date)`(YYYY-MM-DD), `kstMonthDay(iso)`(MM/DD), `kstClock`, `kstShort`, `kstMonthOf`, `formatKstDateTime`.
- `boxApi.ts`·`boxChartData.ts`의 로컬 오프셋 상수를 지우고 import. 옛 이름 import 전부 교체.
- 테스트 `src/lib/time.test.ts`: `kstDay 는 KST 자정을 넘으면 다음 날이다`, `kstMonthDay 는 MM/DD`, 옮긴 함수의 기존 테스트.
- 검증: `npx vitest run src/lib`

## T7 상태 표식 (AC15)

- 신규 `src/lib/status.ts`: `StatusKind`, `STATUS_DOT_CLASS`, `STATUS_TEXT_CLASS`.
- `StatTile`(status prop 제거와 함께 로컬 상수 삭제), `LiveStatusMark`, `PremiumCard`, `premiumCard.ts`, `positionView.ts`가 여기서 import.
- 검증: AC15 grep + `npx vitest run src/components src/lib/dashboard src/lib/account`

## T2 손익 선 차트 (AC4·AC5)

- 신규 `src/components/chart/PnlLineChart.tsx`: `PnlLineChart({ points, height, formatValue, step?, zeroLine? })`. 차트를 만들 때 `needsFit = true`, 데이터 effect에서 `setData` 후 `needsFit`이면 `fitContent()`하고 false로.
- 신규 `src/lib/chart/linePoints.ts`: `LinePoint = { time: UTCTimestamp; value: number }`, `toLinePoints<T>(items, at: (t) => string, value: (t) => number): LinePoint[]` — 시각 ms로 안정 정렬, 초 단위 버킷, 같은 초는 뒤 항목.
- `NetPnlChart.tsx`·`PnlCurveChart.tsx` 삭제, `StatsCurrent`(HEIGHT 180, zeroLine)·`PnlScreen`(HEIGHT 240, step) 교체. `netPnlPoints`·`curvePoints`·관련 테스트를 `toLinePoints` 테스트로.
- 테스트: `src/components/chart/PnlLineChart.test.tsx` › `처음 데이터에서만 화면을 맞추고 갱신 때는 줌을 둔다`(lightweight-charts mock, rerender로 points 교체 후 fitContent 1회·setData 2회); `src/lib/chart/linePoints.test.ts` › `시각 순으로 정렬하고 같은 초는 마지막 값을 쓴다`.
- 검증: `npx vitest run src/components/chart src/lib/chart/linePoints.test.ts src/components/stats src/components/pnl`

## T3 손익 접근 재판별 (AC6)

- `src/lib/pnl/usePnlAccess.ts`: `export const PNL_ACCESS_RETRY_MS = 30_000`. 모듈 `retryGeneration`·`retryTimer`. 404 아닌 실패면 타이머를 걸고 만료 시 `retryGeneration++`·emit. 훅은 `useSyncExternalStore`로 세대 번호를 읽어 effect 의존성에 넣는다. `resetPnlAccess`와 owner/denied 확정 때 타이머 취소.
- 테스트(`usePnlAccess.test.tsx`): `판별이 일시 실패하면 30초 뒤 다시 조회한다`, `재시도 대기 중 로그아웃하면 다시 조회하지 않는다` (fake timers).
- 검증: `npx vitest run src/lib/pnl/usePnlAccess.test.tsx`

## T8 화면 알림·StatsCurrent 분할·상수·LedgerState (AC16 일부)

- 신규 `src/components/ScreenNotice.tsx`: `Notice({ children })`, `AuthGate({ subject, children })`(auth loading → 로딩, 비로그인 → 로그인 안내). `PnlScreen`·`StatsCurrent`가 사용.
- `src/components/stats/current/`: `Panel.tsx`(Panel·Kv), `HoldingDetail.tsx`, `FlatDetail.tsx`, `panels.tsx`(Trend·Legs·Costs·Risk·History) — 내부 구조는 그대로 옮긴다. `StatsCurrent.tsx`는 로더·폴러·뷰 조합만.
- 상수: `POSITION_POLL_MS`에서 `pollSecondsText`(예: `${POSITION_POLL_MS / 1000}초`)를 만들어 문구에 쓴다. `EPISODE_PAGE_SIZE = 20`(pnlApi), `HOLDING_CLOCK_MS = 30_000`(PositionCard).
- `accountLiveApi.ts` `LiveLastClosed.ledgerState: LedgerState`, `as LedgerState` 제거, `LEDGER_TEXT: Record<LedgerState, string>`.
- 검증: `npx vitest run src/components/stats src/components/pnl src/components/position src/components/dashboard`

## T9 BoxChart 분할 (AC16 일부)

- `DEFAULT_SYMBOL = 'BTC'`(`src/lib/symbol.ts`)를 `BoxChart`·`PremiumCard`가 사용.
- `src/lib/chart/boxChartSetup.ts`: 차트·시리즈 생성, 테마 적용, 가시성 적용 순수 함수. `src/components/box/useChartToggles.ts`(토글 상태·저장), `src/components/box/BoxChartControls.tsx`(칩·봉/선·간격 버튼).
- effect 순서와 렌더 DOM은 그대로. `BoxChart.test.tsx` 기존 단언이 회귀 방어선.
- 검증: `npx vitest run src/components/BoxChart.test.tsx src/lib/chart src/lib/box`

## T4 삭제 (AC7~AC11, AC21)

- `npm uninstall axios`. `public/` 삭제, Dockerfile COPY 줄 삭제.
- `DashboardView` 인라인, `StatsCurrentView`·`getAccessToken` export 제거(`api.test.ts`는 sessionStorage 키로 확인).
- `StatTile` `href`·`status` 제거, `mergeAggregationRows` `mode` 제거(테스트의 prepend 케이스 삭제), `hasMore` 필드 제거(테스트 mock 응답에서도), `liveFixtures` → `src/test/liveFixtures.ts`.
- 옛 대시보드 주석 삭제, README 재작성.
- 검증: AC7~AC11 grep, `npx vitest run src/lib/api.test.ts src/components/StatTile.test.tsx src/lib/chart/premiumSeries.test.ts`, AC21 docker 실측(T10 뒤 최종 코드로).

## T10 테스트 정리 (AC18)

- `BoxChart.test.tsx`: `vi.useFakeTimers({ toFake: ['Date', 'setInterval', 'clearInterval'], now: FIXED })`, ROWS는 FIXED 기준. `(a)`를 칩 개수만 단언하는 테스트와 `진입 김프가 있으면 진입선이 보인다` 테스트로 나눈다.
- `legacyRedirects.test.ts`: `getPathMatch`(next/dist/shared/lib/router/utils/path-match)로 각 redirect의 source를 매칭해 `/box`→`/`, `/pnl`→`/stats/history`, `/trackings/1`·`/trackings`→`/stats`, `/stats`는 어느 것에도 안 걸림을 단언.
- `StatTile.test.tsx`: href 테스트 삭제, status 단언 삭제(T4와 함께).
- 검증: `npx vitest run src/components/BoxChart.test.tsx src/lib/legacyRedirects.test.ts src/components/StatTile.test.tsx`

## 마무리

1. codex 표준 리뷰 + 새 컨텍스트 Claude 리뷰 병렬 → 합쳐서 수정 1회
2. 전체: `npm run lint && npm test && npm run build`, `npm ls --depth=0`
3. AC21 docker build/run, AC20 Playwright 관찰 → `evidence/`
4. tech-docs → run.json → understanding.md → PR(표시 변경 절 포함) → CI → worker_done
