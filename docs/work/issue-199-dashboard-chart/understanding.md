# 개발자 이해문서 — 대시보드 차트 통합: 표시 토글·봉/선·1일봉·백필 봉 구분 (#199)

- PR: https://github.com/geonyeop123/premium-spread/pull/205
- 브랜치: feat/issue-199-dashboard-chart ← dev
- 작성: 2026-12-15 · 문맥: warm (구현 세션이 직접 작성)

## 1. TL;DR

- 박스 차트(`apps/web/src/components/BoxChart.tsx`)를 새 대시보드의 유일한 차트로 만들 준비를 했다. 토글 칩 7개(저장됨), 봉/선 전환, 1일봉, `entryPremium` prop 으로 그리는 내 진입 김프 점선을 더했다.
- 집계 `count` 로 백필 봉(분당 평균 표본 4 이하)을 가려 속 빈 봉, 옅은 배경, "백필 구간" 라벨, 툴팁 "백필"로 보인다.
- web 만 바뀌었다. API·DB·Redis 는 그대로다. 대시보드 페이지에 붙이는 일은 #202 가 한다. 지금은 `/box` 화면에서 본다.

## 2. 왜

- 화면 개편(#196)에서 대시보드와 박스 화면에 같은 차트가 두 번 나오던 것을 박스 차트 하나로 합치기로 했다. 사용자 결정 요약은 `origin/feat/web-screen-restructure:docs/work/web-screen-restructure/README.md` §대시보드 › 차트에 있다.
- 박스 차트에는 옛 대시보드 차트의 1일봉이 없었다. 최고·최저(30일) 선은 축을 넓혀 김프를 납작하게 만들어서 늘 축 계산에서 뺐는데, 이제 사용자가 직접 켜고 끈다.
- 인프라 정지 구간을 손으로 백필한 분봉은 `count=4` 이고, 실시간은 분당 20~40 이다. 백필 봉은 꼬리가 짧고 모양이 달라서 실제 시세처럼 읽히면 안 된다(#195).
- 이슈 본문의 "정해진 것"은 사용자 결정이다. 계약(design·dod)은 기본값 세 개와 함께 그대로 승인됐다. 기본값은 (a) 1일봉 첫 화면 56일, (b) `count=0` 일봉도 백필 표시, (c) 봉/선·간격은 저장하지 않음이다.
- 제약: 병렬 이슈(#197·#198·#200)와 충돌하지 않도록 `PremiumChart.tsx`, `ChartParts.tsx`, `app/**`, `boxApi.ts`, `format.ts` 등을 건드리지 않았다. `premiumSeries.ts` 는 필드 추가만 했다.

## 3. 무엇을 바꿨나

| 파일 | 변경 |
|---|---|
| `lib/chart/chartToggles.ts` (새) | 토글 키·기본값(최고/최저만 꺼짐)·localStorage 읽기/쓰기(깨진 값·차단은 기본값). `seriesVisibility(toggles, style, hasEntry)` 가 계열별 표시 여부를 한곳에서 정한다 |
| `lib/chart/premiumCandles.ts` (새) | `isBackfillBucket(count, unitMinutes)` = `count ÷ 분 수 ≤ 4`. `toPremiumCandles` 는 봉·연속 백필 구간·시각별 조회를 만든다. `paintHollowCandles` 는 속 빈 봉 색을 정한다 |
| `lib/chart/backfillPrimitive.ts` (새) | 백필 구간 배경(8%)과 "백필 구간" 라벨을 그리는 series primitive. 좌표 계산은 `backfillRects` 다 |
| `lib/chart/entryLine.ts` (새) | 내 진입 김프 점선 점. 김프 시각마다 같은 값을 둔다 |
| `lib/box/boxChartData.ts` | `BOX_INTERVALS` 를 1분·1시간·1일 순서로 바꾸고 1일(56일 창)과 `unitMinutes` 를 더했다. `floorTo` 는 KST 기준으로 바꿨다 |
| `lib/chart/boxZonesPrimitive.ts` | 진입·정리 음영이 P30·P80 토글을 따른다(`setShown`). 사각형은 봉 반 칸 왼쪽으로 맞춘다 |
| `lib/chart/boxLineOptions.ts` | 최고·최저의 고정 `autoscaleInfoProvider: () => null` 을 뺐다. 축에서 빼는 일은 토글이 한다 |
| `lib/box/boxChartStates.ts` | 범례 대신 상태 문구 `boxStatus`. 툴팁 첫 줄 "백필" |
| `lib/chart/premiumSeries.ts`·`chartTheme.ts` | `AggregationRow` 에 `open·high·low·avg·count` 를, `ChartTheme` 에 `warn` 을 더했다(필드 추가만) |
| `components/BoxChart.tsx` | 칩·봉 모양·간격 버튼, 봉 계열·진입선·백필 primitive 연결, 환율 패널 접기 |

## 4. 설계

```mermaid
flowchart LR
  rows[집계 행<br/>open·high·low·close·count] --> line[toPremiumSeries<br/>김프 선·환율]
  rows --> candles[toPremiumCandles<br/>봉 + 백필 구간]
  candles --> paint[paintHollowCandles<br/>알파 0 방향 색]
  paint --> C[(봉 계열)]
  line --> L[(김프 선 계열<br/>툴팁·동기화·primitive 기준)]
  candles --> BF[BackfillPrimitive]
  line --> EL[entryLine] --> M[(진입선 계열)]
  T[toggles + style + hasEntry] --> V[seriesVisibility] -->|visible| C & L & M & B[(박스선 5)]
  V --> Z[BoxZonesPrimitive.setShown]
  V --> BF
```

```mermaid
sequenceDiagram
  participant U as 사용자
  participant BC as BoxChart
  participant S as localStorage
  participant LW as lightweight-charts
  BC->>BC: 첫 렌더 = 기본값(SSR 과 같음)
  BC->>S: 마운트 뒤 loadToggles
  U->>BC: 칩 클릭
  BC->>S: saveToggles(실패는 삼킴)
  BC->>LW: applyOptions({visible}) — 숨긴 계열은 자동 축 범위에서도 빠짐
```

## 5. 주요 결정과 버린 대안

- **보이기 = 축 범위 포함(한 규칙).** lightweight-charts 5.3 은 자동 범위를 계산할 때 `visible:false` 계열을 건너뛴다. 소스의 autoscale 루프에서 `if (!source._internal_visible()) continue` 를 확인했다. 그래서 축 제외를 따로 구현하지 않고 visible 만 토글한다.
  - 버린 대안: `autoscaleInfoProvider` 를 토글마다 갈아 끼우기. 상태가 두 곳으로 갈린다.
- **김프 선 계열을 숨긴 채 기준으로 남긴다.** 봉/선 전환은 두 계열의 visible 만 바꾸므로 다시 조회하지 않고 보던 범위도 유지된다. 숨긴 계열도 크로스헤어 `seriesData` 에 들어오고, 붙은 primitive 도 그려진다(소스 확인). 그래서 `PremiumChart` 와 공유하는 `ChartParts.tsx`(툴팁이 Line 계열 전제)를 고치지 않았다.
  - 버린 대안: 계열을 지웠다 다시 만들기. 시간축 인덱스, primitive 부착, 동기화가 흔들린다.
- **속 빈 봉은 점별 `color` 로 만든다.** 처음에는 `'transparent'` 였다. 화면 확인 중 백필 봉이 보이는 끝일 때 가격 축 라벨이 검정 상자로 나왔다. lightweight-charts `generateContrastColors` 가 몸통 색의 알파를 버리기 때문이다. 지금은 방향 색의 알파 0(`rgba(r,g,b,0)`)이라 몸통은 비어 있고 라벨은 상승/하락 색이다.
- **환율 토글은 섹션만 접는다.** `display:none` 으로 숨기면 환율 차트 폭이 0 이 됐다 돌아오면서 logical range 가 바뀌고, 그 변화가 동기화를 타고 김프 패널로 넘어간다. 차트 상자 크기는 그대로 두고 래퍼만 높이 0·`invisible`·`aria-hidden` 으로 접는다.
- **1일봉 창 56일.** 박스 API 가 60일 넘는 구간을 거부한다(`MAX_BOX_RANGE_DAYS`). 박스 요청은 창 날짜 수 + 1일이라 59일 이하가 필요해 8주로 잡았다. 과거는 56일씩 365일까지 더 받는다.
  - 버린 대안: 박스 API 한도를 늘리기. 범위 밖이고 #198 과 겹친다.
- **`floorTo` 를 KST 기준으로.** 1일봉 시각과 박스 날 시작이 KST 자정이다. 1분·1시간은 오프셋 9시간이 단위의 배수라 결과가 같다(테스트로 고정).
- **진입선은 김프 시각마다 점을 둔다.** 처음에는 첫·끝 두 점이었다. 리뷰에서 자동 범위가 보이는 구간 안의 점만 센다는 지적이 나왔고, 가운데 구간을 볼 때 켜진 선이 축에서 빠졌다. 지금은 그리기 effect 안에서 앵커보다 먼저 갱신해 창이 밀리는 순간에도 김프 패널에 옛 시각이 남지 않는다.

## 6. 동작 확인 방법

Node 24 가 필요하다(Node 20 에서는 vitest worker 가 뜨지 않는다).

```bash
npm --prefix apps/web run lint
npm --prefix apps/web run test     # 44 files / 350 tests (dev 의 #200 포함)
npm --prefix apps/web run build
# 백필 경계값 4·5
npm --prefix apps/web run test -- src/lib/chart/premiumCandles.backfill.test.ts
```

화면 확인은 web dev 서버(포트 3211)를 띄우고 상시 api(8080)를 읽기 전용으로 써서 `/box` 를 headless Chromium 으로 캡처했다.
- 1시간봉: 12-10 00시 ~ 12-15 09시(KST)는 속 빈 봉과 회색 배경이고, 그 뒤 실시간 봉은 속이 차 있다. 툴팁에는 `백필` 줄이 있다.
- 1분봉: 12-15 09:45 KST 실시간 재개 지점에서 백필 배경이 끝난다.
- 1일봉: 11/04~05·11/21~30·12/07·12/10~14 가 속 빈 봉이다.
- 새로고침한 뒤에도 칩 선택이 유지된다.

캡처 파일은 커밋하지 않았다. 경로는 PR 본문에 적었다.

## 7. 후속·리스크·함정

- **판정 기준 4는 실시간과 간격이 좁다.** 최근 60일 실시간 시간봉 1,434개 중 14개(새벽에 표본이 적은 시간)가 분당 4 이하라 백필로 보인다. 기준은 사용자 결정이라 그대로 두었다. 자동 백필(#195)에서 백필 봉에 명시적 표식을 두면 이 추정을 대체할 수 있다.
- **박스선 계단은 봉 중심에서 꺾인다.** lightweight-charts `LineType.WithSteps` 의 한계다. 음영은 봉 경계에 맞췄지만 1일봉에서 계단선은 반 칸 어긋나 보인다.
- **마지막 봉이 백필이면 현재가 점선이 보이지 않는다.** 가격선 색이 알파 0 색을 따라가기 때문이다. 실시간이 돌고 있으면 마지막 봉은 실시간이라 평소 화면에는 나오지 않는다.
- **`entryPremium` 데이터 연결과 대시보드 배치는 #202 가 한다.** `BoxChart` 는 prop 만 받는다.
- **`AggregationRow` 의 새 필드는 선택이다.** API 가 주지 않으면 봉은 close 로 평평하게 그려지고, `count` 가 없으면 백필로 보지 않는다.
