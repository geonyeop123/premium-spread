# 개발자 이해문서 — feat: #181 박스 화면 과거 구간 불러오기 — 왼쪽 끝으로 끌면 30일씩

- PR/MR: https://github.com/geonyeop123/premium-spread/pull/182
- 브랜치: feat/issue-181-box-history-load ← dev
- 작성: 2026-12-02 · 문맥: warm

## 1. TL;DR

- `/box` 김프 패널을 왼쪽 끝 가까이(visible logical `from < 10`, 300ms) 끌면 과거 구간을 더 받아 앞에 붙입니다. 한 덩어리는 1시간봉 30일, 1분봉 24시간이고, 상한은 1시간봉 365일, 1분봉 7일입니다.
- 폴링(60초·10초)이 불러온 과거 행과 박스를 자르지 않습니다. 폴링과 과거 조회는 `BoxChartSession` 하나가 한 줄로 직렬화합니다.
- 앞에 붙인 점 수만큼 두 패널(김프·환율) logical range 를 같이 밀어 보던 자리를 지킵니다. 과거 결손 날(박스 없음)에는 기존 CR2 규칙이 그대로 적용됩니다.

## 2. 왜

- #174 박스 화면은 1시간봉 최근 30일과 1분봉 최근 24시간만 한 번 받았습니다. 그 뒤로는 폴링으로 끝부분만 갱신했습니다. 왼쪽으로 끌어도 11월 한 달만 보였습니다. 로컬 DB 에는 시간봉이 9월부터, 박스 기준선이 10월부터 있습니다.
- 가장 큰 위험은 폴링이었습니다. `loadBoxChart` 는 폴링마다 창(`now - 30일`) 밖 행을 버리고, 박스 구간도 통째로 갈아 끼웠습니다. 과거를 붙여도 1분 안에 사라졌을 것입니다.
- 제약은 다음과 같습니다.
  - API·DB 변경은 하지 않습니다. 집계 API 한도는 1h 30일, 1m 24시간이고, 서버가 `from` 을 `to - 한도` 로 자릅니다. 박스 API 한도는 60일입니다.
  - 대시보드 차트 동작은 바꾸지 않습니다.
  - #174 의 두 패널 logical 동기화 전제(패널 시각 합집합이 같음, `timeAnchor`)와 결손 날 투명 점 규칙(CR2)을 유지합니다.

## 3. 무엇을 바꿨나

| 파일 | 변경 |
|---|---|
| `apps/web/src/lib/box/boxChartData.ts` | `BoxChartData` 에 `windowFrom`·`historyLoaded`·`historyEnd`·`historyError` 추가. `loadBoxHistory`(덩어리 조회), `prependRows`·`mergeBoxRange`(합치기) 추가. `loadBoxChart` 는 과거를 불렀으면 `windowFrom` 으로 자르고, 박스는 날짜별로 합칩니다 |
| `apps/web/src/lib/box/boxChartSession.ts` (새) | 스냅숏·간격 세대·과거 진행 중 표시를 들고, poll·loadHistory 를 promise 큐 하나로 직렬화합니다. 가드: 진행 중, 끝, 간격 전환 |
| `apps/web/src/lib/chart/keepViewAfterPrepend.ts` (새) | `prependedCount`·`keepViewAfterPrepend`(위치 유지), `bindHistoryTrigger`(왼쪽 끝 트리거, 발화 때 범위 재확인) |
| `apps/web/src/lib/chart/boxSeries.ts` | `missingAt`: 보이는 오른쪽 끝 날이 결손인지 판정합니다. CR2 `lastIsMissing` 을 보이는 범위로 넓힌 것입니다 |
| `apps/web/src/lib/chart/boxLineOptions.ts` | `boxLineTitle` 추가. 라벨을 끌 때 제목도 비웁니다 |
| `apps/web/src/lib/box/boxChartStates.ts` | `boxHistoryNote`: 과거 조회 중·실패 문구 |
| `apps/web/src/components/BoxChart.tsx` | 세션 사용, 트리거 연결, 그리기 전후 위치 유지, 보이는 범위에 따른 박스선 라벨 on/off, 김프 패널 왼쪽 아래 상태 오버레이 |
| 테스트 | `boxChartData.{merge,poll,history}.test.ts`, `boxChartSession.test.ts`, `keepViewAfterPrepend.test.ts`, `boxHistoryNote.test.ts`, `boxSeries.labels.test.ts` 새로 추가. 기존 픽스처에는 과거 필드를 추가했습니다 |

## 4. 설계

폴링과 과거 조회가 같은 스냅숏을 고치므로 직렬화가 핵심입니다. 과거 조회가 끝나기 전에 시작한 폴링은 과거가 붙은 뒤의 스냅숏으로 계산합니다.

