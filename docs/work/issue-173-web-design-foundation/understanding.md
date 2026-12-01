# 개발자 이해문서 — feat: 웹 디자인 기반 — 다크 기본 테마·토큰·헤더·지표 타일·차트 두 패널 (#173)

- PR/MR: https://github.com/geonyeop123/premium-spread/pull/177
- 브랜치: feat/issue-173-web-design-foundation ← dev
- 작성: 2026-12-02 · 문맥: warm

## 1. TL;DR
웹(`apps/web`)이 공유하는 디자인 기반을 트레이딩 터미널형으로 바꿨다. 다크가 기본이고 헤더 토글로 라이트를 고르며, 색은 `globals.css` 토큰으로만 정의한다.
공통 부품 `StatTile`·`ThemeToggle`·숫자 표기 유틸과 얇은 패널(Card)을 만들어 #174(박스 화면)·#175(나머지 화면)가 이어서 쓴다.
대시보드 차트는 김프·환율 이중 y축을 없애고 위아래 두 패널로 나눴다. 두 패널은 visible **logical** range 와 크로스헤어를 동기화한다.

## 2. 왜
- 상위 설계 `docs/work/kimp-box-chart-ui/design.md` §4.2 D7~D12(사용자 결정 U3·U4: 다크 기본 터미널형, 전체 화면 개편)의 공통 기반이다. 테마 토큰·헤더가 모든 화면에 걸리므로 이 이슈가 `globals.css`·`Header`·공통 부품을 소유한다.
- 기존 대시보드 차트는 김프(우축)와 환율(좌축)을 한 차트에 이중 y축으로 그렸다. 서로 다른 두 척도를 한 축처럼 읽게 만들어 dataviz 규칙("One axis")에 어긋난다. 색도 hex 로 직접 적혀 있었다(`#2563eb`·`#f59e0b`).
- 테마 전환 수단이 없었고, shadcn 기본 회색 토큰만 있었다.
- 제약: API 변경 없음. 국내 관례(상승 빨강·하락 파랑)는 유지한다. CI 웹 잡은 `npm ci`·lint·vitest 만 돌린다(`next build` 는 없다).

## 3. 무엇을 바꿨나

| 영역 | 파일 | 내용 |
|---|---|---|
| 테마 | `src/lib/theme.ts`, `src/lib/useTheme.ts`, `src/components/ThemeToggle.tsx`, `src/app/layout.tsx` | 저장 키 `ps-theme`(없거나 잘못된 값 → 다크). `<html class="dark">` SSR 기본 + `<head>` 인라인 `THEME_INIT_SCRIPT` 로 첫 그림 전에 클래스를 맞춘다. `useTheme` 은 `useSyncExternalStore`(서버 스냅샷 `dark`) |
| 토큰 | `src/app/globals.css` | 라이트(`:root`)·다크(`.dark`) 각각 정의. 의미 색 `--up/--down/--entry/--exit/--status-ok|warn|crit`, 차트 `--chart-premium/-fx/-grid/-axis/-crosshair` 를 `@theme inline` 에 연결(`text-up`, `bg-status-ok`…) |
| 공통 부품 | `src/components/StatTile.tsx`, `src/lib/format.ts`, `src/components/ui/card.tsx`, `src/components/Header.tsx` | 지표 타일(라벨·값·보조값·상태 점+문구·`up/down` 어조·링크), 소수 2자리 `%`·`%p` 부호·원화 천 단위, 그림자 없는 얇은 패널, sticky 헤더 + `NAV_ITEMS` |
| 차트 공통 | `src/lib/chart/syncVisibleRange.ts`, `premiumSeries.ts`, `time.ts`, `chartTheme.ts` | 두 패널 logical range 동기화, 집계 행 합치기·두 계열 변환(환율 결손은 whitespace), KST `+9h` 보정 한곳, CSS 토큰 → 차트 옵션 |
| 대시보드 | `src/components/PremiumDisplay.tsx`, `src/components/PremiumChart.tsx`, `src/app/page.tsx` | StatTile 4개 줄(신선도 상태 점), 김프(위 280px)·환율(아래 160px) 두 패널, 크로스헤어·툴팁, 테마 전환 시 `applyOptions` |
| 검사 | `src/lib/noHexColors.test.ts` 외 vitest 6파일 | `src` 의 ts·tsx 문자열 리터럴 안 hex 색 0건 단정 등. 웹 vitest 9파일 58개 |
| 문서 | `docs/work/kimp-box-chart-ui/design.md` | 정본 D11 동기화 대상을 logical range 로 고치고 리뷰 이력에 CR1 한 줄 |

**후속 이슈가 쓰는 export**

