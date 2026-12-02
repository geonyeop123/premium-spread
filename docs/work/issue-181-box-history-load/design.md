# #181 박스 화면 과거 구간 불러오기 — 설계

- 이슈: https://github.com/geonyeop123/premium-spread/issues/181
- 상위 설계: `docs/work/kimp-box-chart-ui/design.md` D15·D17·D20, #174 산출물 `docs/work/issue-174-web-box-screen/` (I3 `timeAnchor`, CR2 결손 투명 점)
- 범위: `apps/web` 만. API·DB 변경 없음. 대시보드 차트·오늘 박스 표 동작은 그대로 둔다.

## 결정

| ID | 결정 | 근거 |
|---|---|---|
| H1 | 덩어리: 1시간봉 30일, 1분봉 24시간. 요청은 `[to - 덩어리, to)`, `to` = 지금 들고 있는 데이터의 시작(`windowFrom`). 상한은 1시간봉 365일, 1분봉 7일 전(봉 단위로 내림). `from` 이 상한보다 앞이면 상한으로 당긴다 | 집계 API 한도(`PremiumService.MAX_RANGE` 1h 30일·1m 24시간)를 넘으면 서버가 `from` 을 잘라 빈 구간이 생긴다. 상한은 이슈 요구 |
| H2 | 덩어리마다 집계와 박스 구간(`kstBoxDateRange(from, to)`, 최대 32일 → 박스 API 60일 한도 안)을 함께 받는다. **둘 중 하나라도 실패하면 아무것도 붙이지 않고** `historyError` 를 켠다. 들고 있는 박스 구간이 없으면(박스 조회 실패 상태) 조회하지 않고 `historyError` — 과거 박스만 붙으면 마지막 과거 날 박스가 최근까지 늘어난다(리뷰 반영). 다음 트리거에서 같은 덩어리를 다시 받는다 | 집계만 붙고 박스가 빠지면 박스가 있는 과거 날이 "박스 없음"으로 그려진다. 반쯤 붙은 상태를 만들지 않는다 |
| H3 | 끝 판정: 받은 집계에 기존 첫 행보다 이른 행이 없거나(0행 포함 — 서버가 `to` 버킷 경계 행을 함께 돌려주므로, 리뷰 반영) 요청 `from` 이 상한에 닿았으면 `historyEnd` 를 켜고, 그 간격에서는 더 조회하지 않는다. 끝일 때는 행·박스·`windowFrom` 을 바꾸지 않고 이전 실패 표시를 끈다 | 이슈 요구 "무한 재시도 금지" |
| H4 | (리뷰 반영) 과거를 불렀어도 마지막 행이 창 시작보다 이르면(창보다 오래 잠듦) 과거를 버리고 창 전체를 다시 받는다 — 최근 구간만 받으면 중간이 영영 빈다. `BoxChartData` 에 `windowFrom`(행이 덮는 구간 시작, ISO), `historyLoaded`, `historyEnd`, `historyError` 를 더한다. 폴링은 `historyLoaded` 가 false 이면 지금처럼 창 시작(`now - windowMs`)으로 자르고, true 이면 `windowFrom` 으로 자른다(과거 행을 버리지 않는다). 과거 필드는 폴링이 그대로 넘긴다 | 이슈의 핵심 위험 "폴링마다 창 밖 행을 버린다". 과거를 안 불렀을 때의 기존 동작(창 슬라이드)은 그대로 둔다 |
| H5 | 박스 구간 합치기 `mergeBoxRange(prev, incoming, from, to)`: 요청한 날짜 구간 `[from, to)` 안의 날짜는 새 응답(박스 또는 결손)으로 갈아 끼우고, 밖의 날짜는 이전 것을 둔다. `boxes`·`missingDates` 를 날짜 오름차순·중복 없이 다시 만든다. 폴링도 이 함수로 합친다(폴링 요청은 지금처럼 최근 30일 — 60일 한도를 넘지 않는다). 폴링은 합친 뒤 자르는 시각의 KST 날짜보다 이른 날짜를 버린다 | 지금 폴링은 박스 구간을 통째로 바꿔 과거 박스가 1분 안에 사라진다. 요청을 넓히면 60일 한도를 넘는다 |
| H6 | 행 합치기 `prependRows(existing, incoming)`: `incoming` 중 기존 첫 행 시각보다 이른 행만 앞에 붙인다(경계 행 중복 제거, 오름차순 유지) | 요청 `to` 가 기존 첫 행 시각과 같아 API 가 그 행을 같이 돌려줄 수 있다 |
| H7 | `BoxChartSession`(lib/box, React 없음)이 스냅숏·세대·진행 중 표시를 들고 폴링과 과거 조회를 **한 줄로 직렬화**한다. `poll()` 과 `loadHistory()` 는 앞 작업이 끝난 뒤의 최신 스냅숏으로 시작한다. `loadHistory()` 는 과거 조회가 진행 중이거나 끝에 닿았거나 데이터가 없으면 fetch 없이 `null`. `switchInterval()` 은 세대를 올리고 스냅숏을 비우고 줄을 새로 시작한다. 세대가 바뀐 뒤 끝난 응답은 버리고, 차례가 온 이전 세대 작업은 fetch 하지 않는다(리뷰 반영). 화면은 세션 스냅숏만 그린다 — usePolling 이 간격 전환 직후 이전 key 값을 돌려줘도 쓰지 않는다 | 직렬화하지 않으면 폴링이 과거를 붙이기 전 스냅숏으로 계산한 결과로 과거를 덮는다(같은 위험의 경쟁 조건판). 가드를 가짜 deps 로 테스트하려면 React 밖에 있어야 한다 |
| H8 | 트리거는 대시보드와 같다: 김프 패널 visible logical range `from < 10` 이면 300ms debounce 뒤 `loadHistory()`. 첫 화면을 데이터 전체로 맞추면 `from ≈ 0` 이라 열자마자 한 덩어리를 미리 받는다(대시보드도 같다) | 이슈 요구 "대시보드와 같은 기준" |
| H9 | 화면 위치 유지: 다시 그리기 전에 김프 패널 visible logical range 를 읽어 두고, 패널 시각 합집합(`timeAnchor` 결과)에서 이전 첫 시각보다 앞에 생긴 점 수 N 을 센다. N > 0 이면 두 패널 모두 `{from + N, to + N}` 으로 둔다. 순수 함수 `prependedCount(prevTimes, nextTimes)`·`keepViewAfterPrepend(scales, before, n)`. 트리거 구독·debounce 는 `bindHistoryTrigger(scale, onTrigger)` 로 빼서 연쇄(위치 유지 실패 → 365일까지 연달아 조회)가 없음을 가짜 timeScale 로 단정한다 | 라이브러리의 rightOffset 유지에 기대지 않고 결정적으로 맞춘다. 두 패널 시각 합집합이 같다는 #174 I3 전제를 과거 구간에서도 그대로 쓴다(김프·박스선·환율·앵커를 전체 데이터로 다시 그린다) |
| H10 | 과거 구간도 `toBoxOverlay`·`timeAnchor`·`boxAt` 을 전체 데이터에 그대로 쓴다. 과거 날짜에 박스가 없으면 박스 API 가 그 날을 `missingDates` 로 주므로 기존 결손 규칙(CR2 투명 점, 음영 없음, 툴팁 "박스 없음")이 적용된다 | 새 그리기 규칙을 만들지 않는다 |
| H11 | 상태 표시: 과거 조회 중이면 김프 패널 안 왼쪽 아래에 `과거 구간 불러오는 중`, 실패면 `과거 구간 불러오기 실패 — 왼쪽으로 다시 끌면 다시 시도합니다`. 절대 위치 오버레이라 차트 높이가 바뀌지 않는다. 문구 선택은 순수 함수 `boxHistoryNote(loading, error)` | D20 |

