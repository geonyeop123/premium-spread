---
feature: 박스 화면 과거 구간 불러오기 — 왼쪽 끝으로 끌면 30일씩
slug: issue-181-box-history-load
status: FROZEN
frozen_at: 2026-12-02 (승인: 조율 세션 회신 — O1=A 첫 화면 한 덩어리 선조회, 연쇄 방지 단정·간격 전환 초기화 단정 추가 조건)
source: https://github.com/geonyeop123/premium-spread/issues/181 · 상위 설계 docs/work/kimp-box-chart-ui/design.md D15·D17·D20 · #174 I3·CR2 · 이 디렉터리 design.md H1~H11
---

## 범위

**포함**

- `lib/box/boxChartData.ts`: 과거 덩어리 조회(`loadBoxHistory`)·합치기(`prependRows`·`mergeBoxRange`), 폴링 자르기 기준 변경
- `lib/box/boxChartSession.ts`(새): 폴링·과거 조회 직렬화, 진행 중·끝·간격 전환 가드
- `lib/chart/keepViewAfterPrepend.ts`(새): 앞에 붙인 뒤 두 패널 위치 유지, 왼쪽 끝 트리거(`bindHistoryTrigger`)
- `lib/box/boxChartStates.ts`: 과거 조회 중·실패 문구
- `components/BoxChart.tsx`: 트리거(logical `from < 10`, 300ms), 위치 유지·상태 표시 연결

**제외**

- API·DB 변경, 기간 선택 버튼, 대시보드 차트 동작, 오늘 박스 표

## 기존 gate 조사

| 찾아본 것 | 있었나 | 쓸 수 있나 |
|---|---|---|
| architecture test | 있음 — root `architectureTest`(Kotlin 모듈만) | 아니오 — 웹은 대상 밖 |
| lint 규칙 | 있음 — `apps/web/eslint.config.mjs`, `npm run lint` | 회귀로 사용 |
| npm task | 있음 — `npm run test`(vitest jsdom), `npm run build`(타입 검사 포함) | test 는 신규 테스트 실행 수단, build 는 회귀 |
| CI job | 있음 — `.github/workflows/quality-gate.yml` 웹 잡: `npm ci`·lint·test·audit | 예 — 신규 vitest 가 CI 에서 돈다 |
| 기존 테스트 | 있음 — `boxChartData.test.ts`(폴링·창 슬라이드 17건), `syncVisibleRange.test.ts`(가짜 timeScale), `boxSeries.*.test.ts`(결손 투명 점·앵커), `boxChartStates.test.tsx`, `noHexColors.test.ts` | 회귀. 과거 미로딩 시 창 슬라이드 동작은 `boxChartData.test.ts` 가 지킨다 |

## 수용기준