```mermaid
sequenceDiagram
  participant C as BoxChart
  participant S as BoxChartSession(큐)
  participant D as boxChartData
  participant A as API
  C->>S: loadHistory() (from < 10, 300ms)
  S->>D: loadBoxHistory(snapshot)
  D->>A: 집계 [windowFrom-30d, windowFrom) + 박스 날짜
  Note over C,S: 이 사이 60초 폴링 도착 → 큐 뒤에서 대기
  A-->>D: 행·박스
  D-->>S: prependRows·mergeBoxRange, windowFrom 앞으로
  S-->>C: historyVersion++ → 다시 그리기
  S->>D: loadBoxChart(과거 붙은 snapshot)
  D->>A: 최근 3시간 + 최근 30일 박스
  D-->>S: windowFrom 으로 자름(과거 유지), 박스 날짜별 합침
```

그리기 한 번(`BoxChart` 의 data effect)은 다음 순서로 진행합니다.

```mermaid
flowchart TD
  A[그리기 전 김프 패널 logical range 읽기] --> B[김프·환율·박스선 5줄·앵커 setData]
  B --> C[패널 시각 합집합 = timeAnchor]
  C --> D{이전 첫 시각보다 앞에 생긴 점 N}
  D -- N > 0 --> E[두 패널 모두 from+N, to+N]
  D -- 0 --> F[그대로]
  E --> G[보이는 오른쪽 끝 날 결손이면 박스선 라벨 값·제목 끄기]
  F --> G
```

## 5. 주요 결정과 버린 대안

- **덩어리 = API 한도(30일·24시간)**: 한도를 넘게 요청하면 서버가 `from` 을 잘라 중간이 빕니다. 기간 선택 버튼(30/60/90일)은 이슈에서 제외했습니다.
- **집계·박스 중 하나라도 실패하면 아무것도 붙이지 않음**: 집계만 붙으면 박스가 있는 과거 날이 "박스 없음"으로 그려집니다. 실패하면 `historyError` 로 문구를 띄우고, 다음 트리거에서 같은 구간을 다시 받습니다. 들고 있는 박스 구간이 아예 없을 때(박스 조회 실패 상태)도 붙이지 않습니다. 과거 박스만 있으면 마지막 과거 날 박스가 최근까지 늘어나기 때문입니다(리뷰 반영).
- **끝 판정 = "기존 첫 행보다 이른 행 0개" 또는 상한**: 서버는 `to` 를 `truncate(to)+1단위` 로 바꿔 경계 행을 함께 돌려줍니다. 그래서 "0행이면 끝"으로 판정하면 한 덩어리 늦게 끝납니다(리뷰 반영). 알려진 한계도 있습니다. 데이터 공백이 30일 넘게 이어지면 실제 끝이 아니어도 끝으로 봅니다.
- **폴링 자르기 기준**: 과거를 안 불렀으면 지금처럼 창 시작으로 잘라 창이 시간과 함께 밀립니다. 과거를 불렀으면 `windowFrom` 으로 자릅니다. 폴링의 박스 요청은 늘리지 않고 최근 30일 그대로 두고 `mergeBoxRange` 로 합칩니다. 요청 구간을 과거까지 넓히면 박스 API 60일 한도를 넘습니다.
- **창보다 오래 잠든 뒤에는 과거를 버림**: 과거를 부른 상태에서 1분봉 탭이 24시간 넘게 잠들면, 최근 구간만 받아서는 `[옛 끝, 창 시작)` 이 영구히 빕니다. 그래서 마지막 행이 창 시작보다 이르면 처음부터 다시 받습니다(리뷰 반영).
- **세션 직렬화(버린 대안: 컴포넌트 ref 와 세대 카운터만 쓰기)**: 직렬화하지 않으면 과거를 붙이기 전 스냅숏으로 계산한 폴링 결과가 과거를 덮습니다. 가드(진행 중·끝·간격 전환)도 React 밖에 있어야 가짜 deps 로 테스트할 수 있습니다. 간격을 바꾸면 큐를 새로 시작하고, 이전 세대의 대기 작업은 fetch 없이 끝냅니다(리뷰 반영).
- **화면은 세션 스냅숏만 그린다**: `usePolling` 은 key 가 바뀐 직후 잠깐 이전 key 의 값을 돌려줄 수 있습니다. 예를 들어 1시간 → 1분 → (1분 첫 폴링 전) 1시간으로 바꾸면 그렇게 됩니다. 처음에는 `session.snapshot ?? polled` 로 썼는데, 이 경로로 이전 데이터가 첫 화면 맞춤을 소모했고 과거 조회가 연쇄될 수 있었습니다(리뷰 반영).
- **위치 유지는 직접 계산(버린 대안: 라이브러리 rightOffset 유지에 기대기)**: lightweight-charts 5.3 도 앞에 붙이면 rightOffset 을 유지해 같은 +N 이 됩니다. 그래도 결정적으로 단정할 수 있도록 직접 `{from+N, to+N}` 을 넣습니다. 값이 같아 `syncVisibleRange` echo 가드와 충돌하지 않습니다.
- **트리거가 발화할 때 범위를 다시 확인**: 다시 그릴 때 라이브러리가 옛 범위(`from < 10`)를 한 번 더 알릴 수 있습니다. 발화 시점의 현재 범위가 위치 유지로 밀려 있으면 트리거하지 않습니다. 연쇄 방지 테스트가 이것을 단정합니다(조율 세션 승인 조건).
- **첫 화면 선조회(O1=A)**: 첫 데이터를 전체 폭에 맞추면 `from ≈ 0` 이라 열자마자 한 덩어리를 미리 받습니다. 대시보드도 같습니다.
- **박스선 라벨을 보이는 범위로 판정(캡처 실측에서 발견)**: lightweight-charts 는 축 라벨에 보이는 마지막 점 값을 씁니다. 9월만 보이면 투명 점에 넣어 둔 10-01 박스 값이 라벨로 나왔습니다. `lastValueVisible: false` 여도 `title` 상자는 남으므로 제목도 비웁니다.

