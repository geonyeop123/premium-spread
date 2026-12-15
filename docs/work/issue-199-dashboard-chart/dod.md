---
feature: 대시보드 차트 통합 — 표시 토글·봉/선·1일봉·백필 봉 구분
slug: issue-199-dashboard-chart
status: FROZEN
frozen_at: 2026-12-15 (사용자 승인 — 코디네이터 회신 msg_c29db740edd3 '이대로 승인': 기본값 (a) 1일봉 56일 창 (b) count=0 일봉도 백필 표시 — KST 11/04~05·11/21~30 은 실제 손 백필 날짜 (c) 봉/선·간격 미저장. 그 전 msg_91953a4974da 의 worker 결정 지시로 같은 기본값을 먼저 적용했다)
verdict_commit: 78cf33ba
source: https://github.com/geonyeop123/premium-spread/issues/199 · 상위 #196 · 결정 요약 origin/feat/web-screen-restructure:docs/work/web-screen-restructure/README.md §대시보드 › 차트 · 이 디렉터리 design.md D1~D11
---

## 범위

**포함**

- `lib/chart/premiumCandles.ts`(새): 백필 판정 `isBackfillBucket`, 봉 변환 `toPremiumCandles`(백필 봉 속 비움, 연속 백필 구간)
- `lib/chart/chartToggles.ts`(새): 토글 기본값·저장(`parseToggles`·`loadToggles`·`saveToggles`)·계열 표시 여부 `seriesVisibility`
- `lib/chart/backfillPrimitive.ts`(새): 백필 구간 옅은 배경·"백필 구간" 라벨(`backfillRects`)
- `lib/chart/boxZonesPrimitive.ts`: P30·P80 토글에 따른 음영 표시 여부
- `lib/chart/boxLineOptions.ts`: 최고·최저의 고정 축 제외 제거(토글이 대신)
- `lib/chart/premiumSeries.ts`: `AggregationRow` 필드 추가만
- `lib/chart/chartTheme.ts`: `warn` 토큰 필드 추가만
- `lib/box/boxChartData.ts`: 1일 간격, KST 기준 봉 내림, 간격 순서 1분·1시간·1일
- `lib/box/boxChartStates.ts`: 범례 → 박스 상태 문구, 툴팁 "백필" 줄
- `components/BoxChart.tsx`: 칩·봉/선·1일·`entryPremium` prop·환율 패널 접기 연결

**제외**

