---
feature: 웹 디자인 기반 — 다크 기본 테마·토큰·헤더·지표 타일·차트 축 분리 (B)
slug: issue-173-web-design-foundation
status: FROZEN
frozen_at: 2026-12-02 (승인: 조율 세션 위임 회신, O1=A)
verdict_commit: 2c85368
source: https://github.com/geonyeop123/premium-spread/issues/173 · 상위 설계 docs/work/kimp-box-chart-ui/design.md D7~D12 · 이 디렉터리 design.md I1~I14
---

## 범위

**포함**

- `apps/web/src/app/globals.css` 토큰 재정의(라이트·다크 각각)와 의미 색·차트 토큰, `@theme inline` 연결
- `apps/web/src/app/layout.tsx` 다크 기본·첫 그림 스크립트·Geist Mono tabular 숫자 유틸
- `apps/web/src/lib/theme.ts`, `components/ThemeToggle.tsx`, `components/Header.tsx`(sticky·내비 배열·토글)
- `components/StatTile.tsx`, `lib/format.ts`, `components/ui/card.tsx`(얇은 테두리 패널)
- `components/PremiumDisplay.tsx`(StatTile 줄), `components/PremiumChart.tsx`(김프·환율 두 패널, 동기화, 크로스헤어·툴팁, 토큰 색)
- `lib/chart/syncTimeRange.ts`, `lib/chart/time.ts`, `lib/chart/chartTheme.ts`, `lib/chart/premiumSeries.ts`

**제외**

