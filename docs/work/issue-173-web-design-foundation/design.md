# #173 웹 디자인 기반 — 구현 결정

- 설계 정본: `docs/work/kimp-box-chart-ui/design.md` §4.2 D7~D12 (재논의하지 않는다). 이 문서는 정본을 코드로 옮길 때 정해야 하는 구현 결정만 적는다.
- 트랙: M (웹 단일 모듈, 신규 부품 다수, API 변경 없음)
- 이 이슈가 `globals.css`·`Header`·공통 부품의 소유자다. 뒤이어 #174(박스 화면)·#175(나머지 화면)가 아래 export 를 쓴다.

## 공개 부품 (후속 이슈가 쓰는 이름과 위치)

| export | 위치 | 용도 |
|---|---|---|
| `Theme`, `THEME_STORAGE_KEY`, `resolveTheme`, `applyTheme`, `toggleTheme`, `THEME_INIT_SCRIPT` | `apps/web/src/lib/theme.ts` | D7 테마 판정·적용·첫 그림 스크립트 |
| `ThemeToggle` | `apps/web/src/components/ThemeToggle.tsx` | 헤더 테마 토글 |
| `StatTile` | `apps/web/src/components/StatTile.tsx` | D10 지표 타일(라벨·값·보조값·상태 점+문구·`up/down` 어조·링크) |
| `formatPercent`, `formatSignedPercentPoint`, `formatSignedPercent`, `formatKrw`, `formatUsd`, `toneOf` | `apps/web/src/lib/format.ts` | D9 숫자 표기 |
| `syncVisibleRange`, `logicalRangeScaleOf`, `setSharedTimeRange`, `RangeScaleLike`, `VisibleRange` | `apps/web/src/lib/chart/syncVisibleRange.ts` | D11 두 패널 visible logical range 동기화 (CR1 — 이슈의 `syncTimeRange` 에서 개명) |
| `toPremiumSeries`, `mergeAggregationRows`, `AggregationRow` | `apps/web/src/lib/chart/premiumSeries.ts` | 집계 행 합치기(append·prepend) → 김프·환율 두 계열(환율 결손은 whitespace) |
| `toKstChartTime` | `apps/web/src/lib/chart/time.ts` | S5 `+9h` 보정 한곳 (D19 가 이 함수를 재사용) |
| `readChartTheme`, `useChartTheme`, `ChartTheme` | `apps/web/src/lib/chart/chartTheme.ts` | CSS 토큰 → lightweight-charts 색, 테마 전환 시 재적용 |
| `baseChartOptions` | `apps/web/src/lib/chart/chartTheme.ts` | 공통 차트 옵션(그리드·축 글자·크로스헤어·KST 축) |

## 구현 결정