## 바뀌는 파일

- `apps/web/src/lib/box/boxChartData.ts` — `BoxChartData` 필드, `loadBoxChart` 의 자르기·박스 합치기, `loadBoxHistory`, `mergeBoxRange`, `prependRows`, `BOX_INTERVALS` 에 `chunkMs`·`historyMaxMs`
- `apps/web/src/lib/box/boxChartSession.ts` (새) — H7
- `apps/web/src/lib/chart/keepViewAfterPrepend.ts` (새) — H9
- `apps/web/src/lib/box/boxChartStates.ts` — `boxHistoryNote`
- `apps/web/src/components/BoxChart.tsx` — 세션 사용, 트리거, 위치 유지, 상태 표시

## 알려진 한계

- 30일(1분봉 24시간) 덩어리가 데이터 공백 때문에 0행이면 실제 끝이 아니어도 `historyEnd` 가 되어 그보다 과거를 더 받지 않는다. 지금 로컬·운영 데이터에는 그런 공백이 없어 그대로 둔다(조율 세션 승인 참고 사항).

## 위험

- 1시간봉 365일이면 김프 점 약 8,760개 + 박스선 5줄 × 365점 + 앵커. 매 폴링(60초)마다 전체 `setData` — lightweight-charts 기준 가볍다. 캡처 때 끌기가 끊기지 않는지 본다.
- 1분봉은 덩어리 1,440점, 상한 7일(약 10,080점).