## 6. 동작 확인 방법

```bash
# Node 24 필요(engines ^24.15.0)
npm --prefix apps/web run test     # 30 files / 223 tests
npm --prefix apps/web run lint
npm --prefix apps/web run build

# DoD 수용기준별 단일 명령
npm --prefix apps/web run test -- src/lib/box/boxChartData.merge.test.ts     # AC1 합치기
npm --prefix apps/web run test -- src/lib/box/boxChartData.poll.test.ts      # AC2 폴링 공존(변경 전 코드에서 실패하는 판별 테스트)
npm --prefix apps/web run test -- src/lib/box/boxChartData.history.test.ts   # AC3 덩어리·상한·끝·실패
npm --prefix apps/web run test -- src/lib/box/boxChartSession.test.ts        # AC4 직렬화·가드·간격 전환
npm --prefix apps/web run test -- src/lib/chart/keepViewAfterPrepend.test.ts # AC5 위치 유지·연쇄 방지
npm --prefix apps/web run test -- src/lib/box/boxHistoryNote.test.ts         # AC6 상태 문구
npm --prefix apps/web run test -- src/lib/chart/boxSeries.labels.test.ts     # 과거 결손 구간 라벨
```

화면 확인(AC7)은 로컬 실데이터로 했습니다.

1. api 를 다른 포트로 띄웁니다: `--server.port=18080 --management.server.port=19080 --spring.flyway.enabled=false --auth.cors.allowed-origins=http://localhost:3181`
2. web 을 띄웁니다: `NEXT_PUBLIC_API_URL=http://localhost:18080/api/v1 npx next dev -p 3181`
3. `/box` 1시간봉에서 김프 패널을 오른쪽으로 끕니다. 10월에 박스선·음영이 나오고, 9월은 박스 없이 이어집니다.
4. 9월 툴팁이 `박스 없음` 이고, 두 패널 크로스헤어가 같은 x 에 있는지 봅니다.
5. 65초 기다려 폴링 뒤에도 과거가 남는지 봅니다.

## 7. 후속·리스크·함정

- **크게 축소한 상태**: 한 덩어리를 붙여도 `from < 10` 이 남으면 300ms 간격으로 계속 받습니다. 상한(365일·7일)에서 멈춥니다. 대시보드와 같은 의미라 그대로 둡니다. 연쇄 방지 단정은 `N ≥ 10 - from` 인 보통 배율을 전제로 합니다.
- **데이터 공백**: 덩어리 전체가 공백이면 실제 끝이 아니어도 끝으로 봅니다(design 알려진 한계).
- **성능**: 1시간봉 365일은 김프 약 8,760점, 박스선 5줄 × 365점, 앵커입니다. 폴링마다 전체 `setData` 를 합니다. 캡처 때 끌기에서 문제는 보이지 않았지만 수치로 재지는 않았습니다.
- **기존 동작(범위 밖)**: 김프 계열 최신값 점선 가격선은 과거 화면에서도 가로로 보입니다. #174·대시보드와 같습니다.
- **함정**: `usePolling` 의 `data` 를 그대로 그리지 마세요. 과거를 붙인 최신 상태는 `session.snapshot` 에 있습니다. 과거를 붙여도 `polled` 참조는 그대로이므로 `historyVersion` 으로 다시 그립니다.
