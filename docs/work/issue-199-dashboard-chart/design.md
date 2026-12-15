# 대시보드 차트 통합 — 표시 토글·봉/선·1일봉·백필 봉 구분 (#199)

- 상위: #196 · 결정 요약 `origin/feat/web-screen-restructure:docs/work/web-screen-restructure/README.md` §대시보드 › 차트, 시안 `mockups/dashboard.html`
- 트랙: **M** — web 단일 모듈, 새 lib 파일 3~4개 + 기존 차트 파일 다수, 300줄 초과. API·DB·인증 변경 없음.
- 범위: 박스 차트 컴포넌트(`components/BoxChart.tsx`)까지. 대시보드에 붙이는 일은 #202. 확인은 지금 `/box` 화면에서 한다.

## 이슈가 정한 것 (사용자 결정, 다시 묻지 않음)

토글 칩 7개(김프·P30·P50·P80·최고/최저 기본 꺼짐·내 진입 김프·환율)와 브라우저 저장, 꺼진 선은 세로 축 범위에서 빠짐,
봉/선 전환(기본 봉, 상승 `--up`·하락 `--down`), 간격 1분·1시간·1일, 백필 판정 `count ÷ 버킷 분 수 ≤ 4` →
속 빈 봉 + 옅은 배경 + "백필 구간" 라벨 + 툴팁 "백필", `AggregationRow` 필드 추가만, `entryPremium?: number` prop.

## 결정과 근거

### D1 토글 상태와 저장

- 키: `premium`·`entry`(P30)·`mid`(P50)·`exit`(P80)·`extreme`(최고/최저)·`mine`(내 진입 김프)·`fx`(환율). 기본값은 `extreme` 만 false.
- localStorage 키 `premium-spread.box-chart.toggles.v1` 에 `{키: boolean}` JSON 으로 둔다.
- 읽기: 값 없음·JSON 아님·객체 아님이면 기본값, 키별로 boolean 이 아니면 그 키만 기본값, 모르는 키는 버린다.
  `localStorage` 접근 자체가 던지면(사생활 모드·차단) 기본값. 쓰기 실패는 삼킨다 — 화면은 그대로 동작한다.
- SSR 첫 렌더는 기본값, 마운트 뒤 저장값을 읽는다(하이드레이션 불일치 방지).
- 순수 함수(`parseToggles`·`loadToggles(storage)`·`saveToggles(storage, …)`)로 두고 저장소를 인자로 받아 단위 테스트한다.
- 봉/선 선택과 간격은 저장하지 않는다. 이슈가 저장을 정한 대상은 토글 칩이다.

### D2 보이기 = 축 범위 포함 (한 규칙)

- 계열마다 `visible` 만 토글한다. lightweight-charts 5.3 은 가격 축 자동 범위를 계산할 때 `visible: false` 계열을 건너뛴다
  (`dist/lightweight-charts.development.mjs` 자동 범위 루프의 `if (!source._internal_visible()) continue;`).
  따라서 "꺼진 선은 축 범위에서 빠진다"를 따로 구현하지 않는다.
