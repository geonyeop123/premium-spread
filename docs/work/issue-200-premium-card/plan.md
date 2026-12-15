# 김프 카드 — 구현 계획

설계: `design.md` D1~D10 · 완료 기준: `dod.md` AC1~AC6. 경로는 모두 `apps/web/src/` 기준. 구현은 메인 세션(위임 없음 — 태스크 3개, 같은 파일을 이어 씀).

## T1 순수 함수 — `lib/dashboard/premiumCardApi.ts`, `lib/dashboard/premiumCard.ts`

공개 시그니처
- `interface CurrentPremium { symbol; premiumRate; koreaPrice; foreignPrice; foreignPriceInKrw; fxRate; observedAt }`, `fetchCurrentPremium(symbol): Promise<CurrentPremium>` — `apiClient('/premiums/current/{symbol}')`
- `premiumStatus(premium: CurrentPremium | null, error: boolean, now: number): { kind: StatusKind; label: string } | null` (D7, 10초 = `FRESH_MS`)
- `type Zone = 'entry' | 'inside' | 'exit'`, `zoneOf(rate, box): Zone` (D3 경계는 박스 안)
- `positionBadge(today: BoxToday, rate: number | null): { text: string; zone: Zone | null }` — 박스 없음·사유 문구 포함 (D3)
- `boxGauge(levels: { p30; p50; p80 }, rate: number | null, entry?: number): BoxGauge` —
  `{ ticks: {kind:'p30'|'p50'|'p80', label, pct}[]; zones: {entryPct; exitPct}; current?: Marker; entry?: Marker; toEntry: string | null; toExit: string | null }` (거리는 부호 붙은 %p 문자열),
  `Marker = { value; pct; clamped: boolean; align: 'start' | 'center' | 'end' }` (D2·D4·D5) · `GaugeLevels` 에 눈금 이름 `names?` (실제 박스는 `levelLabel`)
- `entryComparison(rate: number | null, entry?: number): { entryText: string; diffText: string; tone: Tone } | null` (D8)
- `marketLine(premium: CurrentPremium): string[]` — 구분점(·)은 컴포넌트가 넣는다 (D9)

테스트 `lib/dashboard/premiumCard.test.ts`
- describe "위치 배지" → AC1 9 케이스
- describe "막대 배치" → AC2 (기본 범위 백분율, 범위 유지, 하한 확장, 상한 cap+clamp, 진입 clamp, span 0 보정, 양 끝 거리 문자열, 라벨 정렬 12% 경계)
- describe "시세 상태" → AC4 함수 5 케이스

검증: `npm --prefix apps/web run test -- src/lib/dashboard/premiumCard.test.ts`

## T2 컴포넌트 — `components/dashboard/PremiumCard.tsx`

- `PremiumCardView(props: { premium: CurrentPremium | null; premiumError: boolean; today: BoxToday | null; todayError: boolean; entryPremium?: number; now: number })`
- `PremiumCard({ symbol = 'BTC', entryPremium }: { symbol?: string; entryPremium?: number })` — `usePolling(fetchCurrentPremium, 5000)`, `usePolling(fetchTodayBox, 5000)`, `now = Date.now()` 렌더 시점
- 막대: `data-testid="box-gauge"`, 구역 3칸(flex 폭 = 백분율), 눈금 3개 + 라벨 "P30 1.72", ▼현재 `text-chart-premium` "현재 1.58", ▼진입 `text-status-warn` "진입 1.30", 양 끝 "진입선까지 ±%p"(entry 색) / "정리선까지 ±%p"(exit 색)
- 색은 토큰 클래스만(hex·팔레트 금지 테스트)

테스트 `components/dashboard/PremiumCard.test.tsx`
- describe "진입 대비" → AC3
- describe "시세 상태" → AC4 렌더(실시간·지연·갱신 실패 시 마지막 숫자 유지)
- describe "카드 렌더" → AC5

검증: `npm --prefix apps/web run test -- src/components/dashboard/PremiumCard.test.tsx`

## T3 화면 확인 (커밋 없음) — AC6

임시 `app/premium-card-preview/page.tsx`에 `PremiumCardView` 세 벌(보유 중·보유 없음·박스 없음, 고정 데이터)을 붙여 `next dev -p 3210`,
`~/.cache/ms-playwright/chromium-1234/chrome-linux64/chrome --headless --screenshot`으로 캡처(workspace 밖 scratchpad). 끝나면 임시 파일 삭제·서버 종료.
`git status`로 임시 파일이 남지 않았는지 확인한다.

## 마무리

lint → 전체 test → build 1회, codex 표준 리뷰 + Claude 리뷰 병렬, 수정 1회, explain-pr, run.json, PR.
