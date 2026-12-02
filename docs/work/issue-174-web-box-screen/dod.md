---
feature: 웹 박스 화면 — 30일 박스 계단선·구역 음영·1분봉 전환·지표 타일 (C)
slug: issue-174-web-box-screen
status: FROZEN
frozen_at: 2026-12-02 (승인: 조율 세션 위임 회신 — D20 AC9 추가·AC8 캡처 두 벌 분리 조건부 승인 반영)
verdict_commit: 8f59263
source: https://github.com/geonyeop123/premium-spread/issues/174 · 상위 설계 docs/work/kimp-box-chart-ui/design.md D13~D20 · 이 디렉터리 design.md I1~I13
---

## 범위

**포함**

- `apps/web/src/app/box/page.tsx`(새 경로 `/box`), `components/BoxChart.tsx`, 박스 타일·표 컴포넌트
- `lib/box/boxApi.ts`(박스 API 클라이언트·요청 날짜 구간), `lib/box/boxTiles.ts`, `lib/box/boxTable.ts`
- `lib/chart/boxSeries.ts`(계단선·결손 whitespace·두 패널 시각 맞춤·툴팁 조회), `lib/chart/boxZonesPrimitive.ts`(구역 음영)
- `components/chart/ChartParts.tsx`(PremiumChart 에서 옮긴 공통 부품), `PremiumChart.tsx`(import 만 바뀜)
- 대시보드 박스 위치 타일(`PremiumDisplay` `trailing` prop, `app/page.tsx`), 헤더 `NAV_ITEMS` 한 줄

**제외**

