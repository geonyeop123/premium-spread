# 내 포지션 카드와 거래통계 화면 — 설계

이슈 [#201](https://github.com/geonyeop123/premium-spread/issues/201) · 상위 #196 wave 2 · 선행 #198(머지됨).
결정 요약은 `docs/work/web-screen-restructure/README.md` §대시보드 › 내 포지션 카드, §거래통계, 시안 `mockups/dashboard.html`(A안
보유 중·보유 없음), `mockups/stats.html`(② 거래통계). 이슈 본문 "정해진 것"은 사용자 결정이다. 여기에는 그 결정을 코드로 옮길 때
이 세션이 정한 것만 적는다. API 응답 형태는 `docs/work/issue-198-account-live-position/design.md` D7 과 `http/api/account-pnl.http`.

## 트랙

**M** — web 새 파일만(약 12개, 300줄 초과). API·스키마·인증·금액 계산 변경 없음(세 막대 값과 순손익은 API 가 준 값을 그대로 보인다).

## 범위

새 파일만 만든다. 대시보드에 카드를 붙이는 것과 헤더 메뉴(`/stats`)는 wave 3(#202)이다.

| 파일 | 내용 |
|---|---|
| `apps/web/src/lib/account/accountLiveApi.ts` | `/account-pnl/live`·`/live/series` 응답 타입과 `fetchAccountLive`·`fetchAccountLiveSeries` |
| `apps/web/src/lib/account/useAccountLive.ts` | `/live` 60초 폴링 + owner 판정 훅(카드·현재 탭 공용, 리뷰 반영) |
| `apps/web/src/lib/account/liveFixtures.ts` | 테스트·화면 확인용 응답 예시(시안 값). 앱 코드는 import 하지 않는다 |
| `apps/web/src/lib/account/positionView.ts` | 순수 함수: 막대 배치, 보유 기간, 헤지·이벤트 문구, 상태(실시간/지연/갱신 실패), 숫자 표기, 카드·현재 탭 표시 모델 |
| `apps/web/src/components/position/PositionCard.tsx` | `PositionCardView`(props 만으로 그림) + `PositionCard`(로그인·owner 판정·60초 폴링) |
| `apps/web/src/components/position/LegBars.tsx` | 빗썸/바이낸스/비용 3줄 막대(카드 두 상태가 같이 쓴다) |
| `apps/web/src/components/stats/StatsCurrent.tsx` | 거래통계 › 현재. `StatsCurrentView` + `StatsCurrent`(로그인·owner 판정·60초 폴링) |
| `apps/web/src/components/stats/NetPnlChart.tsx` | 순손익 추이 선 차트(lightweight-charts) |
| `apps/web/src/components/stats/StatsTabs.tsx` | 현재·기록 탭(`components/ui/tabs.tsx`) |
| `apps/web/src/app/stats/layout.tsx`, `page.tsx`, `history/page.tsx` | 탭 + 현재 / `PnlScreen` |
| 테스트 | `lib/account/positionView.test.ts`, `components/position/PositionCard.test.tsx`, `components/stats/StatsCurrent.test.tsx`, `components/stats/StatsTabs.test.tsx` |

`PnlScreen`(`components/pnl`), `lib/pnl/usePnlAccess.ts`(`usePnlAccess`·`reportPnlAccess`), `lib/pnl/pnlView.ts`(`formatSignedKrw`·`formatKstDateTime`),
`lib/pnl/pnlApi.ts`(`fetchPnlSummary`), `lib/format.ts`, `lib/usePolling.ts`, `lib/chart/*`, `components/chart/*`는 import 만 한다.
`Header.tsx`·`app/page.tsx`·`app/pnl/**`·`components/pnl/*`·차트·김프 카드 파일·`lib/format.ts`·`StatTile.tsx`·`globals.css`는 고치지 않는다.

## 결정

**D1 데이터.** 카드와 현재 탭은 `GET /account-pnl/live` 를 **60초**마다 읽는다(`usePolling`, #198 D1 예상 주기). 보유 없음 카드의
누적 확정 손익·시드 대비 %는 `GET /account-pnl/summary`(`confirmedTotalKrw`·`returnPercent`)를 `state=FLAT` 일 때만 60초마다 읽는다.
현재 탭의 추이는 `state=HOLDING` 일 때만 `GET /live/series`(파라미터 없이 = 진입 이후, 서버가 최대 1440점으로 줄인다)를 같은 60초로 읽고,
key 에 `episodeId` 를 넣어 포지션이 바뀌면 비운다. 기록 탭은 `PnlScreen` 이 열 때 한 번 읽는다(지금 동작 그대로).
"60초 갱신은 이 탭에서만"은 거래통계 두 탭 중 현재 탭만 주기 갱신한다는 뜻으로 읽었다. 카드도 60초 갱신한다(Q1 승인: 기록 탭은 열 때 한 번만 읽는다는 뜻).

**D2 접근(owner 판정) — `/pnl` 관례.** 존재를 노출하지 않는 404 가 owner 판정이다(`usePnlAccess` 와 같은 규칙).
- 거래통계 › 현재: 비로그인 → "로그인이 필요합니다" + 로그인 링크(API 를 부르지 않는다). `/live` 404 → "볼 수 없는 화면입니다"(PnlScreen 404 문구 그대로)
  만 보이고 금액 요소가 없다. 판정 결과를 `reportPnlAccess` 로 공용 캐시에 알린다.
- 탭(`StatsTabs`)은 `usePnlAccess() === 'owner'` 일 때만 보인다. 비 owner·비로그인은 탭 없이 각 탭 화면의 안내만 본다.
- 카드: 비로그인이면 아무것도 그리지 않고 API 를 부르지 않는다. `/live` 404 면 아무것도 그리지 않는다(README: 카드 자체가 없음).
- 404 가 확정되면 폴링 컴포넌트를 언마운트해 더 부르지 않는다(카드·현재 탭 공통). 언마운트 뒤 도착한 응답은 owner 판정을 보고하지 않는다(리뷰 반영).
  첫 응답 전에도 그리지 않는다(비 owner 화면에 빈 카드가 잠깐 보이지 않게).

**D3 상태 문구.** 화면이 판정하는 상태는 넷이다. 판정 함수는 데이터와 마지막 조회 실패 여부만 받는다(시계 무관).
| 조건 | 상태 | 표시 |
|---|---|---|
| 데이터 있음, 마지막 조회 성공, `observation.stale = false` | 실시간 | `status-ok` 점 |
| 데이터 있음, 마지막 조회 성공, `observation.stale = true` | 지연 | `status-warn` 점 + "지연" |
| 데이터 있음, 마지막 조회 실패(404 아님) | 갱신 실패 | `status-crit` 점 + "갱신 실패", 마지막 값은 그대로 |
| 데이터 없음, 조회 실패(404 아님) | 불러오기 실패 | 카드: owner 로 알려진 경우(`usePnlAccess`)만 "내 포지션을 불러오지 못함" 카드, 아니면 그리지 않음. 현재 탭: "불러올 수 없습니다 — 잠시 뒤 다시 시도해 주세요." |
지연 기준(180초)은 서버가 정한다(#198 `stale`). 보유 없음 응답에는 관측이 없어 지연이 없다.

**D4 카드 — 보유 중** (시안 `pos-hold`, 제목 없음, 텍스트를 늘리지 않는다).
1. 첫 줄: 순손익 `formatSignedKrw(netKrw)`(색 = 부호) + `formatSignedPercent(netPercent)`, 오른쪽 끝 상태 점 · 관측 시각(KST `HH:mm:ss`) · "거래통계 ›".
2. 한 줄: `보유 {기간} · 강제청산 {진행률}% · 헤지 {정상|미헤지|깨짐}`. 기간 = 지금 − `openedAt`(`n일 n시간` / `n시간 n분` / `n분`).
   진행률 = `risk.liquidationProgressPercent` 소수 1자리, 없으면 "—"(수동 모드·청산가 없음). 서버 값은 숏이 이익이면 음수라 0 아래는 0.0% 로 보인다(리뷰 반영). 헤지 색: 정상 `status-ok`, 미헤지 `status-warn`, 깨짐 `status-crit`.
3. 3줄 막대: 빗썸 `breakdown.koreaPnlKrw`, 바이낸스 `breakdown.foreignPnlKrw`, 비용 `breakdown.costKrw`. 막대 길이 = |값| / 셋 중 최대 |값|,
   색 = 부호(+ `up`, − `down`, 0 중립), 오른쪽에 부호 있는 금액. 세 값은 API 가 `cost = net − 빗썸 − 바이낸스`로 맞춰 주므로 합 = 순손익이다(#198 D4).
   화면은 더하거나 다시 계산하지 않고 받은 값을 그대로 보인다.
- `observation = null`(헤지 전 관측 없음): 첫 줄 순손익 자리에 "관측 대기", 둘째 줄은 기간·헤지만, 막대 없음.
- `breakdown = null`(V34 이전 관측): 막대 자리에 "거래소별 손익 없음" 한 줄.
- 카드 전체가 `/stats` 링크다.

**D5 카드 — 보유 없음** (시안 `pos-flat`).
1. 첫 줄: "보유 없음"(muted), 오른쪽 끝 "거래통계 ›".
2. 한 줄: `누적 확정 {formatSignedKrw(confirmedTotalKrw)} {formatSignedPercent(returnPercent)} · 마지막 정리 {MM/DD}`.
   summary 를 아직 못 받았으면 누적 부분을 빼고, `returnPercent = null`(시드 미설정)이면 %만 뺀다. `lastClosed = null` 이면 "정리 기록 없음".
3. 막대: 캡션 "마지막 정리 확정 손익" + `lastClosed` 의 `koreaKrw`·`foreignKrw`·`costKrw` 3줄(같은 막대 컴포넌트). 장부가 CONFIRMED 가 아니면
   (금액 null) 막대 대신 "마지막 정리 손익 {수동|미확정}" 한 줄.

**D6 거래통계 › 현재 — 보유 중** (시안 `st-now`, 카드 요약을 반복하지 않는다).
- 상태 줄: 상태 점 + 문구(D3) · "관측 {MM/DD HH:mm:ss}" · "60초 갱신".
- **순손익 추이** 패널: 제목 오른쪽에 `{점 수}점 · {bucketSeconds 를 분/시간으로} 간격`. 그 아래 한 줄 **"호가창 정리 기준 김프 진입 {entry}% → 현재 {current}% ({gap}%p)"**
  (`observation.premium`, 여기서만 보인다). 차트는 `points[].netKrw` 선(KST 축, `toKstChartTime`), 점이 없으면 `ChartPanelState empty`.
  series 조회만 실패하면 차트 자리에 "추이를 불러오지 못함", 받은 뒤 갱신만 실패하면 마지막 추이를 두고 머리에 "추이 갱신 실패".
  series 의 `episodeId` 가 표시 중인 건과 다르면(두 폴링 사이에 포지션이 바뀜) 받지 않은 것으로 본다(리뷰 반영).
- **양쪽 포지션** 표: 빗썸 현물(수량, 평균가, 정리 예상가, 손익 원) · 바이낸스 숏(−수량, 진입가, 정리 예상가, 손익 원 + 아래 USDT). 주석 "정리 예상가 = 호가창을 그 수량만큼 긁었을 때 평균가".
- **비용 반영**: gross(`grossKrw`), 진입 수수료 빗썸 / 바이낸스, 예상 정리 수수료 빗썸 / 바이낸스, 펀딩, 순손익(`netKrw`).
  수수료는 API 가 크기(양수)로 주므로 −로 보이고, 펀딩은 받은 돈이 +라 부호 그대로 보인다. `*Unrecovered` 면 그 칸은 "미확보".
- **바이낸스 위험**: 레버리지 · 마진(`ISOLATED` 격리, `CROSSED` 교차), 마크 가격, 강제청산가, 진행률(다음 알림 n%, 95% 넘으면 "마지막 단계 지남"), 증거금 · 유지증거금 USDT(금액이라 소수 2자리 `formatUsd`), 헤지 배지.
  `risk = null` → "바이낸스 위험 정보 없음(수동 입력 모드)". 개별 값 null 은 "—".
- **변경 이력 · 잔고**: 이벤트 최신순 `MM/DD HH:mm · {진입|늘림|줄임|조정|정리} · 빗썸 {수량} · 바이낸스 {부호 수량}`(헤지 안 된 이벤트는 "미헤지" 표시).
  아래 잔고 한 줄 `빗썸 {원} · 바이낸스 가용 {USDT} · USDT {원}`(`cash`, null 이면 줄 없음).
- `observation = null` → 패널 넷 대신 "아직 관측이 없습니다(헤지 전)" + 변경 이력 · 잔고. `breakdown = null` → 양쪽 포지션·비용 반영 자리에 "거래소별 손익 없음(이전 관측)".

**D7 거래통계 › 현재 — 보유 없음.** "보유 없음" + 마지막 정리 요약 패널: 보유 구간(`openedAt ~ closedAt`, KST), 장부 상태 배지(`settlementBadge` 관례 문구),
빗썸 · 바이낸스 · 비용 · 확정 손익(금액 null 이면 "—"). 최신 FLAT 관측이 있으면 "지금 다시 들어가면 김프 차이 {gap}%p (진입 {entry}% → 현재 {current}%)". 잔고 한 줄.
`lastClosed = null` → "정리 기록 없음".

**D8 탭.** `app/stats/layout.tsx` 가 `StatsTabs` + children. 탭은 `Tabs`(controlled `value` = 경로)·`TabsList variant="line"`·`TabsTrigger asChild` + `next/link`.
`/stats` → 현재, `/stats/history`(하위 경로 포함) → 기록. 기록 탭 페이지는 `<PnlScreen />` 그대로.

**D9 숫자 표기.** 원화 `formatSignedKrw`(pnlView)·`formatKrw`, 김프 `formatPercent`/`formatSignedPercentPoint`, 수량 최대 소수 8자리(뒤 0 제거),
USDT 가격 최대 소수 2자리, USDT 금액 소수 2자리(`formatUsd`, 부호는 반올림한 값으로 정해 `-0.00` 을 내지 않는다). 시각은 모두 KST(`toKstChartTime` 으로 보정한 UTC 필드 읽기 — 시스템 시간대 무관).
금액이 null 이면 "—"(`EMPTY_AMOUNT`). 새 표기 함수는 `positionView.ts` 에 둔다(`format.ts` 는 고치지 않는다).

**D10 색.** 있는 토큰만: 손익 `up`/`down`(`TONE_TEXT_CLASS`), 막대 바탕 `muted`, 막대 채움 `bg-up`/`bg-down`(불투명도 75%), 상태 `status-ok|warn|crit`.
hex·Tailwind 기본 팔레트 직기입 금지(기존 `noHexColors`·`noPaletteColors` 테스트가 새 파일에도 적용된다).

## 화면 확인(T3)

owner 로그인은 worker 가 할 수 없으므로, `PositionCardView`·`StatsCurrentView` 에 fixture 를 넣은 임시 페이지(커밋하지 않음)를 3213 포트 dev 서버로 띄워
headless Chrome 으로 캡처한다(보유 중 카드, 보유 없음 카드, 현재 탭 보유 중, 현재 탭 보유 없음). 비로그인 `/stats` 는 상시 api(8080) 를 읽기만 해서 캡처한다.
실계정 owner 화면 확인은 머지·재배포 뒤 코디네이터가 한다.

## 열린 결정 (해소)

- **Q1 대시보드 카드 갱신 주기** → 카드도 60초 갱신(사용자 승인, 코디네이터 회신 msg_5341a785043b). "60초 갱신은 이 탭에서만"은 기록 탭은 열 때 한 번만 읽는다는 뜻.
  백그라운드 탭 갱신 중지는 기존 화면 관례(`usePolling`)에 없어 넣지 않는다.
