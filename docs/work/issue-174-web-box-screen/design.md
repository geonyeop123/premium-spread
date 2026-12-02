# #174 웹 박스 화면 — 구현 결정

- 설계 정본: `docs/work/kimp-box-chart-ui/design.md` §4.3 D13~D20 (재논의하지 않는다). 이 문서는 정본을 코드로 옮길 때 정해야 하는 구현 결정만 적는다.
- 트랙: M (웹 단일 모듈, 신규 화면·부품 다수, API 변경 없음)
- 선행: #172 박스 API(`GET /api/v1/premiums/box/{symbol}?from&to`, `/box/{symbol}/today`, 응답 정본 `PremiumResponse.BoxRange`·`BoxToday`), #173 디자인 기반(공개 export 표는 PR #177 본문).

## 현행 실측 (2026-12-02, 로컬)

| # | 사실 | 근거 |
|---|---|---|
| F1 | 박스 API 숫자는 JSON number 다(BigDecimal 기본 직렬화). percentile 은 0~1 소수(`0.300`) | `PremiumControllerTest.kt:93`, 로컬 `premium_box_baseline` |
| F2 | 로컬 DB 박스 행은 `2026-12-02` 1건뿐이다. 30일 보기에서는 29일이 결손이다 — 결손 처리(D15)가 실제 화면의 대부분을 정한다 | 로컬 MySQL |
| F3 | lightweight-charts 시간축은 한 차트 안 모든 계열 시각의 합집합이다. 김프 패널에 박스선 점을 더하면 그 시각이 환율 패널에 없을 때 논리 인덱스가 어긋난다 | lightweight-charts 5.3 동작, #173 CR1 |
| F4 | `PremiumChart` 의 크로스헤어 동기화·툴팁 틀·패널 라벨은 파일 안 비공개 함수다 | `components/PremiumChart.tsx` |

## 구현 결정

