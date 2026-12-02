# 개발자 이해문서 — feat: #174 웹 박스 화면 — 30일 박스 계단선·구역 음영·1분봉 전환·지표 타일

- PR: https://github.com/geonyeop123/premium-spread/pull/180
- 브랜치: feat/issue-174-web-box-screen ← dev
- 작성: 2026-12-02 · 문맥: warm

## 1. TL;DR

`/box` 화면을 새로 만들었습니다. 김프 추이 위에 날짜별 30일 박스(P30·P50·P80 계단선, 30일 최고·최저 점선)와 진입·정리 구역 음영을 겹치고, 아래에는 환율 패널을 둡니다. 화면에는 오늘 위치 타일과 최근 7일 박스 표도 있습니다.
데이터는 #172 박스 API를 그대로 씁니다. 계단선·결손 처리·두 패널 시간축 맞춤·문구는 모두 순수 함수로 두고 vitest로 고정했습니다.
대시보드에는 다섯째 칸 "박스 안 위치" 타일(링크 `/box`)을, 헤더에는 "박스" 메뉴를 더했습니다. API·DB·배치 변경은 없습니다.

## 2. 왜

- 박스 전략(#159 기준선, #162 위치 계산)은 알림으로만 보였습니다. 운영자가 "지금 김프가 30일 박스 어디에 있나", "최근 박스가 어떻게 움직였나"를 화면으로 보려는 것이 목표입니다(상위 설계 `docs/work/kimp-box-chart-ui/design.md` §4.3 D13~D20, parent #171).
- 제약
  - 박스 값의 정본은 저장 행(`premium_box_baseline`)입니다. 웹에서 분봉으로 다시 계산하지 않습니다. 위치(`약 P38`)와 P30·P80 까지 거리도 API(`/today`)가 계산한 값을 그대로 씁니다.
  - 차트는 #173이 만든 두 패널(김프 위·환율 아래, logical range 동기화) 규칙을 따라야 합니다.
  - `globals.css`·`Header`는 #173 소유라, 이 PR은 `NAV_ITEMS` 한 줄만 고쳤습니다. 새 색 토큰은 없습니다.

## 3. 무엇을 바꿨나

| 구분 | 파일 | 내용 |
|---|---|---|
| 화면 | `app/box/page.tsx` | 타일 줄 → 차트 → 표 |
| 차트 | `components/BoxChart.tsx` | 김프 패널(김프 + 박스선 5줄 + 음영 primitive), 환율 패널(환율 + 보이지 않는 시간축 앵커), 1시간/1분 전환, 툴팁·크로스헤어·범례·상태 |
| 계단선 변환 | `lib/chart/boxSeries.ts` | `toBoxOverlay`(박스 → 5줄 점·음영 구간), `timeAnchor`(두 패널 시간축 맞춤), `boxAt`(툴팁용 그 날 박스 찾기) |
| 음영 | `lib/chart/boxZonesPrimitive.ts` | series primitive. 구간마다 P30 아래·P80 위를 토큰 색 12%로 칠함 |
| 선 옵션 | `lib/chart/boxLineOptions.ts` | 박스선 5줄 옵션. 최고·최저는 가격 축 자동 범위에서 제외 |
| 데이터 | `lib/box/boxApi.ts`, `lib/box/boxChartData.ts`, `lib/usePolling.ts` | API 클라이언트·KST 날짜 구간, 집계+박스 동시 조회·꼬리 합치기·공백 재조회, 폴링 훅(진행 중 요청 건너뛰기·늦은 응답 버림) |
| 문구·상태 | `lib/box/boxTiles.ts`, `lib/box/boxTable.ts`, `lib/box/boxChartStates.ts` | 타일 문구, 표 행, 범례·툴팁 줄·패널 상태 선택 |
| 공통 부품 | `components/chart/ChartParts.tsx`, `components/chart/ChartPanelState.tsx` | `PremiumChart`에 있던 `bindTooltip`·`bindCrosshairSync`·`ChartTooltip`·`PanelLabel`을 옮김(툴팁에 선택 `extraRows`), 로딩·오류·빈 상태 |
| 대시보드·헤더 | `PremiumDisplay.tsx`(`trailing` prop), `DashboardBoxTile.tsx`, `app/page.tsx`, `Header.tsx` | 다섯째 칸 박스 타일, `NAV_ITEMS`에 `/box` |
| 문서 | `docs/work/issue-174-web-box-screen/*`, 정본 D15 정정, `.ai/PROJECT_STATUS.md` | 결정·계약·증거 |

## 4. 설계

```mermaid
flowchart LR
  API1["GET /premiums/aggregation/BTC<br/>(1h 30일 · 1m 24시간)"] --> L[loadBoxChart<br/>꼬리 합치기·공백 재조회]
  API2["GET /premiums/box/BTC?from&to<br/>(kstBoxDateRange)"] --> L
  L --> PS[toPremiumSeries<br/>김프·환율 점]
  PS -->|김프 시각| OV[toBoxOverlay<br/>박스선 5줄·음영 구간]
  L --> OV
  OV --> TA[timeAnchor<br/>김프 ∪ 박스선 시각]
  PS --> P1[김프 패널: 김프 + 박스선 5줄 + 음영]
  OV --> P1
  PS --> P2[환율 패널: 환율 + 보이지 않는 앵커]
  TA --> P2
  P1 <-->|syncVisibleRange<br/>logical range| P2
```

- 두 패널은 logical range(논리 인덱스)로 동기화합니다. 그러려면 두 차트의 시간축 점 집합이 같아야 합니다. 김프 패널에는 박스선 점(날짜 00:00 KST) 때문에 김프 데이터에 없는 시각이 생길 수 있습니다. 그래서 환율 패널에 그 시각을 모두 가진 보이지 않는 whitespace 계열(`timeAnchor`)을 둡니다. 김프·환율 계열 자체는 건드리지 않습니다.

```mermaid
flowchart LR
  A["11-29 00:00<br/>값 v29 (보임)"] -->|11-29 가로선 보임| M["11-30 00:00 결손<br/>값 v01, color transparent"]
  M -->|세로 이동·가로선 투명| B["12-01 00:00<br/>값 v01 (보임)"]
  B -->|12-01 가로선 보임| E["창 끝(마지막 김프 시각)<br/>값 v01"]
```

- 결손 날은 "투명 색 값 점"으로 숨깁니다(CR2). lightweight-charts는 점마다 그 점에서 시작하는 가로선을 그 점 색으로 그립니다. 그래서 결손 날 점을 투명으로 두면 그 날만 사라집니다. 값을 다음 박스 값으로 두면 세로 이동이 투명 구간 안에서 끝나므로, 다음 날 시작에 세로 토막이 생기지 않습니다.

## 5. 주요 결정과 버린 대안

| 결정 | 이유 | 버린 대안 · trade-off |
|---|---|---|
| 결손 날 = 투명 값 점(CR2) | 실측: lightweight-charts 5.3 `walkLine`은 whitespace를 뺀 값 점끼리 잇습니다. whitespace로는 선이 끊기지 않아, 박스선이 결손 띠를 가로질렀습니다(캡처 확대로 확인) | whitespace 점(정본 D15 원문, 실측으로 기각). 닫기 점 + whitespace(I2a, CR2로 폐지) |
| 두 패널 시간축 = 환율 패널의 보이지 않는 앵커 계열(CR1) | 김프·환율 계열 데이터를 바꾸지 않고 시간축 점 집합만 맞춥니다 | 두 계열을 합집합 시각의 whitespace로 채우기(`alignToTimes`). 계열 데이터가 바뀌고 이득이 없습니다 |
| `boxAt` 마지막 구간만 끝 시각 포함(`toInclusive`) | 창 끝이 박스 날 00:00과 같거나 마지막 날이 결손일 때 툴팁이 전날 박스를 내던 문제를 고칩니다 | 인덱스로 "마지막 구간"을 판정 — 0폭 구간이 빠지면 틀립니다 |
| 최고·최저 점선은 가격 축 자동 범위에서 제외 | 30일 최고·최저(예: 4.41%, −0.37%) 때문에 1분봉 축이 −1%~5%로 벌어져 김프 선이 납작해졌습니다(사람 확인 조건). 값은 표·툴팁에 남습니다 | 모두 자동 범위 포함 — 24시간 김프 변화가 안 보입니다 |
| 폴링 훅 하나(`usePolling`), 진행 중이면 다음 주기 건너뛰기 | 1분봉 10초 폴링에서 느린 응답이 새 데이터를 덮는 것을 막습니다 | 매 주기 무조건 호출 — 응답 순서가 뒤집힐 수 있습니다 |
| 꼬리만 다시 받되, 마지막 행이 꼬리 시작보다 오래되면 그 행부터 | 탭이 오래 잠들었다 깨어나도 빈 구간이 영영 비지 않게 합니다 | 매번 전체 창 재조회 — 1시간봉 30일을 60초마다 받게 됩니다 |
| 박스 구간은 매 폴링 같이 받기 | 자정 날짜 경계와 00:05 계산을 다음 조회가 따라잡습니다. 응답이 최대 31행이라 가볍습니다 | 별도 주기 — 상태 조합이 늘어납니다 |
| 1일봉은 박스 화면에서 뺌(D17) | 일봉 위 날짜별 박스는 정보가 없습니다 | — |

## 6. 동작 확인 방법

```bash
# Node 24 필요(engines ^24.15.0)
npm --prefix apps/web run test     # 23 files / 175 tests (박스 관련 AC 테스트 포함)
npm --prefix apps/web run lint
npm --prefix apps/web run build    # /box 라우트 생성 확인

# 수용기준별 단일 명령(DoD AC1~AC7·AC9)
npm --prefix apps/web run test -- src/lib/chart/boxSeries.steps.test.ts     # AC1 계단선·KST 보정
npm --prefix apps/web run test -- src/lib/chart/boxSeries.missing.test.ts   # AC2 결손 날 투명 점
npm --prefix apps/web run test -- src/lib/chart/boxSeries.align.test.ts     # AC3 두 패널 시간축
npm --prefix apps/web run test -- src/lib/chart/boxSeries.lookup.test.ts    # AC4 툴팁 박스 찾기
npm --prefix apps/web run test -- src/lib/box/boxTiles.test.ts              # AC5 타일 문구
npm --prefix apps/web run test -- src/lib/box/boxApi.test.ts                # AC6 KST 날짜 구간
npm --prefix apps/web run test -- src/lib/box/boxTable.test.ts              # AC7 표 행
npm --prefix apps/web run test -- src/lib/box/boxChartStates.test.tsx       # AC9 로딩·오류·빈 상태
```

- 화면은 로컬 api(local 프로필)와 `next dev`를 띄워 `/box`를 열면 됩니다. 박스 행이 하루뿐인 DB라면 결손 날이 많은 것이 정상입니다.
- 사람 확인(AC8)은 조율 세션이 headless Chromium 캡처로 확인했습니다. 목 API 30일 박스(가운데 결손 하루) 1시간봉, 실데이터 1시간·1분봉 다크·라이트, 대시보드를 찍었습니다. 두 패널 동기화는 pan/zoom 뒤와 폴링 뒤에 두 패널 logical range·같은 시각 x 좌표가 일치하는 것을 실측했습니다.

## 7. 후속·리스크·함정

- **whitespace는 선을 끊지 않습니다.** lightweight-charts 5.3에서 계열 안 whitespace는 시간축 점만 더합니다. 선을 끊으려면 점별 `color`(투명)를 쓰세요. #173 문서와 정본 D11의 "whitespace가 선을 끊는다"는 표현은 이 PR에서 정정했습니다(정본 리뷰 이력 #174 CR2).
- **두 패널 시간축은 같은 점 집합이어야 합니다.** 김프 패널에 새 계열을 더하면 그 점 시각을 `timeAnchor`에 반영해야 logical 동기화가 어긋나지 않습니다.
- **실데이터 1시간 집계에 빈 구간이 길면**(로컬은 11월 하순~12-01 11시), 날짜 시작점이 붙은 인덱스로 몰려 계단이 비스듬한 작은 계단처럼 보입니다. 시간축이 인덱스 기반이라 생기는 모양입니다.
- **결손 날이 창의 마지막 날이면** 박스선 가격 축 라벨(`P30 0.99%` 등)을 끕니다(`lastIsMissing`). 투명 점 값이 라벨로 나오지 않게 하려는 것입니다.
- **요청 타임아웃이 없습니다.** `apiClient`에 타임아웃이 없어 응답이 영영 안 오면 그 키의 폴링이 멈춥니다(진행 중 건너뛰기 때문). #173과 같은 범위 밖 항목입니다.
- **`next dev`가 `apps/web/AGENTS.md`를 만듭니다.** 커밋하지 마세요(`next.config`의 `agentRules: false`로 끌 수 있음 — 이 PR 범위 밖).
- 남긴 Minor: 박스 없음일 때 타일 줄이 자리표시 4칸에서 2칸으로 줄어드는 레이아웃 이동, 테스트 fixture가 AC별 파일 4개에 복사됨(`-t` 필터의 죽은 검증을 피하려고 파일을 나눈 결과).
