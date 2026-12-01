# #173 구현 계획 (결정 수준)

검증 명령 기본: `npm --prefix apps/web run test -- <파일>` / 전체 `npm --prefix apps/web run test`, `run lint`, `run build`.
경로는 모두 `apps/web/src/` 기준.

## T1 숫자 표기 (AC5)

- 파일: `lib/format.ts`, `lib/format.test.ts`
- 시그니처: `formatPercent(v: number): string`, `formatSignedPercent(v)`, `formatSignedPercentPoint(v)`, `formatKrw(v)`, `formatUsd(v)`, `toneOf(v): 'up' | 'down' | 'neutral'`
- 결정: 소수 2자리 고정, 양수만 `+` 를 붙이고 0 은 부호 없음, `-0` 은 `0.00`. 원화 `ko-KR` 천 단위, 달러 소수 2자리
- 테스트: `format.test.ts` — AC5 값 전부 + 반올림 경계(`0.005` 류는 단정하지 않음 — 부동소수 표현에 기댄 단정 금지)

## T2 테마 (AC1)

- 파일: `lib/theme.ts`, `lib/theme.test.ts`, `components/ThemeToggle.tsx`, `components/ThemeToggle.test.tsx`
- 시그니처: `type Theme = 'dark' | 'light'`, `THEME_STORAGE_KEY = 'ps-theme'`, `resolveTheme(stored: string | null): Theme`, `currentTheme(root?): Theme`, `applyTheme(theme, root?, storage?): void`, `toggleTheme(root?, storage?): Theme`, `THEME_INIT_SCRIPT: string`
- 결정: `applyTheme` 은 `root.classList.toggle('dark', theme==='dark')` + `root.style.colorScheme` + 저장. 저장 실패(`try/catch`)는 무시. 초기 스크립트는 `resolveTheme` 와 같은 규칙을 문자열 IIFE 로 갖되, 테스트가 스크립트를 실제 실행해 같은 결과를 단정한다
- `ThemeToggle`: lucide `Sun`/`Moon`, `aria-label` "라이트 모드로 전환"/"다크 모드로 전환". 마운트 전에는 SSR 기본(dark) 아이콘
- 테스트: `resolveTheme` null·'light'·'garbage'; 스크립트 실행 2분기; 토글 클릭 2회 왕복

## T3 차트 시간·계열 변환 (AC3)

- 파일: `lib/chart/time.ts`(`KST_OFFSET_SEC`, `toKstChartTime(iso: string): UTCTimestamp`), `lib/chart/premiumSeries.ts`(`AggregationRow`, `toPremiumSeries(rows): { premium: LineData[]; fx: (LineData | WhitespaceData)[] }`), `lib/chart/premiumSeries.test.ts`
- 결정: 같은 시각 중복은 뒤 행이 이긴다, 시각 오름차순. `close` 가 null 인 행은 두 계열 모두에서 빠진다(김프 없는 시각은 축에 두지 않음)
- 테스트: AC3 3행 케이스, 중복·역순 입력 정렬

## T4 시간축 동기화 (AC2, CR1 개정)

- 파일: `lib/chart/syncVisibleRange.ts`, `lib/chart/syncVisibleRange.test.ts` (처음 계획 `syncTimeRange.ts` 에서 개명)
- 시그니처: `interface RangeScaleLike { subscribeRangeChange(h); unsubscribeRangeChange(h); setRange(r) }`, `syncVisibleRange(a, b): () => void`, `logicalRangeScaleOf(timeScale): RangeScaleLike`, `setSharedTimeRange(timeScales, range): void`
- 결정: logical range 동기화. 재진입 가드 두 겹 — (1) 반대쪽 `setRange` 호출 중 플래그, (2) 늦은 echo 는 방금 넣은 범위와 같으면 한 번 무시
- 테스트: 동기·비동기 echo 가짜에서 a→b 1회·b→a 0회, 소수·빈 공간 논리 범위 그대로 전달, null, 해제, 어댑터 위임, 공유 fit
- 연계(CR2): `premiumSeries.ts` 에 `mergeAggregationRows(existing, incoming, 'append'|'prepend')` — 폴링·과거 구간 합치기 단일 경로, 테스트는 `premiumSeries.test.ts`

## T5 hex 금지 검사 (AC4)

- 파일: `lib/noHexColors.test.ts`
- 결정: `findHexColors(text): string[]` 를 테스트 파일 안에 둔다. 정규식은 따옴표·백틱 문자열 안의 `#` + 16진 3/4/6/8자리 뒤 비단어 경계. `src` 를 `fs` 로 재귀 순회, `*.test.ts(x)` 제외
- 테스트: 표본(정상 3·위반 4) + 저장소 전체 0건. RED 는 현 `PremiumChart.tsx` 의 hex 5건

## T6 토큰·레이아웃·헤더·패널 (AC1 배선, AC8)

- 파일: `app/globals.css`, `app/layout.tsx`, `components/Header.tsx`, `components/ui/card.tsx`
- 결정: design I3·I4·I7·I8. `@theme inline` 에 `--color-up` 등, `--font-mono` 유지 + `.tabular` 유틸 대신 Tailwind `tabular-nums` 사용. body 에 `font-sans`. 헤더 `NAV_ITEMS: { href, label, auth?: boolean }[]` 로 대시보드·포지션(로그인 시)

## T7 StatTile (AC6)

- 파일: `components/StatTile.tsx`, `components/StatTile.test.tsx`
- 시그니처: `StatTile({ label, value, sub?, tone?: 'up'|'down'|'neutral', status?: { kind: 'ok'|'warn'|'crit'; label: string }, href?, className? })`
- 결정: 값은 `font-mono tabular-nums text-xl`, tone 이 up/down 이면 `text-up`/`text-down`. 상태는 점(`bg-status-*`) + 문구. href 면 `next/link`

## T8 대시보드 적용 (AC8, AC4 GREEN)

- 파일: `components/PremiumDisplay.tsx`, `components/PremiumChart.tsx`, `lib/chart/chartTheme.ts`
- `chartTheme.ts`: `ChartTheme { text, grid, crosshair, premium, fx, surface }`, `readChartTheme(root): ChartTheme`(CSS 변수 읽기), `useChartTheme(): ChartTheme | null`(MutationObserver on `<html>` class), `baseChartOptions(theme, height)`
- `PremiumChart`: 김프 패널(280, 가격 포맷 `x.xx%`)·환율 패널(160, 가격 포맷 소수 2), 각 패널 제목 앞 색 점 + "김프 (%)"/"환율 (KRW)", 크로스헤어 툴팁(KST `MM-DD HH:mm` + 값), `syncTimeRange`, 첫 응답 뒤 `setSharedTimeRange`, 과거 로딩 트리거는 김프 패널 logical range 유지, 테마 바뀌면 `applyOptions`
- `PremiumDisplay`: StatTile 4개, 로딩·오류는 패널 안 문구
- 검증: 전체 test·lint·build, 캡처