- 로그인·회원가입·포지션 화면 재디자인(#175), `/box` 화면·박스선·음영(#174), API 변경
- 시스템 다크 설정 추종

## 기존 gate 조사

| 찾아본 것 | 있었나 | 쓸 수 있나 |
|---|---|---|
| architecture test | 있음 — root `architectureTest`(Kotlin 모듈만) | 아니오 — 웹은 대상 밖 |
| lint 규칙 | 있음 — `apps/web/eslint.config.mjs`(next core-web-vitals + typescript), `npm run lint` | 회귀로 사용 |
| custom gradle/npm task | 있음 — `npm run test`(vitest jsdom, `src/**/*.test.{ts,tsx}`), `npm run build`(next build, 타입 검사 포함) | test 는 신규 테스트 실행 수단, build 는 회귀 |
| CI job | 있음 — `.github/workflows/quality-gate.yml` 6번 잡: `npm ci`·lint·test·npm audit | 예 — 신규 vitest 가 CI 에서 돈다. `next build` 는 CI 에 없어 로컬 회귀로만 |
| 기존 테스트 | 있음 — `components/TrackingNotices.test.tsx`, `hooks/useTrackings.test.tsx` | 회귀 |
| 팔레트 검증 | dataviz 스킬 `scripts/validate_palette.js`(저장소 밖) | T3 기록 수단 |

## 수용기준

| # | 수용기준 (관찰 가능) | 근거 | 출처 | 티어 | 검증 수단 | 검증 명령 | 통과 조건 |
|---|---|---|---|---|---|---|---|
| AC1 | 저장값이 없거나(`null`) 알 수 없는 값이면 `resolveTheme` 이 `dark` 를 낸다. `THEME_INIT_SCRIPT` 를 jsdom 에서 실행하면 저장값 `light` 일 때 `<html>` 에 `dark` 클래스가 없고, 저장값 없음일 때 있다. `ThemeToggle` 을 클릭하면 `<html>` 의 `dark` 클래스가 빠지고 `localStorage['ps-theme']` 가 `light` 가 되며, 다시 클릭하면 둘 다 되돌아간다 | D7, I1·I2 | `상위` | T1 | `신규테스트` `src/lib/theme.test.ts`, `src/components/ThemeToggle.test.tsx` | `npm --prefix apps/web run test -- src/lib/theme.test.ts src/components/ThemeToggle.test.tsx` | exit 0 |
| AC2 | (CR1 로 개정) 가짜 범위 스케일 두 개에 `syncVisibleRange(a,b)` 를 건 뒤 a 가 논리 범위 `{from:0,to:120}` 을 알리면 b 의 `setRange` 가 정확히 1회 같은 값으로 불리고, b 가 그 호출로 자기 구독자에게 다시 알려도(동기·비동기) a 의 `setRange` 는 0회다. `null` 범위면 0회. 해제 함수 호출 뒤에는 0회. 환율 결손 시각도 whitespace 점이라 두 패널 논리 인덱스가 같아 b 는 같은 논리 범위를 받는다. `logicalRangeScaleOf` 는 timeScale 의 logical 구독·해제·설정으로 위임한다 | D11(CR1 개정), I11 | `상위` | T1 | `신규테스트` `src/lib/chart/syncVisibleRange.test.ts` | `npm --prefix apps/web run test -- src/lib/chart/syncVisibleRange.test.ts` | exit 0 |
| AC3 | 집계 응답 3행(가운데 행 `fxRate: null`)을 `toPremiumSeries` 에 넣으면 김프 계열 3점·환율 계열 3점이고 환율 가운데 점은 `value` 가 없는 whitespace 점이며, 두 계열의 `time` 배열이 같다. 각 `time` 은 `observedAt` epoch 초 + 32400 이다 | D11 "fxRate 결손", I10, S5 | `상위` | T1 | `신규테스트` `src/lib/chart/premiumSeries.test.ts` | `npm --prefix apps/web run test -- src/lib/chart/premiumSeries.test.ts` | exit 0 |
| AC4 | `apps/web/src` 의 `.ts`·`.tsx`(테스트 파일 제외)에 hex 색 리터럴(`#` + 3·4·6·8자리 16진)이 0건이다. 위반 표본 문자열을 검사 함수에 넣으면 잡힌다 | 이슈 수용 기준 "hex 0건(grep)", D8, I14 | `요구` | T1 | `신규테스트` `src/lib/noHexColors.test.ts` | `npm --prefix apps/web run test -- src/lib/noHexColors.test.ts` | exit 0 |
| AC5 | `formatPercent(1.234)` = `1.23%`, `formatSignedPercent(0.5)` = `+0.50%`, `formatSignedPercent(-0.5)` = `-0.50%`, `formatSignedPercentPoint(0.123)` = `+0.12%p`, `formatSignedPercentPoint(0)` = `0.00%p`, `formatKrw(1234567)` = `1,234,567`, `toneOf` 는 양수 `up`·음수 `down`·0 `neutral` | D9 | `상위` | T1 | `신규테스트` `src/lib/format.test.ts` | `npm --prefix apps/web run test -- src/lib/format.test.ts` | exit 0 |
| AC6 | `StatTile` 에 label·value·sub·`status={kind:'warn',label:'지연'}`·`tone='up'` 을 주면 라벨·값·보조값·상태 문구 `지연` 이 보이고 값 요소에 `text-up`·`tabular-nums` 클래스, 상태 점에 `bg-status-warn` 클래스가 있다. `href` 를 주면 링크로 렌더된다 | D10 "라벨·값·보조값·상태 점", dataviz 상태 색은 문구와 함께 | `상위` | T1 | `신규테스트` `src/components/StatTile.test.tsx` | `npm --prefix apps/web run test -- src/components/StatTile.test.tsx` | exit 0 |
| AC7 | 차트 계열 색(김프·환율 / 김프·진입·정리)을 `validate_palette.js` 로 라이트(`#ffffff`)·다크(`#111723`) 패널 배경에서 돌린 출력이 전부 `ALL CHECKS PASS` 이고 그 출력이 PR 본문에 있다 | 이슈 수용 기준 "팔레트 검증 결과 첨부", D11 | `요구` | T3 | `기존` dataviz `scripts/validate_palette.js` | `node <dataviz>/scripts/validate_palette.js "<hex,hex>" --mode <m> --surface <s>` | 4회 출력 모두 PASS, PR 본문 첨부 |
| AC8 | 대시보드 `/` 를 다크·라이트 두 모드로 띄운 화면에서 헤더(로고·내비·토글), 지표 타일 줄, 김프 패널 위·환율 패널 아래 두 차트(각자 y축 하나)가 보이고 hex 직기입 없이 두 모드 색이 바뀐다 | 이슈 수용 기준 "다크·라이트 화면 캡처(사람 확인)" | `요구` | T4 | 사람 육안(조율 세션) | headless Chromium 캡처 PNG 2장 | 조율 세션 승인 회신 |

**기준 개수**: 8개

**분할하지 않는 이유**: 8개 이하라 해당 없음.

**티어 강등 사유**

- AC7 → T3: 검증 스크립트가 저장소 밖(dataviz 스킬)에 있고 이슈가 "PR 본문 첨부"를 요구한다. 결과는 PR 본문에 남는 기록이다.
- AC8 → T4: 이슈가 사람 확인을 요구한다. jsdom 은 canvas 를 그리지 않아 차트 렌더를 자동 단정할 수 없다(정본 §7).

## 검사 산출물

| 스크립트 | 경로 | 정상 표본 | 위반 표본 | 증명 |
|---|---|---|---|---|
| hex 검사 함수 `findHexColors` | `apps/web/src/lib/noHexColors.test.ts` 안 | `'var(--chart-premium)'`, `'#main'`(앵커 — 3·4·6·8자리 16진이 아님), `'issue #173'` | `"color: '#2563eb'"`, `'#eee'`, `'#ffffff80'`, `'#abcd'` | 같은 테스트 파일의 표본 단정 |

## 회귀 방어선

| # | 지켜야 할 동작 | 검증 명령 |
|---|---|---|
| R1 | 기존 vitest(`TrackingNotices`·`useTrackings`) 통과 | `npm --prefix apps/web run test` |
| R2 | lint 통과 | `npm --prefix apps/web run lint` |
| R3 | 타입 검사·프로덕션 빌드 통과 | `npm --prefix apps/web run build` |

## 증거 로그

> 구현 중 append only.

### 작성 시점 실행 (Gate 1)

```
[기준선] 2026-12-02 aaf2938
$ npm --prefix apps/web run test -- src/lib/theme.test.ts
No test files found → exit 1 (테스트 파일이 아직 없음. RED 는 구현 단계에서 테스트를 먼저 쓴 뒤 기록한다)
```

### RED (구현 전, 시그니처만 맞춘 스텁 — 기대 assertion 으로 실패)

```
[RED] 2026-12-02 87f5743 + 테스트·스텁 (Node 24.23.0)
$ npm --prefix apps/web run test
 Test Files  7 failed | 2 passed (9)
      Tests  24 failed | ...
AC1 theme: expected 'light' to be 'dark' / expected false to be true / expected null to be 'light'
AC1 ThemeToggle: expected true to be false
AC2 syncTimeRange(당시 이름): expected [] to deeply equal [ { from, to } ] (sync·async·반대 방향·결손)
AC3 premiumSeries: expected [] to have a length of 3 / expected +0 to be 32400
AC4 noHexColors: expected [ …(5) ] to deeply equal [] (PremiumChart.tsx 의 hex 5건)
AC5 format: expected '1.234' to be '1.23%' / expected 'neutral' to be 'up'
AC6 StatTile: text-up·tabular-nums·bg-status-warn·link 미충족

[RED] 2026-12-02 3d95b7a 이전 (CR1·CR2 스텁)
$ npm --prefix apps/web run test -- src/lib/chart
      Tests  10 failed | 6 passed (16)
AC2 syncVisibleRange: expected [] to deeply equal [ { from: +0, to: 120 } ] / [ { from: 157.51, to: 247.42 } ] / logicalRangeScaleOf 위임 미호출
AC3(CR2) mergeAggregationRows: expected [ 1.1, 1.2, 1.3 ] to deeply equal [ 1.1, 1.2, 1.35, 1.4 ] / expected length 5 but got 3

[RED] 2026-12-02 e67cbf0 (리뷰 Minor 7, AC5 보강)
$ npm --prefix apps/web run test -- src/lib/format.test.ts
AssertionError: expected 'up' to be 'neutral'  (toneOf(0.004))
```

### GREEN (Gate 2)

```
[GREEN] 2026-12-02 2c85368 (Node 24.23.0)
[AC1] $ npm --prefix apps/web run test -- src/lib/theme.test.ts src/components/ThemeToggle.test.tsx → exit=0 |  Tests 6 passed (6)
[AC2] $ npm --prefix apps/web run test -- src/lib/chart/syncVisibleRange.test.ts → exit=0 |  Tests 10 passed (10)
[AC3] $ npm --prefix apps/web run test -- src/lib/chart/premiumSeries.test.ts → exit=0 |  Tests 6 passed (6)
[AC4] $ npm --prefix apps/web run test -- src/lib/noHexColors.test.ts → exit=0 |  Tests 2 passed (2)
[AC5] $ npm --prefix apps/web run test -- src/lib/format.test.ts → exit=0 |  Tests 6 passed (6)
[AC6] $ npm --prefix apps/web run test -- src/components/StatTile.test.tsx → exit=0 |  Tests 3 passed (3)
[R1] $ npm --prefix apps/web run test → exit=0 |  Tests 58 passed (58)
[R2] $ npm --prefix apps/web run lint → exit=0 | 
[R3] $ npm --prefix apps/web run build → exit=0 |
```

### AC7 팔레트 (T3)

```
[T3 관찰] 2026-12-02 — 최종 토큰 값(globals.css)
$ node validate_palette.js "#6a4ce2,#c93d78" --mode light --surface "#ffffff" 
Palette (light, surface #ffffff, categorical): 2 slots
  [PASS] Lightness band         all 2 inside L 0.43–0.78
  [PASS] Chroma floor           all 2 >= 0.1
  [PASS] CVD separation         worst adjacent #c93d78↔#6a4ce2 ΔE 17.5 (protan) · tritan 27.6
  [PASS] Normal-vision floor    worst adjacent #c93d78↔#6a4ce2 ΔE 24.2 (normal)
  [PASS] Contrast vs surface    all 2 >= 3:1
  → ALL CHECKS PASS  (CVD in the 6–8 floor band is legal ONLY with secondary encoding: direct labels, gaps, or texture)
exit=0

$ node validate_palette.js "#9887ef,#e24d8b" --mode dark --surface "#111723" 
Palette (dark, surface #111723, categorical): 2 slots
  [PASS] Lightness band         all 2 inside L 0.48–0.7
  [PASS] Chroma floor           all 2 >= 0.1
  [PASS] CVD separation         worst adjacent #e24d8b↔#9887ef ΔE 15.5 (deutan) · tritan 24.8
  [PASS] Normal-vision floor    worst adjacent #e24d8b↔#9887ef ΔE 20.1 (normal)
  [PASS] Contrast vs surface    all 2 >= 3:1
  → ALL CHECKS PASS  (CVD in the 6–8 floor band is legal ONLY with secondary encoding: direct labels, gaps, or texture)
exit=0

$ node validate_palette.js "#6a4ce2,#008f75,#d9591a" --mode light --surface "#ffffff" --pairs all
Palette (light, surface #ffffff, categorical): 3 slots
  [PASS] Lightness band         all 3 inside L 0.43–0.78
  [PASS] Chroma floor           all 3 >= 0.1
  [PASS] CVD separation         worst all-pairs #d9591a↔#008f75 ΔE 11.3 (protan) · tritan 9.9
  [PASS] Normal-vision floor    worst all-pairs #d9591a↔#008f75 ΔE 26.5 (normal)
  [PASS] Contrast vs surface    all 3 >= 3:1
  → ALL CHECKS PASS  (CVD in the 6–8 floor band is legal ONLY with secondary encoding: direct labels, gaps, or texture)
exit=0

$ node validate_palette.js "#9887ef,#00a888,#e76624" --mode dark --surface "#111723" --pairs all
Palette (dark, surface #111723, categorical): 3 slots
  [PASS] Lightness band         all 3 inside L 0.48–0.7
  [PASS] Chroma floor           all 3 >= 0.1
  [PASS] CVD separation         worst all-pairs #e76624↔#00a888 ΔE 12.8 (deutan) · tritan 10.0
  [PASS] Normal-vision floor    worst all-pairs #00a888↔#9887ef ΔE 23.7 (normal)
  [PASS] Contrast vs surface    all 3 >= 3:1
  → ALL CHECKS PASS  (CVD in the 6–8 floor band is legal ONLY with secondary encoding: direct labels, gaps, or texture)
exit=0
```

### AC8 화면 (T4) 관찰 기록

```
[T4 근거] 2026-12-02 headless Chromium 151 + next dev, API 는 Playwright 목 응답(1분봉 2시간, 17분마다 환율 2점 결손)
캡처: dashboard-dark.png · dashboard-light.png · dashboard-dark-sync.png · dashboard-dark-toggled-to-light.png
      (+ 리뷰 반영 뒤 dashboard-dark-after-poll.png · dashboard-dark-leave.png) — 저장소에 커밋하지 않음
동기화 실측(임시 디버그 훅, 커밋 안 함): 김프 패널 휠 확대·끌기 뒤 두 패널 logical 157.513~247.423 동일, 같은 시각 x 913.48px/913.48px.
  환율 패널 조작 뒤 186.449~253.751 동일, x 786.59px/786.59px. (CR1 전 time range 동기화: 913px/1007px)
prepend: 첫 화면 최신 구간 유지(logical 119~239), 과거 로딩 1회로 멈춤.
토글: 클릭 → <html class="">, localStorage ps-theme=light.
```

## 사람 확인 (T4)

| # | 확인 사항 | 확인자 | 날짜 | 앵커 |
|---|---|---|---|---|
| AC8 | 대시보드 다크·라이트 캡처 | 조율 세션(사용자 위임) | 2026-12-02 | cross-session 회신 "[#173 AC8 확인] 네 장 모두 확인 — 통과" · PR 본문 "캡처: 조율 세션 확인 완료" |

## 변경 요청

| 대상 | 변경 전 | 변경 후 | 사유 | 승인 |
|---|---|---|---|---|
| CR1: AC2 · design I11 (정본 D11 동기화 대상) | visible **time** range 동기화. `syncTimeRange(a,b)` 가 시각 범위를 넘긴다 | visible **logical** range 동기화(추천안 A). 함수는 `syncVisibleRange(a,b)` 로 이름을 바꾸고 범위 타입은 `{from,to}` 숫자 그대로, 차트 쪽은 `logicalRangeScaleOf(chart)` 어댑터로 넘긴다. AC2 문장의 "시각 범위"를 "논리 범위"로, "환율 t1 결손에도 같은 시각 범위" 를 "환율 결손 시각은 whitespace 점이라 두 패널 논리 인덱스가 같아 같은 논리 범위" 로 바꾼다 | 실측(headless Chromium, lightweight-charts 5.3): 김프 패널을 휠 확대 후 마지막 봉 오른쪽 빈 공간까지 끌면 두 패널 시각 범위는 00:34~01:56 으로 같지만 논리 범위가 157.5~247.4 대 157~239 로 갈려, 같은 시각의 x 좌표가 913px 대 1007px(93px) 어긋난다. visible time range 는 마지막 봉 오른쪽 빈 공간과 봉 사이 소수 위치를 표현하지 못한다. 정본이 logical 을 기각한 이유(fxRate 결손으로 두 패널 점 수가 다름)는 I10 whitespace 점으로 사라졌다(두 계열의 time 배열이 같음 — AC3) | 승인 2026-12-02 조율 세션 재승인 회신(CR1=A, 조건 3가지 — CR2·정본 D11 문구·PR 본문 export 표) |
| CR2: AC3 확장 (CR1 승인 조건 1) | AC3 는 `toPremiumSeries` 한 번 변환만 단정 | 덧붙임: 폴링 갱신(append)·과거 구간(prepend)을 합치는 경로를 순수 함수 `mergeAggregationRows(existing, incoming, mode)` 하나로 모으고, 기존 3행에 환율만 없는 새 행을 append 로 합친 뒤 `toPremiumSeries` 결과의 김프·환율 time 배열이 같고 새 시각의 환율 점이 whitespace 다. prepend 도 같은 단정. 검증 명령은 AC3 그대로 | logical 동기화는 "두 패널 time 배열이 항상 같다"는 불변식에 기댄다. 초기 로드뿐 아니라 폴링·prepend 경로도 지켜야 한다 | 승인 2026-12-02 조율 세션 재승인 회신(조건 1) |

## 최종 판정

```
DoD VERDICT: issue-173-web-design-foundation @ 2c85368
  수용기준 표:     8개  (T1 6 · T2 0 · T3 1 · T4 1)
  T1/T2 자동:      6개 중 6개 PASS
  T3 기록 제출:    1개 중 1건
  T4 사람 확인:    1개 중 1건 완료, 0건 대기
  변경 요청:       2건 (CR1·CR2 승인)
  => VERIFIED
```