- API·DB 변경, 1일봉 박스 보기, 과거 구간 무한 스크롤, `globals.css` 토큰 변경, 로그인·포지션 화면(#175)

## 기존 gate 조사

| 찾아본 것 | 있었나 | 쓸 수 있나 |
|---|---|---|
| architecture test | 있음 — root `architectureTest`(Kotlin 모듈만) | 아니오 — 웹은 대상 밖 |
| lint 규칙 | 있음 — `apps/web/eslint.config.mjs`, `npm run lint` | 회귀로 사용 |
| custom gradle/npm task | 있음 — `npm run test`(vitest jsdom), `npm run build`(타입 검사 포함) | test 는 신규 테스트 실행 수단, build 는 회귀 |
| CI job | 있음 — `.github/workflows/quality-gate.yml` 웹 잡: `npm ci`·lint·test·audit | 예 — 신규 vitest 가 CI 에서 돈다 |
| 기존 테스트 | 있음 — #173 `noHexColors.test.ts`(hex 직기입 0건), `premiumSeries`·`syncVisibleRange`·`format`·`StatTile`·`theme` 테스트, `TrackingNotices`·`useTrackings` | 회귀. hex 금지는 새 파일에도 자동 적용 |
| 팔레트 검증 | #173 PR 본문에 김프·진입·정리 3색 `--pairs all` 두 모드 PASS 기록 | 새 계열 색을 만들지 않아 재검증 불필요 |

## 수용기준

| # | 수용기준 (관찰 가능) | 근거 | 출처 | 티어 | 검증 수단 | 검증 명령 | 통과 조건 |
|---|---|---|---|---|---|---|---|
| AC1 | `toBoxOverlay` 에 박스 2일(`2026-11-30`·`2026-12-01`)과 창 `[2026-11-30 06:00 KST, 2026-12-01 12:00 KST]` 를 넣으면 P30 줄 점이 `[창 시작(11-30 값), 12-01 00:00 KST(12-01 값), 창 끝(12-01 값)]` 이고, `12-01 00:00 KST` 점의 `time` 은 `observedAt: '2026-11-30T15:00:00Z'` 집계 행을 `toPremiumSeries` 에 넣은 김프 점의 `time` 과 같다(= epoch 초 + 32400). P50·P80·최고·최저 줄도 같은 시각에 각 값이다. 창 끝보다 늦은 날은 점이 없다 | D15·D19, 이슈 수용 기준 1 | `요구` | T1 | `신규테스트` `src/lib/chart/boxSeries.steps.test.ts` | `npm --prefix apps/web run test -- src/lib/chart/boxSeries.steps.test.ts` | exit 0 |
| AC2 | (CR2 개정) 박스 `11-29`·`11-30`·`12-01` 중 `11-30` 을 결손(`missingDates`)으로 바꾼 입력이면 다섯 줄 모두 `11-30 00:00 KST` 점이 `color: 'transparent'` 값 점이고 값은 다음 박스 날(`12-01`) 값이며, 결손 없는 입력의 P30 줄과 결과가 다르다. 음영 구간(`segments`)에 `11-30` 이 없다. 앞 박스 날(`11-29`) 시작 점과 결손 날 점 사이에 다른 점이 없다(1시간봉·1분봉 두 입력). 결손 날이 창의 마지막 날이면 투명 점 값은 앞 박스 날 값이고 overlay 가 `lastIsMissing: true` 를 낸다(차트는 이때 박스선 가격 축 라벨을 끈다) | D15·D16, 이슈 수용 기준 2, CR2(조율 세션 승인 조건 1) | `요구` | T1 | `신규테스트` `src/lib/chart/boxSeries.missing.test.ts` | `npm --prefix apps/web run test -- src/lib/chart/boxSeries.missing.test.ts` | exit 0 |
| AC3 | (CR1 개정) 박스 경계 시각이 김프 점에 없는 입력(김프 데이터가 그 자정에 빠짐, 환율 한 행 `fxRate: null`)에서 `timeAnchor` 결과는 김프 점 시각과 박스선 점 시각을 모두 포함하고(오름차순·중복 없음) 모든 점이 whitespace 다. 같은 입력에서 김프 계열의 whitespace 는 0개, 환율 계열의 whitespace 는 `fxRate: null` 행 1개뿐이다. 김프 패널 전체 계열(김프 + 박스선 다섯 줄) 시각 합집합과 환율 패널(환율 + `timeAnchor`) 시각 합집합이 같다 | D11(#173 CR1), design I3 — 두 패널 logical 동기화 전제, 조율 세션 CR1 조건 | `상위` | T1 | `신규테스트` `src/lib/chart/boxSeries.align.test.ts` | `npm --prefix apps/web run test -- src/lib/chart/boxSeries.align.test.ts` | exit 0 |
| AC4 | `boxAt(segments, time)` 은 박스 날 안의 시각이면 그 날 박스(P30·P50·P80)를, 결손 날·첫 구간 이전 시각이면 `null` 을 낸다. (CR2 조건) 결손 날 선에 투명 값 점이 있어도 결손 날 00:00 과 그 날 안의 시각은 `null` 이다 | D12 툴팁 "해당 날짜 P30·P50·P80", CR2(조율 세션 승인 조건 2) | `상위` | T1 | `신규테스트` `src/lib/chart/boxSeries.lookup.test.ts` | `npm --prefix apps/web run test -- src/lib/chart/boxSeries.lookup.test.ts` | exit 0 |
| AC5 | `boxTodayTiles` 가 position `WITHIN 38` → 위치 값 `약 P38`, `ABOVE_HIGH` → `30일 최고 위`, `BELOW_LOW` → `30일 최저 아래`, 거리 `0.25`·`-0.4` → `+0.25%p`·`-0.40%p` 를 낸다. box null 이면 타일 2개(현재 김프 + 값 `오늘 박스 없음`·보조 `00:05 계산`). current null 이면 현재 김프 값 `—`·상태 `시세 없음`, 위치 값 `—`. current.fresh=false 이면 현재 김프 상태 `지연`, 위치 값 `—`. `dashboardBoxTile` 은 같은 위치 문구와 `href: '/box'` 를 낸다 | D13·D14·D2, 이슈 수용 기준 3 | `요구` | T1 | `신규테스트` `src/lib/box/boxTiles.test.ts` | `npm --prefix apps/web run test -- src/lib/box/boxTiles.test.ts` | exit 0 |
| AC6 | `kstBoxDateRange` 가 `[2026-12-01T01:00Z, 2026-12-02T01:00Z]`(24시간, KST 10:00~10:00) → `{from:'2026-12-01', to:'2026-12-03'}`, `[2026-11-30T16:00Z, 2026-12-01T16:00Z]`(KST 자정 넘김) → `{from:'2026-12-01', to:'2026-12-03'}`, 30일 창 → 31일 구간을 낸다. 시스템 시간대를 UTC 로 두어도 같다 | D1 `[from,to)`·D17 "걸치는 box_date 2개" | `상위` | T1 | `신규테스트` `src/lib/box/boxApi.test.ts` | `npm --prefix apps/web run test -- src/lib/box/boxApi.test.ts` | exit 0 |
| AC7 | `toBoxTableRows(range, '2026-12-02', 7)` 가 `12-02`부터 `11-26`까지 7행을 날짜 내림차순으로 내고, 결손 날 행은 `missing: true`, 박스 행의 표본은 `42,684 / 43,200`, 입력 구간은 `11-02 00:00 ~ 12-02 00:00`(KST), 계산 시각은 `12-02 01:17:30`(KST) 이다 | D18 | `상위` | T1 | `신규테스트` `src/lib/box/boxTable.test.ts` | `npm --prefix apps/web run test -- src/lib/box/boxTable.test.ts` | exit 0 |
| AC8 | 캡처 두 벌. **(a) 목 API**(30일 박스, 가운데 하루 결손 포함) `/box` 1시간봉 다크·라이트 PNG 에서 여러 날 P30·P50·P80 계단선·최고·최저 점선·직접 라벨·진입/정리 음영이 보이고, 결손 날에 선과 음영이 끊기며, 범례(김프·P30·P50·P80·최고/최저)가 보인다. (CR2 조건 3) 결손 날 위에 크로스헤어를 둔 확대 캡처에서 그 날 박스선·박스선 마커가 없고 툴팁에 박스 값 대신 `박스 없음` 이 보인다. **(b) 로컬 api 실데이터** `/box` 1분봉·1시간봉 다크·라이트 PNG 에서 지표 타일 줄·김프/환율 두 패널·범례·오늘 박스 표가 보이고(박스가 12-02 하루뿐이라 결손이 많은 것이 정상), 김프 패널을 pan/zoom 한 뒤 두 패널의 같은 시각이 같은 x 에 있다. 대시보드 `/` 캡처에 박스 위치 타일과 헤더 내비 `박스` 가 보이고 두 패널 차트가 부품 이동(I9) 전과 같다(R4) | 이슈 수용 기준 4 "화면 캡처와 pan/zoom 시 두 패널 동기화 확인(사람 확인)", D12 범례, 조율 세션 승인 회신 | `요구` | T4 | 사람 육안(조율 세션) | headless Chromium 캡처 PNG(경로는 확인 요청에) | 조율 세션 확인 회신 |
| AC9 | 로딩·오류·빈 상태(D20): 박스 0건(`boxes: []`) 입력이면 `toBoxOverlay` 가 다섯 줄 모두 빈 배열·음영 구간 0개를 내고 `boxLegend` 가 김프 견본과 `박스 없음` 문구를 낸다(박스 조회 실패면 `박스 불러올 수 없음`). 폴링 훅 `usePolling` 은 조회가 실패하면 `error: true` 를 내고 다음 주기(가짜 타이머)에 다시 호출하며, 성공하면 `error: false` 와 데이터를 낸다. `ChartPanelState` 는 로딩 중 지정 높이(`style.height` 280px)의 스켈레톤을, 오류면 패널 안 문구 `불러올 수 없음 — 다음 갱신 때 다시 시도합니다` 를 렌더한다 | D20, 조율 세션 승인 회신 | `상위` | T1 | `신규테스트` `src/lib/box/boxChartStates.test.tsx` | `npm --prefix apps/web run test -- src/lib/box/boxChartStates.test.tsx` | exit 0 |

**기준 개수**: 9개

**분할하지 않는 이유**: 9개 중 AC1~AC4 는 한 변환 모듈(`boxSeries.ts`)을 vitest `-t` 필터의 죽은 검증을 피하려고 파일 단위로 나눈 것이고, AC9 는 조율 세션이 승인 조건으로 더한 D20 기준이다. 화면 하나(`/box`)의 부품이라 이슈를 나누면 같은 컴포넌트를 두 PR 이 고친다.

**티어 강등 사유**

- AC8 → T4: 이슈가 사람 확인을 요구한다. jsdom 은 canvas 를 그리지 않아 계단선·음영·동기화를 자동 단정할 수 없다(정본 §7). 동기화 함수 자체는 #173 `syncVisibleRange.test.ts` 가 T1 으로 지키고, 이 이슈는 그 전제(두 패널 time 배열 동일)를 AC3 로 T1 단정한다.

## 검사 산출물

해당 없음(신규스크립트 없음).

## 회귀 방어선

| # | 지켜야 할 동작 | 검증 명령 |
|---|---|---|
| R1 | 기존·신규 vitest 전부 통과(이슈 수용 기준 5, hex 직기입 0건 `noHexColors` 포함) | `npm --prefix apps/web run test` |
| R2 | lint 통과(이슈 수용 기준 5) | `npm --prefix apps/web run lint` |
| R3 | 타입 검사·프로덕션 빌드 통과 | `npm --prefix apps/web run build` |
| R4 | 대시보드 두 패널 차트가 부품 이동(I9) 뒤에도 같게 그려진다 | AC8 대시보드 캡처 |

## 증거 로그

> 구현 중 append only. 지우거나 고쳐 쓰지 말 것.

### 작성 시점 실행 (Gate 1)

```
[기준선] 2026-12-02 e285a04 (Node 24.23.0)
$ npm --prefix apps/web run test -- src/lib/chart/boxSeries.steps.test.ts
No test files found → exit 1   (AC1~AC7 신규 테스트 파일 모두 같은 상태 — 아직 없음)
$ npm --prefix apps/web run test -- src/lib/chart/premiumSeries.test.ts -t 없는이름
Tests 6 skipped → exit 0
→ vitest `-t` 이름 필터는 이름이 틀리면 전부 skip 되고 exit 0 이라 죽은 검증이 된다.
  그래서 AC1~AC4 는 한 파일의 describe 필터 대신 파일 하나씩으로 나눴다.
```

### AC5 · AC6 · AC7

```
[RED] 2026-12-02 5692e37 전 (stub 이 빈 값 반환, Node 24.23.0)
$ npm --prefix apps/web run test -- src/lib/box/boxApi.test.ts      → exit 1, Tests 7 failed (7)
  AssertionError: expected { from: '', to: '' } to deeply equal { Object (from, to) }
$ npm --prefix apps/web run test -- src/lib/box/boxTiles.test.ts    → exit 1, Tests 8 failed (8)
  AssertionError: expected '' to be '약 P38'
$ npm --prefix apps/web run test -- src/lib/box/boxTable.test.ts    → exit 1, Tests 4 failed (4)
  AssertionError: expected [] to deeply equal [ '2026-12-02', '2026-12-01', …(5) ]
[RED] 2026-12-02 f0dbf2e 전 (리뷰 수정: 레벨 percentile 0~1)
$ npm --prefix apps/web run test -- src/lib/box/boxTiles.test.ts    → AssertionError: expected 'P0.3 까지' to be 'P30 까지'
```

### AC1 · AC2 · AC3 · AC4

```
[RED] 2026-12-02 d3a986a 전 (stub: 빈 lines/segments, 빈 anchor, boxAt=null)
$ npm --prefix apps/web run test -- src/lib/chart/boxSeries.steps.test.ts   → exit 1, Tests 7 failed | 4 passed (11)
  AssertionError: expected [] to deeply equal [ [ 1796018400, 1 ], …(2) ]
$ npm --prefix apps/web run test -- src/lib/chart/boxSeries.missing.test.ts → exit 1, Tests 9 failed (9)
  AssertionError: expected undefined to deeply equal { time: 1795996800 }
$ npm --prefix apps/web run test -- src/lib/chart/boxSeries.align.test.ts   → exit 1, Tests 3 failed | 2 passed (5)
  AssertionError: expected [] to include 1795996800
$ npm --prefix apps/web run test -- src/lib/chart/boxSeries.lookup.test.ts  → exit 1, Tests 2 failed | 3 passed (5)
  AssertionError: expected undefined to be '2026-11-29'
[RED] 2026-12-02 cf4d0b4 전 (리뷰 수정: 창 끝 경계)
$ npm --prefix apps/web run test -- src/lib/chart/boxSeries.lookup.test.ts  → exit 1, Tests 2 failed | 5 passed (7)
  (a) 마지막 날 결손 → expected { boxDate: '2026-11-29', … } to be null
  (b) 창 끝 = 11-30 00:00 KST → expected '2026-11-29' to be '2026-11-30'
```

### AC9

```
[RED] 2026-12-02 4b0101d 전 (stub)
$ npm --prefix apps/web run test -- src/lib/box/boxChartStates.test.tsx → exit 1, Tests 9 failed | 1 passed (10)
  boxLegend: expected [] to deeply equal …; usePolling: expected "vi.fn()" to be called 1 times, but got 0 times;
  ChartPanelState: Unable to find an element by: [data-testid="chart-panel-skeleton"]
(4aaf1dc 진행 중 요청 건너뛰기 테스트는 가드와 함께 작성 — 재리뷰가 가드 없이는 3회 호출로 실패함을 코드로 확인)
```

### CR2 (AC2·AC4 개정분)

```
[RED] 2026-12-02 c6bf89e 전 (개정 테스트를 이전 코드에)
$ npm --prefix apps/web run test -- src/lib/chart/boxSeries.missing.test.ts → exit 1, Tests 10 failed | 2 passed (12)
$ npm --prefix apps/web run test -- src/lib/chart/boxSeries.lookup.test.ts  → exit 1, Tests 1 failed | 7 passed (8)
  (투명 점이 있어도 결손 날 → null 케이스)
```

### GREEN — AC1~AC7·AC9, R1~R3

```
[GREEN] 2026-12-02 4df74a1 (Node 24.23.0, 컨트롤러가 직접 실행)
$ npm --prefix apps/web run test -- src/lib/chart/boxSeries.steps.test.ts   → exit 0, Tests 11 passed (11)   AC1
$ npm --prefix apps/web run test -- src/lib/chart/boxSeries.missing.test.ts → exit 0, Tests 12 passed (12)   AC2
$ npm --prefix apps/web run test -- src/lib/chart/boxSeries.align.test.ts   → exit 0, Tests 5 passed (5)     AC3
$ npm --prefix apps/web run test -- src/lib/chart/boxSeries.lookup.test.ts  → exit 0, Tests 8 passed (8)     AC4
$ npm --prefix apps/web run test -- src/lib/box/boxTiles.test.ts            → exit 0, Tests 14 passed (14)   AC5
$ npm --prefix apps/web run test -- src/lib/box/boxApi.test.ts              → exit 0, Tests 7 passed (7)     AC6
$ npm --prefix apps/web run test -- src/lib/box/boxTable.test.ts            → exit 0, Tests 4 passed (4)     AC7
$ npm --prefix apps/web run test -- src/lib/box/boxChartStates.test.tsx     → exit 0, Tests 20 passed (20)   AC9
$ npm --prefix apps/web run test   → exit 0, Test Files 22 passed (22), Tests 172 passed (172)              R1
$ npm --prefix apps/web run lint   → exit 0                                                                  R2
$ npm --prefix apps/web run build  → exit 0, ✓ Compiled successfully, ○ /box                                 R3
```

### AC8 (T4 — 캡처 제출, 판정은 조율 세션)

```
[T4 제출] 2026-12-02 4df74a1
캡처: /home/yeop/.claude/jobs/ac06c528/tmp/shots/ (PNG 14장, 저장소에 커밋하지 않음)
 (a) a-mock-1h-{dark,light}.png, a-mock-1h-{dark,light}-missing-crosshair.png, a-mock-1h-{dark,light}-box-tooltip.png
 (b) b-real-1h-{dark,light}.png, b-real-1m-{dark,light}.png, b-real-1m-dark-panzoom.png, b-real-1h-dark-panzoom.png
 R4  dashboard-{dark,light}.png
pan/zoom 동기화 실측(임시 측정 훅 window.__boxCharts, 커밋 안 함):
 1m pan/zoom 뒤 logical 484.342→1563.733 두 패널 동일, 같은 시각 x 893.586 / 893.586
 1m 10초 폴링 뒤 동일 유지 / 1h pan/zoom 뒤 logical 127.317→410.314 동일, x 892.270 / 892.270
```

## 사람 확인 (T4)

> 판정 주체는 사람뿐이다. AI가 이 표를 채우지 않는다.

| # | 확인 사항 | 확인자 | 날짜 | 앵커 |
|---|---|---|---|---|
| AC8 (a) 목 API 1시간봉 | 조율 세션(사용자 위임) | 2026-12-02 | cross-session 회신 "[#174 AC8 확인] 통과 — 단 1건 고친 뒤 진행하세요" (확인 항목: 여러 날 계단선·결손 날 11-17 선·음영 끊김과 크로스헤어 '박스 없음', 박스 날 툴팁, 직접 라벨, 범례) · PR 본문 "캡처: 조율 세션 확인 완료" |
| AC8 (b) 실데이터·대시보드·동기화 | 조율 세션(사용자 위임) | 2026-12-02 | 같은 회신(확인 항목: 오늘 박스 표, 두 패널 pan/zoom·폴링 뒤 x 일치 실측, 대시보드 타일·내비 '박스', 다크·라이트 대비). 조건 "30일 최고·최저 점선을 가격 축 자동 범위에서 제외" → 커밋 8f59263 반영, 재캡처 /home/yeop/.claude/jobs/ac06c528/tmp/shots-final/b-real-1m-dark.png(축 약 0.8%~2.2%) |

## 변경 요청

| 대상 | 변경 전 | 변경 후 | 사유 | 승인 |
|---|---|---|---|---|
| CR1 AC3 · design I3 | `alignToTimes` 로 김프·환율 **계열 자체**를 합집합 시각의 whitespace 로 채워 두 계열 time 배열을 같게 둔다 | `timeAnchor(premiumTimes, overlay)` 가 김프 점 ∪ 박스선 점 시각(오름차순·중복 없음)을 **전부 whitespace 점**으로 낸다. 박스 경계 시각이 김프 점에 없는 입력에서 이 집합은 박스선 점 시각을 모두 포함하고 김프 점 시각도 모두 포함한다. 환율 패널은 이 점을 가진 보이지 않는 계열을 하나 더 두어 두 패널 시간축 점 집합을 같게 만든다. 김프·환율 계열에는 whitespace 를 끼우지 않는다 | lightweight-charts 는 계열 안 whitespace 점에서 선을 끊는다. 김프 계열을 채우면 박스 경계가 김프 데이터에 없는 시각마다 김프 선이 끊긴다. 시간축은 차트 안 모든 계열 점의 합집합이라, 보이지 않는 whitespace 계열 하나로 같은 효과를 내면서 김프·환율 선은 그대로 둔다 | 2026-12-02 조율 세션 CR1=A 승인. 조건: ① AC3 에 김프 계열 whitespace 0개·환율은 fxRate null 분만, 두 패널 시각 합집합 동일 단정 추가 ② AC2 에 I2a 닫기 점(1시간봉 23:00·1분봉 23:59, 결손 날 00:00 whitespace) 단정 추가 — 둘 다 위 표에 반영 |
| CR2 AC2 · design I2·I2a · 정본 D15 문구 | 결손 날 00:00 KST 에 다섯 줄 모두 whitespace 점, 결손 앞 박스 날은 결손 직전 마지막 김프 시각(23:00·23:59)에 같은 값 닫기 점 | 결손 날 00:00 KST 점은 다섯 줄 모두 **`color: 'transparent'` 값 점**이고 값은 다음 박스 날 값(다음 박스가 없으면 앞 박스 날 값, 둘 다 없으면 whitespace)이다. 닫기 점(I2a)은 없앤다 — 앞 박스 날 가로선이 투명 점 시각(결손 날 00:00)까지 그대로 그려지므로 필요 없다. AC2 단정: 결손 날 점 다섯 줄 모두 transparent·값=다음 박스 값, 결손 없는 입력의 P30 줄과 결과가 다름, segments 에 결손 날 없음, 앞 박스 날과 결손 날 사이에 다른 점 없음(1시간봉·1분봉 두 입력) | 실측(캡처 a 확대, lightweight-charts 5.3 `walkLine`): 선 그리기는 whitespace 를 뺀 값 점끼리 잇기만 해서 **계열 안 whitespace 로는 선이 끊기지 않는다** — 결손 날을 가로질러 앞 박스 값이 이어졌다(이슈 수용 기준 2 의 화면 위반). 같은 함수가 점마다 `lineColor` 로 "그 점에서 시작하는 가로선" 색을 정하므로, 결손 날 점을 투명으로 두면 결손 구간만 그리지 않는다. 값을 다음 박스 값으로 두면 투명 구간 안에서 세로 이동이 끝나 다음 날 시작에 세로 토막이 생기지 않는다. CR1 의 전제 문구("whitespace 는 선을 끊는다")도 같은 실측으로 틀렸으나 CR1 결론(김프·환율 계열에 whitespace 를 끼우지 않고 앵커 계열로 시간축 맞춤)은 그대로 유효하다 | 2026-12-02 조율 세션 CR2=A 승인. 조건: ① 박스선 `crosshairMarkerVisible: false` 유지, 결손 날이 마지막 날이면 투명 점 값이 가격 축 라벨로 나오지 않게(AC2 `lastIsMissing`) ② AC4 에 "투명 점이 있어도 결손 날 → null" 명시 ③ AC8 (a) 에 결손 날 크로스헤어 확대 캡처 추가. CR1 전제 문구 정정과 정본 D15 문구 정정을 함께 남긴다 — 셋 다 위 표·정본에 반영 |

## 최종 판정

```
DoD VERDICT: issue-174-web-box-screen @ 8f59263
  수용기준 표:     9개  (T1 8 · T2 0 · T3 0 · T4 1)
  T1/T2 자동:      8개 중 8개 PASS
  T3 기록 제출:    0개 중 0건
  T4 사람 확인:    1개 중 1건 완료, 0건 대기
  변경 요청:       2건
  => VERIFIED
```

GREEN 재실행 @ 8f59263 (Node 24.23.0): AC1~AC7·AC9 단일 명령 8개 exit 0(11·12·5·8·14·7·4·20 tests),
`npm --prefix apps/web run test` exit 0 — Test Files 23 passed (23), Tests 175 passed (175), lint exit 0, build exit 0(○ /box).
이후 커밋은 문서(understanding·README·run.json·이 판정)뿐이라 gate 결과를 바꾸지 않는다.