- 최고·최저 선의 고정 `autoscaleInfoProvider: () => null`(#174 AC8: 항상 축에서 뺌)을 없앤다. 이제 축에서 빼는 수단은 토글이고,
  켜면 시안처럼 축이 최고·최저까지 넓어진다. 기본 꺼짐이라 첫 화면은 지금과 같다.
- 진입·정리 음영은 P30·P80 토글을 따른다(시안과 같음): P30 을 끄면 진입 음영, P80 을 끄면 정리 음영이 사라진다.
- 계열별 표시 여부는 순수 함수 `seriesVisibility(toggles, style, hasEntry)` 하나가 정한다.

### D3 김프 계열 두 개 — 선은 기준 계열로 남긴다

- 김프 선(LineSeries)과 김프 봉(CandlestickSeries)을 같은 시각으로 둘 다 그린다. 봉/선 전환은 `visible` 만 바꾼다 — 다시 조회하지 않고
  보던 범위도 그대로다.
- 선 계열은 숨겨져 있어도 툴팁·크로스헤어 동기화·음영 primitive 의 기준 계열이다. 숨긴 계열도 크로스헤어 `seriesData` 에 들어오고
  붙은 primitive 도 그려진다(5.3 소스 확인). 그래서 `components/chart/ChartParts.tsx`(PremiumChart 와 공유)는 고치지 않는다.

### D4 봉 데이터

- 새 `lib/chart/premiumCandles.ts` 의 `toPremiumCandles(rows, unitMinutes)`: `toPremiumSeries` 와 같은 규칙(시각 오름차순, 같은 시각은 뒤 행,
  close 없는 행 제외)으로 `{time, open, high, low, close}` 를 만든다. open·high·low 가 없으면 close 로 채운다.
- 색: 계열 옵션 `upColor`·`borderUpColor`·`wickUpColor` = `--up`, down 쪽 = `--down`. 백필 봉만 점별 `color: 'transparent'` →
  몸통이 비고 테두리·꼬리는 계열의 상승/하락 색을 그대로 쓴다. 점별 색에 테마 색을 넣지 않아 테마 전환은 `applyOptions` 만 한다.

### D5 백필 판정

- `isBackfillBucket(count, unitMinutes)` = `count` 가 유한수이고 `count / unitMinutes ≤ 4`. 분 수: 1분 1, 1시간 60, 1일 1440(KST, 서머타임 없음).
- 근거: 시간·일 봉 `count` 는 분봉 `count` 의 합이다(`infrastructure/batch/.../PremiumCacheOperations.kt:284` `sumOf { it.count }`).
  집계 봉은 구간이 끝난 뒤 만들어지므로 진행 중인 부분 봉은 없다.
- `count` 가 없으면(null) 백필로 보지 않는다(판정 근거가 없다).
- 실측(상시 api, 1일봉): 12/07·12/10~12/14 KST 가 `count 5760`(분당 4.0, 경계값 그대로) → 백필. 11/04~05·11/21~30 KST 는 `count 0` → 규칙대로 백필로 보인다.
  실시간 날은 분당 5.2~51.4.

### D6 백필 구간 표시

- `toPremiumCandles` 가 연속한 백필 봉을 묶은 구간 `[from, to]`(봉 시각)도 낸다.
- 새 `lib/chart/backfillPrimitive.ts`: 구간마다 봉 반 칸씩 넓힌 패널 전체 높이의 옅은 배경(`--chart-crosshair` 8%)과 왼쪽 위 "백필 구간" 라벨.
  김프 토글이 켜져 있을 때만 그린다(봉·선 모두 — 출처 표시는 그리는 방식과 무관). 좌표 계산은 순수 함수 `backfillRects` 로 분리해 테스트한다.
- 툴팁: 그 시각 봉이 백필이면 추가 줄 맨 앞에 "백필".

### D7 내 진입 김프

- `BoxChart({ entryPremium }: { entryPremium?: number | null })`. 유한수일 때만 칩과 선이 있다.
- 별도 LineSeries, `LineStyle.Dashed`, 색 `--status-warn`(노랑, 결정 요약의 "▼진입(노랑)"), 축 라벨 제목 "진입".
  점은 김프 첫·끝 시각 두 개 — 시간축에 새 시각을 만들지 않아 환율 패널 앵커가 바뀌지 않는다.
- `ChartTheme` 에 `warn: '--status-warn'` 을 더한다(필드 추가만, PremiumChart 영향 없음).

### D8 환율 토글

- 환율 섹션을 DOM 에서 빼거나 `display: none` 으로 두지 않는다. 그러면 환율 차트 폭이 0 이 됐다가 돌아오며 logical range 가 바뀌고,
  동기화가 그 변화를 김프 패널로 넘겨 보던 범위가 흔들린다.
- 대신 바깥 래퍼만 높이 0·`overflow-hidden`·`invisible`·`aria-hidden` 으로 접고 차트 상자 크기는 그대로 둔다 → 크기 변화가 없어 동기화가 그대로다.

### D9 1일봉

- `BOX_INTERVALS` 순서를 1분·1시간·1일로 바꾸고(시안 순서) 1일을 더한다. 기본은 계속 1시간.
- 1일: `refreshMs 300_000`, `windowMs 56일`, `tailMs 3일`, `unitMs 1일`, `chunkMs 56일`, `historyMaxMs 365일`.
  - 56일: 박스 조회 API 가 60일 초과 구간을 거부한다(`PremiumFacade.MAX_BOX_RANGE_DAYS = 60`). 박스 요청은 창 날짜 수 + 1일이라 창은 59일 이하여야 한다. 8주로 둔다.
  - 365일: 집계 API 1일봉 한도(`MAX_RANGE["1d"] = 365일`)와 옛 대시보드 1일봉 상한과 같다.
- 봉 단위 내림 `floorTo` 를 KST 기준으로 바꾼다. 1분·1시간은 KST 오프셋(9시간)이 단위의 배수라 결과가 같고, 1일만 KST 자정으로 내려간다.
- 박스선 날 시작(`boxDayStart`)과 1일봉 시각이 모두 KST 자정이라 한 봉 = 한 박스 날로 맞는다. 오늘 1일봉은 다음 날 집계 전까지 없으므로
  박스선도 어제 봉에서 끝난다(기존 `time > end` 규칙).
- 모든 간격의 창·과거 덩어리 박스 요청이 60일 이하인지 단위 테스트로 지킨다.

### D10 타입

- `AggregationRow` 에 `open?`·`high?`·`low?`·`avg?`·`count?`(`number | null`)를 더한다. 기존 필드·함수는 그대로다.

### D11 범례 → 칩

- 기존 범례(`boxLegend`)의 견본 역할은 칩이 맡는다. 범례의 상태 문구("박스 없음"·"박스 불러올 수 없음")만 칩 줄 옆에 남긴다.
  `boxChartView` 가 `legend` 대신 `boxStatus: string | null` 을 낸다.

## 건드리지 않는 파일

이슈 본문 목록 그대로: `components/PremiumChart.tsx`, `app/**`, `Header.tsx`, `lib/box/boxApi.ts`·`boxTiles.ts`·`boxTable.ts`, `lib/format.ts`,
`components/StatTile.tsx`. `premiumSeries.ts` 는 필드 추가만. 추가로 `components/chart/ChartParts.tsx` 도 고치지 않는다(D3).
`lib/chart/chartTheme.ts` 는 필드 하나만 더한다(D7).

## 밖에 둔 것

- 대시보드 페이지 조립·`entryPremium` 데이터 연결(#202), 백필 자동화(#195), API 변경(1일봉 창을 넓히려면 박스 API 한도를 바꿔야 한다).
