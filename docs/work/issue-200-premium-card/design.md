# 대시보드 김프 카드 — 설계

이슈 [#200](https://github.com/geonyeop123/premium-spread/issues/200) · 상위 #196 · 결정 요약은 `feat/web-screen-restructure` 브랜치
`docs/work/web-screen-restructure/README.md` §대시보드 › 김프 카드, 시안 `mockups/dashboard.html`(A안).
이슈 본문 "정해진 것"은 사용자 결정이다. 여기에는 그 결정을 코드로 옮길 때 이 세션이 정한 것만 적는다.

## 범위

새 파일만 만든다. 페이지에 붙이고 옛 칸(`PremiumDisplay`·`DashboardBoxTile`·`BoxTodayTiles`)을 지우는 것은 wave 3(#202)이다.

| 파일 | 내용 |
|---|---|
| `apps/web/src/lib/dashboard/premiumCardApi.ts` | `/premiums/current/{symbol}` 응답 타입 `CurrentPremium`과 `fetchCurrentPremium` |
| `apps/web/src/lib/dashboard/premiumCard.ts` | 순수 함수: 시세 상태, 위치 배지, 막대 배치, 진입 대비, 시세 한 줄 |
| `apps/web/src/components/dashboard/PremiumCard.tsx` | `PremiumCardView`(props만으로 그림) + `PremiumCard`(폴링 컨테이너) |
| 테스트 2개 | `lib/dashboard/premiumCard.test.ts`, `components/dashboard/PremiumCard.test.tsx` |

`lib/box/boxApi.ts`(`fetchTodayBox`·`BoxToday`·`levelLabel`)와 `lib/box/boxTiles.ts`(`positionText`), `lib/format.ts`,
`lib/usePolling.ts`는 import만 한다. `globals.css`(`app/**`)는 고치지 않는다.

## 결정

**D1 데이터 두 갈래, 5초 폴링.** 큰 숫자·시세 한 줄·상태 점은 `GET /premiums/current/BTC`, 박스 레벨과 위치 백분위는
`GET /premiums/box/BTC/today`. 둘 다 `usePolling` 5초(지금 `PremiumDisplay`·`DashboardBoxTile`과 같은 주기).
두 API는 같은 최신 스냅숏을 읽는다(`PremiumFacade.findCurrent`·`findTodayBox`).

**D2 막대의 ▼현재와 양 끝 거리는 큰 숫자와 같은 값으로 계산한다.** `today.distanceToEntry/Exit`를 쓰지 않고
`P30 − 현재`, `P80 − 현재`를 화면에서 계산한다. 현재 = `/premiums/current`의 `premiumRate`. 두 API를 따로 폴링하므로
API 거리를 쓰면 한 카드 안의 숫자가 한 주기 동안 어긋날 수 있다. 부호는 API와 같다(레벨 − 현재. 시안의 "진입선까지 +0.14%p").
`/premiums/current`가 아직 없으면 막대(▼현재·거리·배지 구역)만 `today.current.rate`로 대신한다. 진입 대비 줄은 큰 숫자 옆에 붙으므로 대신하지 않는다(리뷰 반영). 둘 다 없으면 ▼현재와 거리를 그리지 않는다.

**D3 위치 배지 = "{위치} · {구역}".** 위치는 `positionText(today.position)`(약 P25 / 30일 최고 위 / 30일 최저 아래)를 그대로 쓴다.
구역은 D2의 현재로 정한다. `현재 < P30` 진입 구간(entry 색), `현재 > P80` 정리 구간(exit 색), 그 밖은 박스 안(muted).
경계값(= P30, = P80)은 박스 안이다(이슈: "P30 미만", "P80 초과").
- 박스 없음: 배지 대신 막대 자리에 "오늘 박스 없음 · 00:05 계산"(`boxTiles.ts` 문구).
- 박스는 있는데 `position`이 null: 사유만 보인다. `today.current` null → "시세 없음", `fresh` false → "시세 지연"(`boxTiles.ts` 관례).
  막대는 마지막 현재값으로 그대로 그린다(상태 점이 지연을 알린다).
- 박스 API를 한 번도 못 받고 실패: 막대 자리에 "박스를 불러오지 못함". 받은 뒤 실패하면 마지막 값을 유지한다(`usePolling` 관례).

**D4 막대 범위 = P30~P80 주변, 표시값을 따라 제한적으로 넓힌다.**
`span = max(P80 − P30, 0.1)`, 기본 범위 `[P30 − 0.3·span, P80 + 0.3·span]`.
현재·진입이 기본 범위 끝에서 `0.1·span` 안쪽까지 들어오지 못하면(밖이거나 끝에 바짝 붙으면 — 표식이 막대 끝에 걸리지 않게) 그 값 ± `0.1·span`까지 넓히되 한쪽으로 `span`보다 더 넓히지 않는다(박스가 막대의 약 1/3 아래로 줄지 않게).
그래도 밖인 표식은 막대 끝(0%·100%)에 붙이고 라벨은 실제 값을 쓴다. 이유: 30일 최저·최고로 잡지 말라는 결정(박스가 한쪽에 몰림)과,
현재가 박스 밖으로 멀리 나가도 표식이 사라지지 않아야 한다는 요구를 함께 만족시킨다.

**D5 라벨 겹침 (dod 변경 요청으로 개정).** 퍼센트가 아니라 막대 폭(px)으로 판정한다. 폭은 컴포넌트가 재서 넘기고, 모르면 600.
라벨 폭은 글자 수로 추정한다(11px 고정폭: ASCII 6.6px, 한글 11px, +2px).
(a) 표식 라벨은 가운데 정렬, 막대 밖으로 나가면 안쪽 정렬(`start`/`end`). (b) 두 표식 라벨이 4px 간격 없이 겹치면 ▼진입 라벨을 한 줄 위로 올린다.
(c) 눈금 라벨이 이웃과 겹치면 셋 다 이름만("P30"), 그래도 겹치면 P50 라벨을 뺀다(눈금 선은 남김).

**D6 색 토큰.** `globals.css`를 고칠 수 없으므로 있는 토큰만 쓴다.
P30 눈금·진입 구간 `entry`, P80 눈금·정리 구간 `exit`(구간은 `/30` 투명도), P50 눈금 `muted-foreground`,
박스 안 바탕 `input`(막대 바탕 `muted`보다 한 단계 밝아 박스 구간이 드러난다 — 시안 #2a3445 와 같은 값), ▼현재 `chart-premium`(보라), **▼진입 `status-warn`**(시안의 노랑. 노랑 토큰이 이것뿐이다 — 열린 결정 Q1).

**D7 시세 상태 = `PremiumDisplay` 관례.** 데이터 있음·마지막 폴링 성공·`now − observedAt ≤ 10초` → 실시간(ok),
10초 초과 → 지연(warn), 데이터 있음·마지막 폴링 실패 → 갱신 실패(crit), 데이터 없음·실패 → 불러올 수 없음(crit), 첫 응답 전 → 점 없음.
판정 함수는 `now`를 인자로 받아 테스트가 시계에 의존하지 않는다. `PremiumCard`는 1초마다 흐르는 시계를 넘긴다 — 응답 시각으로 판정하면 다음 요청이 멈춰 있는 동안 `실시간`이 계속 남는다(codex 리뷰 반영).

**D8 진입 대비 줄.** `entryPremium?: number` prop. 있으면 큰 숫자 옆 "진입 {formatPercent(x)} 대비 {formatSignedPercentPoint(y)}",
y = 현재 − 진입, y의 색은 `toneOf`. 현재가 없으면 줄을 그리지 않는다. prop이 없으면 줄과 ▼진입이 없다.

**D9 시세 한 줄.** "빗썸 {formatKrw(koreaPrice)} · 바이낸스 {formatUsd(foreignPrice)} USDT · 환율 {formatUsd(fxRate)}".
`/premiums/current` 응답이 없으면 줄을 그리지 않는다. 바이낸스 가격은 소수 2자리(`formatUsd`, 시안은 정수지만 기존 관례를 따른다).

**D10 구조.** `PremiumCardView`는 `{ premium, premiumError, today, todayError, entryPremium, now }`를 받아 그리기만 한다.
`PremiumCard`는 `{ symbol = 'BTC', entryPremium? }`를 받아 두 폴링을 붙인다. 테스트는 View를 렌더한다.
카드 제목은 없다. 카드 틀은 `rounded-md border bg-card px-3.5 py-3`(StatTile과 같은 토큰).

## 열린 결정

- **Q1 ▼진입 색** (확정 2026-12-15, 사용자 승인): `status-warn` 토큰을 쓴다. 대안은 `globals.css`에 "내 진입" 토큰을 새로 두는 것인데, 이슈가 `app/**`을 건드리지 말라고 했고 #199(차트의 내 진입 김프 선)와 같은 파일을 다투게 된다. 전용 토큰이 필요하면 wave 3 조립 때 바꾸는 편이 낫다.