| # | 결정 | 근거 |
|---|---|---|
| I1 | 테마 저장 키 `ps-theme`, 값 `dark`/`light`. 저장값이 없거나 그 밖의 값이면 다크(시스템 설정은 보지 않는다 — 정본 D7 "미선택 시 다크") | D7 |
| I2 | 첫 그림 깜빡임 방지: `layout.tsx` `<head>` 에 `THEME_INIT_SCRIPT` 인라인 스크립트. `<html>` 에는 SSR 기본으로 `class="dark"` 와 `suppressHydrationWarning` 을 둔다(스크립트가 라이트로 바꿔도 hydration 경고 없음). 스크립트는 `localStorage` 접근 실패도 다크로 떨어진다 | D7 |
| I3 | 토큰은 `globals.css` 의 `:root`(라이트)·`.dark`(다크) 두 블록에 각각 값을 적는다. 다크 = 저채도 남색(페이지 `#0b0f17`, 패널 `#111723`), 라이트 = 밝은 회색 페이지 `#f3f5f8`·흰 패널. shadcn 토큰 이름(`--background`·`--card`·`--border`…)은 유지해 기존 화면이 그대로 따라온다 | D8, #175 가 같은 이름을 쓴다 |
| I4 | 의미 색 토큰: `--up`·`--down`·`--entry`·`--exit`·`--status-ok`·`--status-warn`·`--status-crit`, 차트 토큰 `--chart-premium`·`--chart-fx`·`--chart-grid`·`--chart-axis`·`--chart-crosshair`. Tailwind 에서 `text-up`·`bg-status-ok` 처럼 쓰도록 `@theme inline` 에 `--color-*` 로 연결한다. 차트 토큰은 lightweight-charts 가 확실히 읽는 hex/rgba 로 적는다 | D8, D11 |
| I5 | 계열 색: 김프 = 보라(라이트 `#6a4ce2`/다크 `#9887ef`), 환율 = 자홍(`#c93d78`/`#e24d8b`), 진입 = 청록(`#008f75`/`#00a888`), 정리 = 주황(`#d9591a`/`#e76624`). 파랑·빨강은 `--down`·`--up`(국내 관례 하락·상승)에 예약돼 있어 계열 색으로 쓰지 않는다. `validate_palette.js` 결과: 대시보드 쌍(김프·환율 adjacent)과 박스 3색(김프·진입·정리 `--pairs all`) 모두 라이트(`#ffffff`)·다크(`#111723`) PASS | D11·D12, dataviz |
| I6 | 텍스트 의미 색 대비(WCAG, 패널 기준): `--up` 라이트 5.34·다크 6.06, `--down` 5.93·6.46. 4.5 이상이라 숫자 글자에 그대로 쓴다 | dataviz "text wears text tokens" — 김프 숫자 부호 색은 정본 S6 관례 |
| I7 | `Card` 를 얇은 테두리 패널로 바꾼다(그림자 제거, `rounded-md`, 간격 축소). 새 패널 컴포넌트를 따로 만들지 않는다 — 기존 화면이 그대로 따라오고 #175 가 덧칠만 한다 | D10, 과도한 추상화 금지 |
| I8 | 헤더: `sticky top-0`, 로고·내비(대시보드·포지션)·`ThemeToggle`·로그인. 내비 항목은 `NAV_ITEMS` 배열. **"박스" 항목은 열린 결정 O1** | D10 |
| I9 | 대시보드 지표: `PremiumDisplay` 를 `StatTile` 4개 줄(현재 김프·한국 가격·해외 가격(KRW 환산, 보조값 USD)·환율)로 바꾼다. 김프 값 색은 `toneOf(rate)` → `text-up`/`text-down` | D9·D10 |
| I10 | 차트: 김프 패널(높이 280)과 환율 패널(높이 160)을 위아래로 둔다. 두 계열은 같은 집계 행에서 만들고 환율 결손 시각에는 whitespace 점(`{time}`)을 넣어 두 패널의 점 집합·순서를 같게 둔다. 초기·폴링(append)·과거 구간(prepend)은 모두 `mergeAggregationRows` → `toPremiumSeries` 한 경로로 두 계열을 함께 다시 만든다(CR2). 초기·인터벌 전환 첫 응답 뒤 `setSharedTimeRange` 로 두 패널을 같은 `[from,to]` 로 맞춘다. 과거 구간을 앞에 붙이면 라이브러리가 논리 인덱스를 유지해 화면이 옛 구간으로 밀리므로 붙인 점 수만큼 두 패널 논리 범위를 함께 민다. 두 패널 가격 축 최소 폭 72px. 김프·환율 켜기/끄기 버튼은 없앤다 | D11 |
| I11 | (CR1 개정) `syncVisibleRange(a, b)`: 두 패널의 visible **logical** range 를 동기화한다. 한쪽 콜백에서 반대쪽 `setRange` 를 부르는 동안 플래그로 반대쪽 콜백을 무시하고, 늦게 오는 echo 는 방금 넣은 범위와 같으면 한 번 삼킨다. `null` 은 넘기지 않는다. 해제 함수를 반환한다. 인자는 `RangeScaleLike`(구독·해제·설정)라 가짜 객체로 단위 테스트하고, 차트는 `logicalRangeScaleOf(timeScale)` 로 넘긴다. time range 를 쓰지 않는 이유: 마지막 봉 오른쪽 빈 공간·소수 위치를 표현 못 해 실측 93px 어긋남 | D11 |
| I12 | 크로스헤어·툴팁: 각 패널 `subscribeCrosshairMove` 로 패널 안 HTML 툴팁(시각 KST `MM-DD HH:mm`, 값). 패널 하나에 계열 하나라 범례 상자 대신 패널 제목 앞 색 점 + 이름으로 계열을 밝힌다(dataviz "단일 계열은 제목이 이름"). 박스 값 툴팁·직접 라벨은 #174 | D12 |
| I13 | 차트 색은 `readChartTheme(document.documentElement)` 로 CSS 변수를 읽고, `useChartTheme` 이 `<html class>` 변화를 `MutationObserver` 로 보고 다시 읽는다. 차트는 그 값으로 `applyOptions` 만 다시 한다(재생성하지 않음) | D7·D11 |
| I14 | hex 직기입 금지는 vitest `src/lib/noHexColors.test.ts` 가 `src/**/*.{ts,tsx}`(테스트 파일 제외)를 훑어 `#rgb`·`#rrggbb`·`#rrggbbaa` 색 리터럴 0건을 단정한다. `globals.css` 는 토큰 정의 위치라 대상이 아니다 | 이슈 수용 기준 "hex 0건(grep)" 을 CI 에서 도는 테스트로 |

## 열린 결정

- **O1 헤더 "박스" 내비 항목 — 결정: A (조율 세션 승인 2026-12-02)** — `/box` 는 #174 가 만든다. 머지 순서가 #173 → #175 → #174 라 지금 넣으면 그 사이 dev 에서 404 링크다.
  - (추천) A: 지금은 넣지 않고 `NAV_ITEMS` 배열만 만든다. #174 가 한 줄 추가한다.
  - B: 지금 넣는다(#174 머지 전까지 404).

## 하지 않는 것

- 로그인·회원가입·포지션 화면 재디자인(#175), 박스 화면·박스선·음영·`/box` 경로(#174), API 변경.
- 시스템 다크 설정 추종(정본 D7 이 다크 기본으로 정함).
