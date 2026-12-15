# 개발자 이해문서 — feat: 대시보드 김프 카드 컴포넌트 (#200)

- PR/MR: https://github.com/geonyeop123/premium-spread/pull/203
- 브랜치: feat/issue-200-premium-card ← dev
- 작성: 2026-12-15 · 문맥: warm

## 1. TL;DR
대시보드 위쪽 숫자 칸 9개를 대신할 **김프 카드 컴포넌트 하나**를 새 파일로만 만들었다(페이지에는 아직 안 붙임 — #202).
현재 김프 큰 숫자, 진입 대비(`entryPremium` prop), 위치 배지, 상태 점, **박스 위치 가로 막대**(P30·P50·P80 눈금, 구역 색, ▼현재·▼진입, 양 끝 거리), 시세 한 줄을 그린다.
계산은 순수 함수(`lib/dashboard/premiumCard.ts`)에 모으고 컴포넌트는 그리기만 한다.

## 2. 왜
- 상위 #196 화면 개편: 같은 데이터가 대시보드와 `/box`에 두 번씩 나와 숫자 칸이 9개였다(`PremiumDisplay` 4 + `DashboardBoxTile` 1 + `BoxTodayTiles` 4). 사용자가 HTML 시안(A안)으로 "카드 하나 + 막대"를 정했다.
- 결정 원문: `feat/web-screen-restructure` 브랜치 `docs/work/web-screen-restructure/README.md` §김프 카드, 이슈 #200 "정해진 것".
- 제약: wave 1 병렬(#197·#198·#199)과 파일이 겹치면 안 돼서 **새 파일만** 만들고 `app/**`·`globals.css`·`boxApi.ts`·`format.ts` 등은 import만 한다. 진입 김프 데이터 연결은 wave 3.

## 3. 무엇을 바꿨나

| 파일 | 내용 |
|---|---|
| `apps/web/src/lib/dashboard/premiumCardApi.ts` | `GET /premiums/current/{symbol}` 응답 타입 `CurrentPremium` + `fetchCurrentPremium` |
| `apps/web/src/lib/dashboard/premiumCard.ts` | `premiumStatus`(실시간/지연/갱신 실패/불러올 수 없음), `zoneOf`·`positionBadge`("약 P25 · 진입 구간"), `boxGauge`(막대 범위·백분율·표식·라벨 배치), `entryComparison`, `marketLine` |
| `apps/web/src/components/dashboard/PremiumCard.tsx` | `PremiumCardView`(props만으로 그림) + `PremiumCard`(두 API 5초 폴링, 1초 시계) |
| 테스트 2개 | `premiumCard.test.ts`(24), `PremiumCard.test.tsx`(18) |

API·DB·런북 변경 없음.

## 4. 설계

```mermaid
flowchart LR
  A["GET /premiums/current/BTC<br/>(5초)"] -->|premiumRate·가격·환율·observedAt| V[PremiumCardView]
  B["GET /premiums/box/BTC/today<br/>(5초)"] -->|box 레벨·position 백분위| V
  C["useNow (1초)"] -->|now| V
  P["entryPremium prop<br/>(wave 3 에서 연결)"] --> V
  V --> S[premiumStatus → 상태 점]
  V --> Bd[positionBadge → 배지]
  V --> G["boxGauge(levels, rate, entry, 막대 폭 px)"]
  G --> R[눈금·구역·▼현재·▼진입·양 끝 거리]
```

막대 범위(design D4): `span = P80 − P30`(최소 0.1), 기본 `[P30 − 0.3·span, P80 + 0.3·span]`. 현재·진입이 끝에서 0.1·span 안쪽에 못 들어오면 넓히되 한쪽으로 span 까지만. 그 너머 표식은 0%/100%에 붙이고 `clamped: true`, 라벨은 실제 값.

## 5. 주요 결정과 버린 대안

| 결정 | 이유 | 버린 대안 |
|---|---|---|
| ▼현재·양 끝 거리·배지 구역은 **큰 숫자와 같은 값**(`/premiums/current`)으로 화면에서 계산 | 두 API를 따로 폴링하므로 API의 `distanceToEntry`를 쓰면 한 카드 안 숫자가 한 주기 동안 어긋날 수 있다. 위치 백분위만 박스 API 값 | 박스 API 거리·rate 그대로 사용 |
| 막대 범위는 P30~P80 주변, 넓혀도 한쪽 span 까지 | 사용자 결정(30일 최저·최고로 잡으면 박스가 한쪽에 몰림) + 박스 밖으로 멀리 나가도 표식이 사라지지 않게 | 30일 최저~최고 / 범위 고정 후 표식 숨김 |
| 경계값(= P30, = P80)은 박스 안 | 이슈 문구 "P30 미만 진입 구간 / P80 초과 정리 구간" | 이하/이상 포함 |
| 라벨 겹침은 **막대 폭(px)**으로 판정(DoD AC2 변경 요청, 사용자 승인) | 처음 정한 "위치 차 12%" 규칙은 폭 420에서 라벨끼리 겹쳤다. 표식 라벨은 밖으로 나가면 안쪽 정렬, 겹치면 ▼진입 라벨을 한 줄 위로. 눈금 라벨은 겹치면 이름만 → P50 라벨 생략 → (P30=P80) P80 하나만 | 퍼센트 기준 좌우 벌리기, 겹칠 때 ▼진입을 막대 아래(▲)로 |
| ▼진입 색 `status-warn` | 시안의 노랑에 해당하는 토큰이 이것뿐이고 `globals.css`(app/**)는 손대지 않기로 함(사용자 승인). 전용 토큰은 wave 3에서 | 새 토큰 추가 — #199와 같은 파일 경합 |
| 신선도는 **1초 시계**로 판정(codex 리뷰) | 응답 받은 시각으로 판정하면 다음 요청이 멈춰 있는 동안(`usePolling`은 진행 중이면 다음 주기를 건너뜀) `실시간`이 계속 남는다 | 응답 시각 기준(`PremiumDisplay` 방식) |
| 진입 대비 줄은 큰 숫자 값으로만(Claude 리뷰) | `/premiums/current`를 못 받은 채 박스 API 값으로 계산하면 "—" 옆에 대비 숫자가 붙는다 | 막대와 같은 대체값 사용 |
| 바이낸스 가격은 `formatUsd`(소수 2자리) | 기존 관례. 시안은 정수 | 새 포맷터 |

## 6. 동작 확인 방법

Node 24가 필요하다(`engines ^24.15.0`, vitest 5는 Node 20에서 worker가 안 뜬다).

```bash
npm --prefix apps/web run lint
npm --prefix apps/web run test     # 36 files / 291 tests
npm --prefix apps/web run build

# 수용기준별 (dod.md)
npm --prefix apps/web run test -- src/lib/dashboard/premiumCard.test.ts -t "위치 배지"          # AC1
npm --prefix apps/web run test -- src/lib/dashboard/premiumCard.test.ts -t "막대 배치"          # AC2
npm --prefix apps/web run test -- src/components/dashboard/PremiumCard.test.tsx -t "진입 대비"  # AC3
npm --prefix apps/web run test -- src/lib/dashboard src/components/dashboard -t "시세 상태"    # AC4
npm --prefix apps/web run test -- src/components/dashboard/PremiumCard.test.tsx -t "카드 렌더"  # AC5
```

화면 확인(AC6, T3): 임시 페이지 `app/premium-card-preview/page.tsx`(커밋하지 않음)에 `PremiumCardView` 고정 데이터 4벌과 실데이터 `PremiumCard` 1벌을 붙여
`next dev -p 3210`으로 띄우고 headless Chrome으로 폭 1200·420·360 캡처했다. 페이지에 직접 붙여 보려면 `<PremiumCard entryPremium={1.3} />` 한 줄이면 된다.

## 7. 후속·리스크·함정
- **페이지 조립은 #202**: `app/page.tsx`에 붙이고 `PremiumDisplay`·`DashboardBoxTile`·`BoxTodayTiles`를 지운다. 진입 김프(최신 관측의 진입 김프)는 #198/#201 데이터로 prop 에 넣는다.
- 라벨 폭은 글자 수로 **추정**한다(11px 고정폭: ASCII 6.6px, 한글 11px). 글꼴·글자 크기를 바꾸면 `labelWidth` 상수도 같이 봐야 한다.
- 막대 폭은 `ResizeObserver`로 잰다. 첫 렌더(SSR 포함)는 600px로 가정해 그리고, 재면 다시 그린다 — 좁은 화면에서 첫 프레임에 라벨이 잠깐 겹쳐 보일 수 있다.
- 두 API를 따로 폴링하므로 위치 백분위(박스 API)와 큰 숫자(현재 김프 API)가 한 주기(5초) 어긋날 수 있다. 배지가 "약 P"인 이유이기도 하다.
- 신선도 판정은 브라우저 시계와 서버 `observedAt`의 차이를 본다(기존 `PremiumDisplay`와 같다). 클라이언트 시계가 크게 틀리면 지연/실시간이 틀린다.