| export | 위치 |
|---|---|
| `Theme`, `THEME_STORAGE_KEY`, `THEME_CHANGE_EVENT`, `resolveTheme`, `currentTheme`, `applyTheme`, `toggleTheme`, `THEME_INIT_SCRIPT` | `apps/web/src/lib/theme.ts` |
| `useTheme` | `apps/web/src/lib/useTheme.ts` |
| `ThemeToggle` | `apps/web/src/components/ThemeToggle.tsx` |
| `StatTile`, `StatTileProps`, `StatusKind` | `apps/web/src/components/StatTile.tsx` |
| `formatPercent`, `formatSignedPercent`, `formatSignedPercentPoint`, `formatKrw`, `formatUsd`, `toneOf`, `TONE_TEXT_CLASS`, `Tone` | `apps/web/src/lib/format.ts` |
| `syncVisibleRange`, `logicalRangeScaleOf`, `setSharedTimeRange`, `RangeScaleLike`, `VisibleRange` | `apps/web/src/lib/chart/syncVisibleRange.ts` (이슈의 `syncTimeRange` 에서 개명) |
| `toPremiumSeries`, `mergeAggregationRows`, `AggregationRow`, `PremiumSeries` | `apps/web/src/lib/chart/premiumSeries.ts` |
| `toKstChartTime`, `KST_OFFSET_SEC`, `formatChartTime` | `apps/web/src/lib/chart/time.ts` |
| `readChartTheme`, `baseChartOptions`, `ChartTheme`, `PRICE_SCALE_MIN_WIDTH` | `apps/web/src/lib/chart/chartTheme.ts` |
| `NAV_ITEMS` | `apps/web/src/components/Header.tsx` (박스 항목은 #174 가 한 줄 추가) |

## 4. 설계

데이터가 두 패널로 가는 길. 초기·폴링·과거 구간 모두 같은 경로를 지나므로 두 계열의 시각 집합이 항상 같다. logical range 동기화는 이 불변식에 기댄다.

```mermaid
flowchart TD
  A["집계 API 응답 (1m / 1h / 1d)"] --> G{"요청 당시 인터벌 = 현재 인터벌?"}
  G -- 아니오 --> X["버림 (인터벌 전환 경쟁)"]
  G -- 예 --> M["mergeAggregationRows(existing, incoming, append 또는 prepend)"]
  M --> S["toPremiumSeries(rows)"]
  S --> P["김프 계열: 모든 시각"]
  S --> F["환율 계열: 같은 시각, 결손은 whitespace 점"]
  P --> PC["김프 패널 setData"]
  F --> FC["환율 패널 setData"]
  PC <-->|"syncVisibleRange (logical range)"| FC
  PC <-->|"bindCrosshairSync (같은 논리 인덱스)"| FC
```

테마는 CSS 토큰 한곳에서 정하고 차트(canvas)만 값을 읽어 넘긴다.

```mermaid
sequenceDiagram
  participant H as head 인라인 스크립트
  participant T as ThemeToggle
  participant R as html.dark 클래스
  participant C as PremiumChart
  H->>R: 저장값 light 면 dark 제거 (첫 그림 전)
  T->>R: toggleTheme() → 클래스·localStorage 변경 + ps-theme-change 이벤트
  R-->>C: useTheme 값 변경 (useSyncExternalStore)
  C->>C: readChartTheme() 로 CSS 변수 읽기 → applyOptions (차트 재생성 없음)
```

## 5. 주요 결정과 버린 대안

| 결정 | 이유 | 버린 대안 / trade-off |
|---|---|---|
| 동기화 대상 = visible **logical** range (CR1) | 처음엔 정본대로 time range 로 구현했다. 그런데 김프 패널을 마지막 봉 오른쪽 빈 공간까지 끌면 두 패널 시각 범위는 같은데 논리 범위가 157.5~247.4 대 157~239 로 갈려 같은 시각이 913px 대 1007px(93px) 어긋났다. time range 는 빈 공간·봉 사이 소수 위치를 표현하지 못한다. 정본이 logical 을 기각한 이유(환율 결손으로 점 수가 다름)는 whitespace 점으로 사라졌다 | time range + `fixRightEdge`(소수 위치 오차가 남는다), lightweight-charts v5 pane 으로 한 차트 두 pane(동기화가 필요 없지만 이슈 수용 기준의 동기화 함수가 사라져 계약 변경이 커진다) |
| 환율 결손 시각 = whitespace 점, 합치기는 `mergeAggregationRows` 한 경로 (CR2) | logical 동기화는 "두 패널 time 배열이 같다"에 기댄다. 폴링·prepend 도 같은 경로로 두 계열을 함께 다시 만든다 | 계열별로 따로 update — 시각 집합이 갈릴 수 있다 |
| 계열 색: 김프 보라, 환율 자홍, 진입 청록, 정리 주황 | 파랑·빨강은 `--down`·`--up`(하락·상승)에 예약돼 있다. dataviz `validate_palette.js` 를 라이트 `#ffffff`·다크 `#111723` 패널에서 돌려 모두 PASS(PR 본문 첨부) | 기본 팔레트 1번 파랑(하락 색과 겹침), 진입 청록 + 정리 자홍(색각 이상 시뮬레이션에서 ΔE 0.4 로 FAIL) |
| `Card` 를 얇은 패널로 바꾼다 | 새 Panel 컴포넌트 없이 기존 화면이 그대로 따라오고 #175 는 덧칠만 한다 | 새 `Panel` 컴포넌트 — 화면마다 교체가 필요하다 |
| 테마는 시스템 설정을 보지 않고 다크 기본 | 정본 D7. 첫 그림 깜빡임은 인라인 스크립트로 막는다 | `prefers-color-scheme` 추종 |
| hex 금지 검사는 vitest 로 | CI 웹 잡이 vitest 를 돌리므로 별도 스크립트 없이 게이트가 된다. 문자열 리터럴 안만 보아 주석의 `#173` 같은 이슈 번호는 무시한다 | grep 스크립트 — CI 에 따로 걸어야 하고 주석 오탐이 있다 |
| 헤더 "박스" 항목은 넣지 않는다 (O1=A) | 머지 순서 #173 → #175 → #174 라 지금 넣으면 그 사이 404 링크 | 지금 넣기 |
| 크로스헤어 동기화는 "마지막으로 마우스가 올라간 패널" 기준 | `setCrosshairPosition`·`clearCrosshairPosition` 은 이벤트를 내지 않아 핑퐁이 없다. 마우스가 떠날 때(point 없음) 그 패널이 알려 반대쪽도 지운다. 반대 패널의 폴링 갱신 알림이 마우스 있는 패널을 지우지 않게 한다 | `sourceEvent` 있는 이벤트만 넘기기 — 마우스가 떠날 때 알림에 `sourceEvent` 가 없어 반대쪽 크로스헤어가 남았다(리뷰 Major) |

## 6. 동작 확인 방법

Node 24 가 필요하다(`apps/web/package.json` engines `^24.15.0`, vitest 5 는 Node 20 에서 worker 가 뜨지 않는다).

```bash
npm --prefix apps/web ci
npm --prefix apps/web run test      # 9 파일 58 테스트
npm --prefix apps/web run lint
npm --prefix apps/web run build     # 타입 검사 포함 (CI 에는 없음)
```

- 수용기준별 단일 명령과 RED/GREEN 증거: `docs/work/issue-173-web-design-foundation/dod.md`.
- 화면: `npm --prefix apps/web run dev` 후 `/`. 로컬 api(8080)가 없으면 `/api/v1/premiums/**` 를 목으로 가로채야 차트가 그려진다(이번 작업은 Playwright `page.route` 로 1분봉 2시간·17분마다 환율 2점 결손 데이터를 넣었다).
  - 다크 기본 → 헤더 해 모양 버튼 → 라이트, 새로고침해도 라이트 유지.
  - 김프 패널 휠 확대·끌기 → 환율 패널 눈금이 같은 x 에 움직인다. 마우스를 올리면 두 패널에 같은 시각 세로선, 패널 밖으로 빼면 둘 다 사라진다.
- 팔레트: dataviz 스킬 `scripts/validate_palette.js "#6a4ce2,#c93d78" --mode light --surface "#ffffff"` 외 3회(값은 PR 본문).

## 7. 후속·리스크·함정
- **두 패널 시각 집합 불변식**: 차트에 점을 넣는 경로를 새로 만들면 반드시 `mergeAggregationRows` → `toPremiumSeries` 를 거친다. 한 계열만 `update()` 하면 logical 동기화가 시각을 어긋나게 맞춘다.
- **lightweight-charts 5.3 타이밍**: `setData` 는 visible range 변경을 동기로 알리고, `setVisibleRange`/`setVisibleLogicalRange` 는 다음 프레임에 적용한다. `syncVisibleRange` 의 실제 되돌림 방지는 echo 맵이다. 단위 테스트의 가짜 스케일은 이 타이밍을 흉내 내지 않으므로, 동기화를 고칠 때는 브라우저에서 봉 추가·prepend·빈 공간 스크롤을 확인한다(보류한 리뷰 Minor 4).
- **`next dev` 가 `apps/web/AGENTS.md` 를 만든다**(Next 16 기능). 커밋하지 않았다. 다른 웹 작업에서도 생기니 지우거나 무시한다.
- 보류한 리뷰 지적: hex 검사의 드문 구멍(중첩 템플릿 안 템플릿, 같은 줄 JSX 본문 아포스트로피 뒤 문자열), StatTile 신선도가 응답 도착 시점에만 계산되는 것.
- x축 왼쪽 첫 눈금이 패널 끝에서 잘려 보일 수 있다(라이브러리 눈금 배치). 기능 영향 없음.
- 후속: #174 가 `NAV_ITEMS` 에 박스 항목, `--entry/--exit` 토큰과 `toKstChartTime` 으로 박스선. #175 가 로그인·포지션 화면의 `text-red-500` 류를 `text-up/down`·토큰으로 바꾼다(이번 hex 검사는 Tailwind 기본 색 클래스는 잡지 않는다).