| # | 결정 | 근거 |
|---|---|---|
| I1 | 박스 API 클라이언트 `lib/box/boxApi.ts`: 응답 타입(`Box`·`BoxLevel`·`BoxRange`·`BoxToday`·`BoxPosition`), `fetchBoxRange(symbol, from, to)`, `fetchTodayBox(symbol)`. 요청 날짜 구간은 `kstBoxDateRange(start: Date, end: Date)` 가 정한다 — `from` = start 의 KST 날짜, `to` = end 의 KST 날짜 + 1일(반열림 `[from,to)`, D1). 30일 보기는 31일, 1분봉 24시간은 2일(D17 "걸치는 box_date 2개") | D1·D17, F1 |
| I2 | 계단선 변환 `lib/chart/boxSeries.ts` `toBoxOverlay(range, window)`: 날짜 d 의 시작 시각 = `toKstChartTime(\`${d}T00:00:00+09:00\`)`(D19, 김프 점과 같은 보정). 박스 날짜·결손 날짜를 날짜순으로 보고, 창 시작보다 이른 날은 마지막 하나만 창 시작 시각으로 당겨 남기고, 창 끝보다 늦은 날은 버린다. 박스 날은 P30·P50·P80·최고·최저 다섯 줄에 값 점, 결손 날 점의 모양은 **I2a(CR2 투명 값 점)** 를 따른다. 마지막 날이 박스면 창 끝 시각에 같은 값 점을 하나 더 둬 계단이 현재까지 이어진다. 구역 음영용 구간(`segments`: 시작·끝 시각과 박스)은 박스 날만 만든다 | D15·D16·D19 |
| I3 | (CR1 개정) 두 패널 시각 맞춤: `timeAnchor(premiumTimes, overlay)` 가 김프 점 ∪ 박스선 점 시각을 전부 whitespace 점으로 낸다. 환율 패널에 이 점만 가진 보이지 않는 계열을 하나 더 둬 **두 패널 시간축 점 집합을 같게** 둔다(F3). 김프·환율 계열에는 whitespace 를 끼우지 않는다(CR2 실측: 계열 안 whitespace 는 선을 끊지는 않지만 계열 데이터를 바꾸지 않는 편이 단순하고, 앵커 계열 하나로 시간축 점 집합만 맞추면 된다) | D11, #173 CR1, 조율 지시 "결손 시각 whitespace" |
| I2a | (CR2 개정 — 닫기 점 폐지) 결손 날 00:00 KST 점은 다섯 줄 모두 `color: 'transparent'` 값 점, 값은 다음 박스 날 값(없으면 앞 박스 날 값, 둘 다 없으면 whitespace). lightweight-charts 는 점마다 "그 점에서 시작하는 가로선" 색을 그 점의 `color` 로 그리므로 결손 구간만 투명해지고, 앞 박스 날 가로선은 결손 날 00:00 까지 그대로 그려진다. 세로 이동은 투명 구간 안에서 끝나 다음 날 시작에 세로 토막이 없다. 결손 날이 창의 마지막 날이면 overlay `lastIsMissing: true` → 차트가 박스선 가격 축 라벨(`lastValueVisible`)을 끈다. 박스선은 `crosshairMarkerVisible: false` | D15(CR2 정정) |
| I4 | 툴팁: 시각(KST)·김프·그 시각이 속한 날의 P30·P50·P80. `boxAt(segments, time)` 가 구간을 찾고, 결손 날·구간 밖이면 "박스 없음" 한 줄 | D12 |
| I5 | 구역 음영 `lib/chart/boxZonesPrimitive.ts`: 김프 계열에 붙이는 series primitive(zOrder `bottom`). 구간마다 P30 아래(y(P30)~패널 아래)를 `--entry`, P80 위(패널 위~y(P80))를 `--exit` 색 12% 불투명으로 칠한다. x 는 `timeToCoordinate`(구간 경계 시각은 I2 점이라 항상 시간축에 있다). 결손 날은 구간이 없어 그리지 않는다. 성능·호환 문제가 나면 정본 §9 대로 음영을 빼고 PR 에 적는다 | D16 |
| I6 | 선 모양: 김프 2px(`--chart-premium`), P30 `--entry`·P80 `--exit`·P50 `--chart-axis` 1px 실선 `WithSteps`, 30일 최고·최저 `--chart-crosshair` 1px 점선 `WithSteps`. 박스선은 `title`(`P30` 등)+마지막 값 축 라벨로 선 끝 직접 라벨(`P30 0.99%`), 크로스헤어 마커·가격선 끔. 새 색 토큰을 만들지 않는다(globals.css 는 #173 소유, 진입·정리·김프 3색은 #173 이 이미 검증) | D11·D12 |
| I7 | 범례: 패널 위 HTML 줄 — 김프·P30·P50·P80·최고/최저 견본. 박스 0건이면 김프 견본과 "박스 없음" 문구만(D20). 박스 조회 실패면 "박스 불러올 수 없음" | D12·D20 |
| I8 | `components/BoxChart.tsx`: 봉 간격 버튼 `1시간`(기본, 최근 30일 한 번 조회, 60초마다 최근 3시간 append)·`1분`(최근 24시간, 10초마다 최근 10분 append). 1일봉 없음(D17). 매 조회마다 집계와 박스 구간을 함께 받는다(박스는 하루 한 번 바뀌어 날짜 경계·00:05 계산을 다음 조회가 따라잡는다). 합치기는 #173 `mergeAggregationRows`, 인터벌 전환 전 요청의 늦은 응답은 버린다. 김프(박스선·음영)·환율 두 패널, `syncVisibleRange`+크로스헤어 동기화, 첫 데이터 뒤 `setSharedTimeRange`. 첫 로드 전 고정 높이 스켈레톤, 집계 실패 시 패널 안 오류 문구 + 다음 폴링 재시도(D20). 과거 구간 무한 스크롤은 두지 않는다(30일·24시간 한 번 조회로 충분) | D15·D17·D20 |
| I9 | `PremiumChart` 의 `bindTooltip`·`bindCrosshairSync`·`ChartTooltip`·`PanelLabel` 을 `components/chart/ChartParts.tsx` 로 옮겨 두 차트가 같이 쓴다. 동작은 바꾸지 않는다. `bindTooltip` 은 선택 인자 `extraRows`(시각 → 추가 줄)를, `ChartTooltip` 은 선택 prop `extraRows`(세 번째 칸)를 얻었다 — 박스 차트 툴팁의 P30·P50·P80 줄용이고 대시보드는 쓰지 않아 동작이 같다 | F4, 중복 금지 |
| I10 | 지표 타일 문구 `lib/box/boxTiles.ts`(순수 함수 → `StatTile` props): 현재 김프(`+1.23%`, 실시간/지연/시세 없음) · 박스 안 위치(`약 P38` / `30일 최고 위` / `30일 최저 아래`) · P30 까지 · P80 까지(`formatSignedPercentPoint`). 박스 없음이면 뒤 세 타일을 "오늘 박스 없음"(보조 `00:05 계산`) 한 타일로 대체. 박스는 있으나 position 이 null 이면(시세 없음·지연, D2) 세 타일 값 `—`, 보조 문구로 사유. 대시보드 타일 `dashboardBoxTile` 은 같은 위치 문구를 한 타일로, 링크 `/box` | D13·D14, D2 |
| I11 | "오늘 박스" 표 `lib/box/boxTable.ts` `toBoxTableRows(range, today, 7)`: 오늘부터 6일 전까지 7행 날짜 내림차순, 결손 날은 "박스 없음" 행. 열: 날짜·P30·P50·P80·최고·최저·표본(`42,684 / 43,200`)·입력 구간(`MM-DD HH:mm ~ MM-DD HH:mm`, KST)·계산 시각(KST). 오늘 행 강조. 표는 자기 7일 구간을 따로 조회한다(5분 주기) | D18 |
| I12 | 화면 `app/box/page.tsx`: 타일 줄(5초 폴링 `/today`) → 차트 → 표. 대시보드 `/` 는 `PremiumDisplay` 에 선택 prop `trailing` 을 더해 5번째 칸에 박스 위치 타일(`lg:grid-cols-5`) | D13 |
| I13 | 헤더 `NAV_ITEMS` 에 `{ href: '/box', label: '박스' }` 한 줄을 대시보드와 포지션 사이에 더한다(#173 O1=A). `globals.css` 는 바꾸지 않는다 | D10·D13 |

| I14 | 로딩·오류·빈 상태(D20, 조율 세션 승인 조건): `boxLegend(boxCount, boxError)` 순수 함수가 범례 항목을 정한다(0건 → 김프 + `박스 없음`, 실패 → `박스 불러올 수 없음`). 폴링은 훅 `usePolling(fetcher, intervalMs, key)` 하나로 — 즉시 1회 + 주기 호출, 실패하면 `error: true` 로 두고 다음 주기에 다시 부른다, 성공하면 `error: false`. 차트 패널 상태는 `ChartPanelState`(로딩: 지정 높이 스켈레톤, 오류: 패널 안 문구 `불러올 수 없음 — 다음 갱신 때 다시 시도합니다`) | D20 |

## 열린 결정

없음. (계약 승인 2026-12-02 조율 세션: D20 기준 AC9 추가, AC8 캡처를 목 API·실데이터 두 벌로 분리)

## 하지 않는 것

- API·DB 변경, 1일봉 박스 보기(D17), 박스 화면 과거 구간 무한 스크롤, 새 색 토큰, 로그인·포지션 화면(#175).
