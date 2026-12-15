# #201 구현 계획 (결정 수준)

설계: [design.md](design.md) · 계약: [dod.md](dod.md) (FROZEN). 구현은 메인 세션이 태스크 순서대로 한다(위임 없음 — 태스크 5개, 서로 import 로 이어져 병렬 묶음이 없다).
명령은 저장소 루트에서 Node 24 를 PATH 앞에 두고 실행한다.

## T1 API 클라이언트와 순수 표시 함수 — AC1·AC2

- 파일: `apps/web/src/lib/account/accountLiveApi.ts`, `apps/web/src/lib/account/positionView.ts`, `apps/web/src/lib/account/positionView.test.ts`
- 공개 시그니처
  - `fetchAccountLive(): Promise<AccountLive>`, `fetchAccountLiveSeries(): Promise<AccountLiveSeries>` — 타입은 #198 D7 필드 그대로(`AccountLive`·`LiveHolding`·`LiveObservation`·`LivePremium`·`LiveBreakdown`·`LiveCosts`·`LiveRisk`·`LiveEvent`·`LiveFlat`·`LiveLastClosed`·`LiveCash`·`AccountLiveSeries`·`LiveSeriesPoint`).
  - `legBars(rows: {label: string; value: number | null}[]): LegBar[]` — `LegBar = {label, text, tone, widthPct}`
  - `liveStatus(hasData: boolean, error: boolean, stale: boolean): LiveStatus | null` — `{kind: 'ok'|'warn'|'crit'|'failed', label}`
  - `holdingDuration(openedAt: string, now: number): string`
  - `hedgeText(status)`, `eventTypeText(type)`, `marginTypeText(type)`
  - `kstClock(iso)` → `HH:mm:ss`, `kstShort(iso)` → `MM/DD HH:mm`, `kstDate(iso)` → `MM/DD`
  - `formatQuantity(v)`, `formatUsdtPrice(v)`, `formatOptionalKrw(v)`, `bucketText(seconds)`
- 테스트: describe "거래소별 막대"(AC1 값·0·null), describe "상태와 문구"(AC2 표 전부)
- 검증: `npm --prefix apps/web run test -- src/lib/account/positionView.test.ts`

## T2 내 포지션 카드 — AC3·AC4·AC5

- 파일: `apps/web/src/components/position/LegBars.tsx`, `PositionCard.tsx`, `PositionCard.test.tsx`
- 시그니처: `LegBars({bars, caption?})`, `PositionCardView({live, liveError, summary, ownerKnown, now})`, `PositionCard()`
- 소비: `usePolling(fetchAccountLive, 60000, 'position-card-live:{userId}')`, FLAT 일 때만 `usePolling(fetchPnlSummary, 60000, ...)`,
  404 판정은 `usePolling` 이 오류 종류를 버리므로 컨테이너가 fetcher 를 감싸 404 를 기록한다(`reportPnlAccess(userId,'denied')` + 렌더 null).
  `usePnlAccess() === 'owner'` 를 `ownerKnown` 으로 넘긴다(데이터 없는 실패 카드를 owner 에게만).
- 테스트: describe "보유 중"(문구·링크·제목 없음 + **"카드 숫자 합: 빗썸+바이낸스+비용 = 순손익"**, observation/breakdown/risk null),
  describe "보유 없음"(AC4 + 막대 합 = 확정 손익), describe "카드 상태"(fake timers, 비로그인·404·지연·불러오기 실패·갱신 실패·summary 호출 여부·60초)
- 검증: `npm --prefix apps/web run test -- src/components/position/PositionCard.test.tsx`

## T3 거래통계 › 현재 — AC6

- 파일: `apps/web/src/components/stats/StatsCurrent.tsx`, `NetPnlChart.tsx`, `StatsCurrent.test.tsx`
- 시그니처: `StatsCurrentView({live, liveError, series, seriesError})`, `StatsCurrent()`(로그인·404·폴링), `NetPnlChart({points})`
- 소비: `/live` 60초, HOLDING 일 때만 `/live/series` 60초(key 에 episodeId). 404 → `reportPnlAccess(userId,'denied')`, 성공 → `'owner'`.
- 테스트: 비로그인·404·첫 실패·보유 중 패널 값·risk null·지연·갱신 실패·보유 없음·series 호출 조건과 주기. 차트는 mock(jsdom canvas 없음).
- 검증: `npm --prefix apps/web run test -- src/components/stats/StatsCurrent.test.tsx`

## T4 탭과 경로 — AC7

- 파일: `apps/web/src/components/stats/StatsTabs.tsx`, `StatsTabs.test.tsx`, `apps/web/src/app/stats/layout.tsx`, `page.tsx`, `history/page.tsx`
- `StatsTabs()` — `usePathname()`·`usePnlAccess()`; owner 아니면 null. `Tabs value`·`TabsList variant="line"`·`TabsTrigger asChild` + `Link`.
- 테스트: owner 두 탭 href·선택 상태(경로 두 개), denied·unknown 이면 탭 없음, history page 가 PnlScreen 렌더(mock).
- 검증: `npm --prefix apps/web run test -- src/components/stats/StatsTabs.test.tsx`

## T5 화면 확인 — AC8

- 임시 페이지 `apps/web/src/app/preview-201/page.tsx`(커밋하지 않음)에 fixture 로 View 들을 렌더, `next dev -p 3213`, headless Chrome 캡처 → scratchpad.
  비로그인 `/stats` 는 `NEXT_PUBLIC_API_URL` 기본(`/api/v1` → next rewrite 로 8080)으로 확인. 끝나면 임시 페이지 삭제·dev 서버 종료.

## 마무리

lint·전체 test·build(R1~R3), R4 diff 확인, codex 표준 리뷰 + Claude 새 컨텍스트 리뷰 병렬 → 수정 1회 → 전체 재실행, tech-docs, run.json, explain-pr, finalize.