| # | 수용기준 (관찰 가능) | 근거 | 출처 | 티어 | 검증 수단 | 검증 명령 | 통과 조건 |
|---|---|---|---|---|---|---|---|
| AC1 | `prependRows(기존 [11-02 05:00Z, 11-02 06:00Z], 과거 [10-31 05:00Z, 11-02 05:00Z(경계 중복)])` 가 `[10-31 05:00Z, 11-02 05:00Z(기존 행), 11-02 06:00Z]` 를 낸다(오름차순·중복 없음, 과거 0행이면 기존 그대로). `mergeBoxRange(이전 {boxes:[11-02, 11-03], missing:[11-04]}, 새 {boxes:[10-31], missing:[11-01, 11-02]}, '2026-10-31', '2026-11-03')` 가 boxes `[10-31, 11-03]`, missingDates `[11-01, 11-02, 11-04]` 를 낸다 — 요청 구간 안 날짜는 새 응답이 이기고(11-02 박스 → 결손) 밖 날짜는 이전 것이 남는다, 날짜 오름차순·중복 없음 | H5·H6, 이슈 수용 기준 1 | `요구` | T1 | `신규테스트` `src/lib/box/boxChartData.merge.test.ts` | `npm --prefix apps/web run test -- src/lib/box/boxChartData.merge.test.ts` | exit 0 |
| AC2 | 과거를 불러온 스냅숏(`historyLoaded: true`, `windowFrom: 2026-10-03T05:00Z`, 첫 행 10-03 05:00Z, 박스 `2026-10-03` 포함)으로 `loadBoxChart('1h', 2026-12-02T05:37:12Z, prev)` 를 1회 부르면 결과의 첫 행이 여전히 10-03 05:00Z 이고 `range.boxes` 에 `2026-10-03` 이 남으며 과거 필드(`windowFrom`·`historyLoaded`·`historyEnd`·`historyError`)가 그대로다. 이때 박스 요청은 `('2026-11-02', '2026-12-03')` 이다(60일 한도 안). 과거를 안 불렀으면(`historyLoaded: false`) 창 시작 이전 행은 지금처럼 버린다. **이 테스트는 변경 전 코드에서 첫 행 단정으로 실패한다** | H4·H5, 이슈 수용 기준 2 "폴링 공존" | `요구` | T1 | `신규테스트` `src/lib/box/boxChartData.poll.test.ts` | `npm --prefix apps/web run test -- src/lib/box/boxChartData.poll.test.ts` | exit 0 |
| AC3 | `loadBoxHistory` 가 1시간봉 `windowFrom 2026-11-02T05:00Z` 에서 집계 `('1h', 2026-10-03T05:00Z, 2026-11-02T05:00Z)`·박스 `('2026-10-03', '2026-11-03')` 를 요청하고 성공하면 `windowFrom: 2026-10-03T05:00Z`, `historyLoaded: true` 를 낸다. 1분봉은 24시간 덩어리다. 요청 `from` 이 상한(1시간봉 365일·1분봉 7일 전)보다 앞이면 상한으로 당기고 `historyEnd: true`. 집계 0행이면 `historyEnd: true` 이고 행·박스·`windowFrom` 이 그대로다. 집계 또는 박스 하나라도 실패하면 행·박스가 그대로이고 `historyError: true`, 다음 성공에서 `false` | H1·H2·H3, 이슈 요구 "끝 판정·상한" | `요구` | T1 | `신규테스트` `src/lib/box/boxChartData.history.test.ts` | `npm --prefix apps/web run test -- src/lib/box/boxChartData.history.test.ts` | exit 0 |
| AC4 | `BoxChartSession`(가짜 deps): (a) 집계 0행으로 끝난 뒤 `loadHistory()` 를 다시 부르면 집계 fetch 0회. (b) 과거 조회가 진행 중일 때 두 번째 `loadHistory()` 는 fetch 없이 `null`(집계 과거 fetch 1회). (c) 과거 조회 중 `switchInterval('1m')` 하면 늦게 온 응답은 버려지고(`null`) 스냅숏은 비어 있다. (d) 과거 조회가 진행 중일 때 시작한 `poll()` 은 과거 조회가 끝난 뒤 실행되어 결과에 과거 첫 행이 남는다. (e) 과거 조회 실패 뒤 다음 `loadHistory()` 는 같은 구간을 다시 fetch 한다. (f) 1시간봉에서 과거를 불러오고 끝(`historyEnd`)에 닿은 뒤 `switchInterval('1m')` → `poll()` 하면 스냅숏이 1분봉 창 시작 `windowFrom`·`historyLoaded: false`·`historyEnd: false`·`historyError: false` 이고 1시간봉 과거 행이 없으며, 이어서 `loadHistory()` 가 1분봉 덩어리를 fetch 한다 | H7, 이슈 수용 기준 3 "끝 판정·가드", (f) 조율 세션 승인 조건 2 | `요구`·`리뷰`(f) | T1 | `신규테스트` `src/lib/box/boxChartSession.test.ts` | `npm --prefix apps/web run test -- src/lib/box/boxChartSession.test.ts` | exit 0 |
| AC5 | `prependedCount([t3,t4,t5], [t0,t1,t2,t3,t4,t5])` 는 3, 앞이 안 바뀌면 0(끝에만 붙어도 0). 가짜 timeScale 두 개에 `keepViewAfterPrepend(scales, {from: 2, to: 40}, 3)` 을 부르면 두 스케일 모두 `setVisibleLogicalRange({from: 5, to: 43})` 를 1회 받고, `n = 0` 이거나 `before` 가 null 이면 0회. **연쇄 방지**: 1시간봉 첫 로드(720점) 뒤 첫 화면 맞춤으로 가짜 timeScale 이 `{from: 0, to: 719}` 를 알리면, 트리거(`bindHistoryTrigger`, `from < 10`·300ms)·`BoxChartSession`·`prependedCount`·`keepViewAfterPrepend` 를 이어 붙인 흐름에서 과거 조회가 1회 일어나 범위가 `from ≥ 10` 으로 밀리고, 그 뒤 가짜 타이머를 충분히 흘려도 과거 집계 fetch 는 정확히 1회다 | H8·H9, 이슈 수용 기준 4 "위치 유지", 연쇄 방지 단정은 조율 세션 승인 조건 1 | `요구`·`리뷰`(연쇄 방지) | T1 | `신규테스트` `src/lib/chart/keepViewAfterPrepend.test.ts` | `npm --prefix apps/web run test -- src/lib/chart/keepViewAfterPrepend.test.ts` | exit 0 |
| AC6 | `boxHistoryNote(loading, error)` 가 진행 중이면 `과거 구간 불러오는 중`, 실패면 `과거 구간 불러오기 실패 — 왼쪽으로 다시 끌면 다시 시도합니다`, 둘 다 아니면 `null` 을 낸다(진행 중이 실패보다 우선) | H11, 이슈 요구 "로딩 중 표시·실패 문구"(D20) | `요구` | T1 | `신규테스트` `src/lib/box/boxHistoryNote.test.ts` | `npm --prefix apps/web run test -- src/lib/box/boxHistoryNote.test.ts` | exit 0 |
| AC7 | 로컬 api 실데이터(별도 포트)로 `/box` 1시간봉을 왼쪽으로 끌어 10월(박스선·음영 보임)과 9월(박스 없음 구간, 박스선·음영 없음)까지 이어지는 다크·라이트 PNG, 끈 뒤 두 패널의 같은 시각이 같은 x 에 있다. 과거 날짜 위 크로스헤어 툴팁이 그 날 P30·P50·P80(10월) 또는 `박스 없음`(9월)을 보인다. 60초 폴링 1회 뒤에도 과거 구간이 남은 캡처 1장 | 이슈 수용 기준 5(사람 확인) | `요구` | T4 | 사람 육안(조율 세션) | headless Chromium 캡처 PNG(경로는 확인 요청에) | 조율 세션 확인 회신 |

**기준 개수**: 7개

**티어 강등 사유**

- AC7 → T4: 이슈가 사람 확인을 요구한다. jsdom 은 canvas 를 그리지 않아 실제 끌기·그림을 자동 단정할 수 없다. 합치기·가드·위치 계산은 AC1~AC5 가 T1 으로 지킨다.

## 회귀 방어선 (RED 면제)

| 명령 | 통과 조건 |
|---|---|
| `npm --prefix apps/web run lint` | exit 0 |
| `npm --prefix apps/web run test` | exit 0 (기존 `boxChartData.test.ts` 창 슬라이드 포함) |
| `npm --prefix apps/web run build` | exit 0 |

## 검사 산출물

해당 없음(신규스크립트 없음).

## 증거 로그

(구현 중 RED·GREEN 로그를 붙인다)