- 대시보드 페이지 조립과 `entryPremium` 데이터 연결(#202), 백필 자동화(#195), API·DB 변경
- `components/PremiumChart.tsx`·`components/chart/ChartParts.tsx`·`app/**`·`Header.tsx`·`lib/box/boxApi.ts`·`boxTiles.ts`·`boxTable.ts`·`lib/format.ts`·`StatTile.tsx`
- 봉/선 선택·간격의 저장(저장 대상은 토글 칩)

## 기존 gate 조사

| 찾아본 것 | 있었나 | 쓸 수 있나 |
|---|---|---|
| architecture test | 있음 — root `architectureTest`(Kotlin 모듈만) | 아니오 — web 은 대상 밖 |
| lint 규칙 | 있음 — `apps/web/eslint.config.mjs`, `npm run lint` | 회귀로 사용 |
| npm task | 있음 — `npm run test`(vitest jsdom), `npm run build`(타입 검사 포함) | test 는 신규 테스트 실행 수단, build 는 회귀 |
| CI job | 있음 — `.github/workflows/quality-gate.yml` web 잡: `npm ci`·lint·test·audit | 예 — 신규 vitest 가 CI 에서 돈다 |
| 기존 테스트 | 있음 — `boxChartData.test.ts`(BOX_INTERVALS·폴링 창), `boxLineOptions.test.ts`(최고·최저 축 제외 단정 — 이번에 뒤집는다), `boxZonesPrimitive.test.ts`, `boxTooltipRows.test.ts`, `boxChartStates.test.tsx`(범례), `noHexColors.test.ts`(hex 직기입 금지) | 회귀. 뒤집는 단정은 AC4 가 새 단정으로 바꾼다 |

## 수용기준

| # | 수용기준 (관찰 가능) | 근거 | 출처 | 티어 | 검증 수단 | 검증 명령 | 통과 조건 |
|---|---|---|---|---|---|---|---|
| AC1 | `isBackfillBucket(count, unitMinutes)` 가 분당 평균 표본 4 와 5 경계에서 갈린다: 1분봉 `count 4` → true, `count 5` → false; 1시간봉 `240`(분당 4.0) → true, `241` → false, `300`(분당 5) → false; 1일봉 `5760` → true, `5761` → false, `7200` → false. `count 0` → true, `count` 가 null·undefined → false | 이슈 "분당 평균 표본 수 ≤ 4 면 백필", 완료 기준 "백필 판정 경계값 4 와 5", design D5 | `요구` | T1 | `신규테스트` `src/lib/chart/premiumCandles.backfill.test.ts` | `npm --prefix apps/web run test -- src/lib/chart/premiumCandles.backfill.test.ts` | exit 0 |
| AC2 | `toPremiumCandles(rows, 60)` 가 (a) 행마다 `{time: toKstChartTime(observedAt), open, high, low, close}` 를 시각 오름차순으로 내고 같은 시각은 뒤 행, close 가 null 인 행은 뺀다 (b) open·high·low 가 없으면 close 값으로 채운다 (c) 백필 봉(`count 240`)에만 `color: 'transparent'` 가 있고 실시간 봉(`count 1800`)에는 `color` 키가 없다 (d) 봉 순서상 연속한 백필 봉을 `backfillRuns: [{from, to}]` 로 묶는다 — 백필 3개·실시간 1개·백필 1개면 구간 2개 `[{t0,t2},{t4,t4}]` (e) 시각 → 백필 여부 조회 `isBackfillAt(time)` 가 백필 봉 시각에 true, 그 밖에 false | 이슈 "속이 빈 봉", "타입을 넓힌다", design D4·D6 | `요구` | T1 | `신규테스트` `src/lib/chart/premiumCandles.test.ts` | `npm --prefix apps/web run test -- src/lib/chart/premiumCandles.test.ts` | exit 0 |
| AC3 | 토글 저장: 기본값은 `extreme` 만 false 이고 나머지 6개 true. `parseToggles` 가 null·`'not json'`·`'[]'`·`'3'` 에 기본값을, `'{"extreme":true,"fx":false,"zzz":true,"entry":"no"}'` 에 `extreme true`·`fx false`·`entry` 기본(true)·`zzz` 없음을 낸다. `saveToggles(storage, t)` 뒤 `loadToggles(storage)` 가 `t` 와 같다. `getItem` 이 던지는 storage 에서 `loadToggles` 는 기본값을, `setItem` 이 던지는 storage 에서 `saveToggles` 는 던지지 않는다 | 이슈 "선택은 브라우저 저장으로 다음 방문에도 유지(저장 실패해도 기본값으로 정상 동작)", design D1 | `요구` | T1 | `신규테스트` `src/lib/chart/chartToggles.test.ts` | `npm --prefix apps/web run test -- src/lib/chart/chartToggles.test.ts` | exit 0 |
| AC4 | 꺼진 선은 보이지 않고 축 범위에서도 빠진다: `seriesVisibility(toggles, style, hasEntry)` 가 (a) 봉이면 `premiumCandle` 만, 선이면 `premiumLine` 만 true, 김프 토글을 끄면 둘 다 false (b) `extreme` 을 끄면 `high`·`low` false, 켜면 true (c) `mine` 은 `hasEntry` 가 false 면 토글과 무관하게 false (d) `entryZone`=P30 토글, `exitZone`=P80 토글. `boxLineOptions` 다섯 줄 모두 `autoscaleInfoProvider` 가 없다(축 제외 수단은 `visible` 하나). `zoneRects` 에 `{entry: false, exit: true}` 를 주면 모든 사각형의 `entryTop` 이 null 이고 `exitBottom` 은 값이 있다 | 이슈 "꺼진 선은 세로 축 범위 계산에서도 빠진다", design D2(5.3 은 `visible: false` 계열을 자동 범위에서 건너뜀) | `요구` | T1 | `신규테스트` `src/lib/chart/chartToggles.visibility.test.ts` + 갱신 `boxLineOptions.test.ts`·`boxZonesPrimitive.test.ts` | `npm --prefix apps/web run test -- src/lib/chart/chartToggles.visibility.test.ts src/lib/chart/boxLineOptions.test.ts src/lib/chart/boxZonesPrimitive.test.ts` | exit 0 |
| AC5 | 1일봉: `BOX_INTERVALS` 값 순서가 `['1m','1h','1d']` 이고 1일은 `label '1일'`·`refreshMs 300000`. `loadBoxChart('1d', 2026-12-15T05:37:12Z, null)` 이 집계를 `('1d', 2026-10-19T15:00:00Z(KST 10-20 자정), now)` 로, 박스를 `('2026-10-20', '2026-12-16')` 로 요청한다. 1분·1시간의 첫 조회 `from` 은 지금과 같다(1시간 `2026-11-15T05:00Z`). 세 간격 모두 첫 조회와 과거 한 덩어리의 박스 요청 구간이 60일 이하다. `loadBoxHistory('1d', …, windowFrom 2026-10-19T15:00Z)` 가 집계 `(2026-08-24T15:00Z, 2026-10-19T15:00Z)` 를 요청한다 | 이슈 "간격 1분·1시간·1일", design D9(박스 API 60일 한도·KST 자정) | `요구` | T1 | `신규테스트` `src/lib/box/boxChartData.daily.test.ts` + 갱신 `boxChartData.test.ts` | `npm --prefix apps/web run test -- src/lib/box/boxChartData.daily.test.ts src/lib/box/boxChartData.test.ts` | exit 0 |
| AC6 | 백필 구간 표시: `backfillRects(runs, timeToX, halfBar)` 가 구간마다 `left = x(from) − halfBar`, `right = x(to) + halfBar` 사각형을 내고 좌표가 없는 구간은 건너뛴다. 툴팁 줄 `boxTooltipRows(box, false, true)` 첫 줄이 `백필` 이고 뒤에 P30·P50·P80 줄, `backfill` 이 false 면 지금과 같은 줄이다 | 이슈 "옅은 배경 + 백필 구간 라벨(툴팁에도 백필)", design D6 | `요구` | T1 | `신규테스트` `src/lib/chart/backfillPrimitive.test.ts` + 갱신 `src/lib/box/boxTooltipRows.test.ts` | `npm --prefix apps/web run test -- src/lib/chart/backfillPrimitive.test.ts src/lib/box/boxTooltipRows.test.ts` | exit 0 |
| AC7 | `BoxChart`(lightweight-charts 를 가짜로 바꾼 렌더): (a) `entryPremium` 없이 그리면 칩이 김프·P30·P50·P80·최고/최저·환율 6개이고 `내 진입 김프` 칩이 없다, `entryPremium={1.3}` 이면 7개 (b) 첫 렌더에서 `최고/최저` 칩만 `aria-pressed="false"` (c) `P30` 칩을 누르면 P30 계열이 `applyOptions({visible: false})` 를 받고 localStorage 저장값의 `entry` 가 false 다 (d) localStorage 에 `{"extreme":true}` 가 있으면 마운트 뒤 `최고/최저` 칩이 `aria-pressed="true"` (e) `선` 을 누르면 김프 선 계열이 `visible: true`, 봉 계열이 `visible: false` 를 받는다 (f) `환율` 칩을 끄면 환율 섹션이 `aria-hidden="true"` 이고 DOM 에 남는다 (g) 간격 버튼이 `1분·1시간·1일` 순서다 | 이슈 정해진 것 전체의 화면 연결, design D1·D2·D3·D7·D8 | `요구` | T1 | `신규테스트` `src/components/BoxChart.test.tsx` | `npm --prefix apps/web run test -- src/components/BoxChart.test.tsx` | exit 0 |
| AC8 | 로컬 상시 api(8080, 읽기만)를 쓰는 web 개발 서버(3211)의 `/box` headless Chromium 캡처: 1시간봉에서 KST 12-09 23시 ~ 12-15 백필 구간이 속 빈 봉 + 옅은 배경 + `백필 구간` 라벨로, 그 앞 실시간 구간은 속 찬 봉으로 보인다. 백필 봉 위 툴팁에 `백필`. 1일봉 캡처에서 박스선이 일봉과 같은 날에 놓인다. 최고/최저를 켠 캡처에서 축이 넓어진다 | 이슈 완료 기준 "실제 화면 확인(/box) … curl 200 이 아니라 동작으로" | `요구` | T3 | 캡처 PNG(경로는 worker_done·PR 본문) | headless Chromium 스크립트(scratchpad, 커밋하지 않음) | 캡처 파일이 있고 관찰 내용이 증거 로그에 있다 |

**기준 개수**: 8개

**티어 강등 사유**

- AC8 → T3: jsdom 은 canvas 를 그리지 않아 봉 모양·배경을 자동 단정할 수 없다. 판정 규칙·좌표·연결은 AC1~AC7 이 T1 으로 지킨다. 이슈가 실제 화면 확인을 요구하므로 캡처를 기록으로 남기고 사람이 사후 검토한다.

## 회귀 방어선 (RED 면제)

| # | 지켜야 할 동작 | 검증 명령 |
|---|---|---|
| R1 | lint | `npm --prefix apps/web run lint` |
| R2 | 전체 web 테스트(기존 폴링·과거 구간·결손 박스·hex 금지 포함) | `npm --prefix apps/web run test` |
| R3 | 타입 검사 포함 빌드 | `npm --prefix apps/web run build` |

기준선(2026-12-15, 31f1686d, Node 24.22.3): lint exit 0 · test 34 files / 251 tests passed · build exit 0.

## 검사 산출물

해당 없음(신규스크립트 없음).

## 증거 로그

> 구현 중 append only. 모든 명령은 Node 24.22.3 로 실행한다.

### AC8

```
[T3 관찰] 2026-12-15 c7686d09 — web dev 3211 + 상시 api 8080(GET 만), headless Chromium(chrome-headless-shell 1234, playwright-core 1.66)
증거 파일(커밋하지 않음, 디렉터리 /tmp/claude-1000/s/681894628869/scratchpad/captures):
  light-x2-1h-zoom-backfill-end.png   1시간봉, KST 12-10 ~ 12-15 백필 봉 속 빔 · 회색 배경 · 12-15 09시 이후 실시간 봉 속 참
  light-x2-1h-zoom-backfill-start.png 1시간봉, 12-06 14시 ~ 12-08 16시 백필 구간 + "백필 구간" 라벨, 백필 봉이 끝일 때 축 라벨이 상승 색(빨강)
  dark-x2-1h-zoom-backfill-end.png / dark-x2-1h-zoom-backfill-start.png  같은 장면 다크
  {light,dark}-final-1h-tooltip-backfill.png  툴팁 "12-10 03:00 / 2.03% / 백필 / P30 1.51% / P50 1.85% / P80 2.93%"
  {light,dark}-final-1d-candle.png    1일봉 — 11/04~05·11/21~30·12/07·12/10~14 속 빈 봉, 박스선·음영이 일봉 날과 맞음(음영은 봉 경계)
  {light,dark}-final-1h-extreme-on.png 최고/최저 켬 — 최고 7.92%·최저 0.78% 선이 보이고 축이 최저까지 넓어짐
  {light,dark}-final-1h-line.png      선 모드 — 봉이 숨어 축 상단이 12% → 8% 로 좁아짐, 백필 배경은 유지
  {light,dark}-final-1h-fx-off.png    환율 끔 — 환율 패널 접힘
  {light,dark}-final-1m-candle.png    1분봉 — 백필 배경이 12-15 09:45 KST(실시간 재개)에서 끝남
관찰: 새로고침 뒤 칩 상태 "김프=true P30=false P50=true P80=true 최고/최저=false 환율=true"(P30 끈 선택 유지).
1일봉 요청 interval=1d&from=2026-10-19T15:00:00.000Z(KST 자정), 과거 덩어리 from=2026-08-24T15:00:00.000Z.
콘솔 오류는 인증 확인 요청 401/403 뿐(비로그인 — 차트와 무관).
```

## 사람 확인 (T4)

해당 없음(T4 없음).

## 변경 요청

| 대상 | 변경 전 | 변경 후 | 사유 | 승인 |
|---|---|---|---|---|

## 최종 판정

판정 SHA 78cf33ba 는 origin/dev(8cfe183c, #200 머지 포함) 위로 rebase 한 뒤의 마지막 코드 커밋이다(rebase 전 c7686d09). 그 뒤 커밋(PROJECT_STATUS·이해문서·README·run.json·이 판정)은 `docs/`·`.ai/` 만 바꿔 gate 결과에 영향이 없다.

```
DoD VERDICT: issue-199-dashboard-chart @ 78cf33ba
  수용기준 표:     8개  (T1 7 · T2 0 · T3 1 · T4 0)
  T1/T2 자동:      7개 중 7개 PASS
  T3 기록 제출:    1개 중 1건
  T4 사람 확인:    0개 중 0건 완료, 0건 대기
  변경 요청:       0건
  => VERIFIED
```

회귀 방어선(rebase 전 c7686d09, Node 24.22.3): R1 lint exit 0 · R2 test 42 files / 310 tests passed · R3 build exit 0.
회귀 방어선(rebase 후 78cf33ba, #200 포함): R1 lint exit 0 · R2 test 44 files / 350 tests passed · R3 build exit 0.
AC 별 GREEN: AC1·AC2 premiumCandles(.backfill).test.ts · AC3·AC4 chartToggles(.visibility).test.ts + boxLineOptions·boxZonesPrimitive · AC5 boxChartData(.daily).test.ts · AC6 backfillPrimitive·boxTooltipRows · AC7 BoxChart.test.tsx — 전부 R2 전체 실행에 포함되어 통과.

**사람 확인이 필요한 항목**

- 없음(T3 캡처는 사후 검토용으로 경로를 PR 본문·worker 보고에 남긴다)

### AC5

```
[RED] 2026-12-15 af77ae96 (테스트만 추가, 구현 전)
$ npm --prefix apps/web run test -- src/lib/box/boxChartData.daily.test.ts src/lib/box/boxChartData.test.ts
× 1분·1시간·1일 순서 … AssertionError: expected [ …(2) ] to deeply equal [ [ '1m', '1분', 10000, 1 ], …(2) ]
× 첫 조회는 KST 자정으로 내린 최근 56일 … TypeError: Cannot read properties of undefined (reading 'windowMs')  ← 1d 설정 없음
× 과거 한 덩어리는 windowFrom 앞 56일 … TypeError: … (reading 'historyMaxMs')
Tests  3 failed | 19 passed (22)

[GREEN] 2026-12-15 T1 커밋
$ npm --prefix apps/web run test -- src/lib/box/
Tests  106 passed (106)
```

### AC1 · AC2

```
[RED] 2026-12-15 653e0d91 위 stub (isBackfillBucket 항상 false, toPremiumCandles 빈 값)
$ npm --prefix apps/web run test -- src/lib/chart/premiumCandles.backfill.test.ts src/lib/chart/premiumCandles.test.ts
× 1분봉 count 4 는 백필(분당 4)   × 1시간봉 count 240 은 백필(분당 4.0)   × 1일봉 count 5760 은 백필(분당 4.0)   × count 0 은 백필
× 행을 KST 차트 시각 오름차순 봉으로 … × open·high·low 가 없으면 close 로 … × 백필 봉에만 몸통 투명 …
× 봉 순서상 연속한 백필 봉을 구간으로 … × 시간 공백이 있어도 … × isBackfillAt 은 백필 봉 시각에서만 true
Tests  10 failed | 7 passed (17)   (통과 7 = stub 의 false·빈 값과 우연히 같은 기대: count 5·241·300·5761·7200·null, 빈 입력)

[GREEN] 2026-12-15 T2 커밋
Tests  17 passed (17)
```

### AC3 · AC4(seriesVisibility 부분)

```
[RED] 2026-12-15 dcdf54e1 위 stub (DEFAULT_TOGGLES 전부 false, parse/load/save 무동작, seriesVisibility 전부 false)
$ npm --prefix apps/web run test -- src/lib/chart/chartToggles.test.ts src/lib/chart/chartToggles.visibility.test.ts
× 최고/최저만 꺼져 있고 나머지 6개는 켜져 있다  × boolean 인 아는 키만 쓰고 …  × 저장한 값을 다음 방문에 그대로 읽는다
× 봉이면 김프 봉만 …  × 김프를 끄면 …  × 최고/최저 토글이 …  × P30·P50·P80 은 …  × 내 진입 김프는 …
Tests  8 failed | 8 passed (16)   (통과 8 = 기본값 비교·던지지 않음 단정 — stub 도 기본값을 돌려준다)

[GREEN] 2026-12-15 T3 커밋
Tests  16 passed (16)
```

### AC4(boxLineOptions·zoneRects 부분) · AC6

```
[RED] 2026-12-15 8469ca04 위 (테스트 갱신·추가, backfillRects stub 빈 배열)
$ npm --prefix apps/web run test -- src/lib/chart/backfillPrimitive.test.ts src/lib/box/boxTooltipRows.test.ts src/lib/chart/boxLineOptions.test.ts src/lib/chart/boxZonesPrimitive.test.ts src/lib/box/boxChartStates.test.tsx
× 다섯 줄 모두 가격 축 자동 범위 제공자가 없다 … AssertionError: expected [Function autoscaleInfoProvider] to be undefined
× P30·P80 토글을 끄면 그 쪽 음영이 null 이다 … expected [ { left: 20, right: 40, …(2) }, …(1) ] to deeply equal …
× 구간마다 첫 봉 왼쪽 반 칸부터 … expected [] to deeply equal [ { left: 17, right: 43 }, …(1) ]
× 백필 봉이면 맨 앞에 백필 줄 … expected [ 'P30 0.99%', 'P50 1.50%', …(1) ] to deeply equal [ Array(4) ]
× boxStatusText 3건 … TypeError: boxStatusText is not a function (새 함수 — 범례 → 상태 문구 전환)
× boxChartView 4건 … expected undefined to be null / '박스 없음' (boxStatus 필드 없음)
Tests  12 failed | 28 passed (40)

[GREEN] 2026-12-15 T4 커밋
Tests  40 passed (40)
```

### AC7

```
[RED] 2026-12-15 1f992f58 (테스트만 추가, BoxChart 는 칩·봉 모양 그룹이 없는 상태)
$ npm --prefix apps/web run test -- src/components/BoxChart.test.tsx
× (a)~(c),(f) … TestingLibraryElementError: Unable to find an accessible element with the role "group" and name "표시"
× (d) … Unable to find role="group" and name "표시"
× (e) … TypeError: Cannot read properties of undefined (reading 'applied')  ← 봉 계열이 없다
Tests  6 failed | 1 passed (7)   ((g) 간격 순서는 T1 의 BOX_INTERVALS 재배열로 이미 통과)

[GREEN] 2026-12-15 T5 커밋
Tests  7 passed (7)
```

### AC2 보강 — 화면 확인 중 발견 (기준 변경 아님)

백필 봉이 보이는 오른쪽 끝일 때 가격 축 라벨이 검정 상자로 그려졌다(lightweight-charts 5.3 `generateContrastColors` 가 몸통 색의
알파를 버린다 — `transparent` → 검정). `paintHollowCandles` 가 `transparent` 를 방향 색의 알파 0 으로 바꿔 몸통은 비우고 라벨은 상승/하락 색으로 낸다.

```
[RED] 2026-12-15 1dc10a69 위 stub (paintHollowCandles 가 입력을 그대로 반환)
$ npm --prefix apps/web run test -- src/lib/chart/premiumCandles.test.ts
× 백필 봉만 상승(close ≥ open)은 up, 하락은 down 색의 알파 0 … expected [ 'transparent', 'transparent', …(2) ] to deeply equal [ 'rgba(200, 49, 47, 0)', …(3) ]
Tests  1 failed | 8 passed (9)

[GREEN] 2026-12-15
Tests  16 passed (16)   (premiumCandles.test.ts + BoxChart.test.tsx)
```

### 리뷰 반영 (codex 0건 · Claude 리스크 4·사소 3) — 기준 변경 아님

수정: R1 내 진입선을 김프 시각마다 점으로(보이는 구간 축 범위 포함) · R3 진입선을 그리기 effect 안에서 앵커보다 먼저 갱신 ·
R2 음영을 봉 반 칸 왼쪽으로(1일봉 정렬, 창 끝 봉 포함) · 지적6 김프를 끄면 툴팁 "백필" 줄도 뺌 · 지적7 효과 없는 `!mt-0` 제거.
보류: 리스크4(판정 기준 4 — 사용자 결정. 실측: 최근 60일 실시간 시간봉 1,434개 중 0·240 이 아닌데 분당 ≤ 4 인 봉 14개),
지적5(마지막 봉이 백필이면 현재가 점선이 안 보임 — 실시간 재개 뒤에는 마지막 봉이 실시간이라 평소 화면에 나오지 않는다),
박스선 계단이 봉 중심에서 꺾임(lightweight-charts `WithSteps` 한계).

```
[RED] 2026-12-15 738d48a9 위 (entryLine stub 빈 배열, zoneRects halfBar 미구현)
$ npm --prefix apps/web run test -- src/lib/chart/entryLine.test.ts src/lib/chart/boxZonesPrimitive.test.ts
× 김프 시각마다 같은 값 점 … expected [] to deeply equal [ { time: 100, value: 1.3 }, …(2) ]
× halfBar 를 주면 구간이 봉 경계(반 칸 왼쪽)에서 … expected [ { left: 20, right: 40, …(2) }, …(1) ] to deeply equal [ { left: 15, right: 35, …(2) }, …(1) ]
× halfBar 를 주면 창 끝 폭 0 구간 … expected [] to deeply equal [ { left: 35, right: 45, …(2) } ]
Tests  3 failed | 11 passed (14)

[GREEN] 2026-12-15
$ npm --prefix apps/web run test
Test Files  42 passed (42) · Tests  310 passed (310)   (BoxChart.test.tsx (h) 진입선 점 = 봉 시각 추가)
```
