# 내 포지션 카드 펀딩 수익 게이지 — 설계

이슈 [#235](https://github.com/geonyeop123/premium-spread/issues/235) · 시안 B안 확정. 카드 원 설계는 #201
(`docs/work/issue-201-position-stats/design.md` D3~D5), live API 는 #198(`http/api/account-pnl.http`).
이슈 본문의 요구사항·예외 상태·제외 범위는 사용자 결정이다. 여기에는 그 결정을 코드로 옮길 때 이 세션이 정한 것만 적는다.

## 트랙

**M** — `apps/web` 만. 순수 함수 1개, 새 컴포넌트 1개, 카드 연결, 토큰 1개, 테스트 2파일(약 300줄 안팎). 새 API·필드·스키마 없음.
금액은 서버가 준 값을 그대로 쓰고 화면이 하는 계산은 회수율 비율 하나다(정산·과금 로직 변경 아님).

## 범위

| 파일 | 내용 |
|---|---|
| `apps/web/src/lib/account/positionView.ts` | `fundingGauge(costs, fundingUsdt)` 순수 함수와 `FundingGauge` 타입 추가 |
| `apps/web/src/components/position/FundingGauge.tsx` | 새 컴포넌트. `fundingGauge` 결과만 그린다(`LegBars` 와 같은 구조) |
| `apps/web/src/components/position/PositionCard.tsx` | `HoldingCard` 에서 `LegBars` 바로 아래에 `FundingGauge` 를 붙인다(breakdown 있을 때만) |
| `apps/web/src/app/globals.css` | 게이지 색 토큰 `--funding`(라이트·다크) 과 `--color-funding` |
| `apps/web/src/lib/account/fundingGauge.test.ts` | 순수 함수 단위 테스트(새 파일) |
| `apps/web/src/components/position/FundingGauge.test.tsx` | `PositionCardView` 렌더 테스트(새 파일) |

고치지 않는 것: `LegBars.tsx`, `legBars`, `FlatCard`, `/stats` 화면, `PositionCard.test.tsx`(한 줄도 바꾸지 않는다 — 수용기준 AC3), `liveFixtures.ts`,
백엔드·API·migration.

## 결정

**D1 펀딩 부호 근거.** `costs.fundingKrw` 는 받은 펀딩이 + 다. 서버 근거:
- `domain/.../accountpnl/AccountNetPnl.kt` 순손익 식 `net = gross − entryFeeKrw + fundingKrw − exitFee` — 펀딩을 더한다.
- `domain/.../accountpnl/AccountLivePosition.kt` `fundingKrw = b.fundingUsdt?.let { round0(it.multiply(fx)) }` — USDT 펀딩 합계(`BinanceFuturesPrivateAccountAdapter` 의 `history.funding.sum`, 받은 돈 +)에 환율을 곱해 원 단위로 반올림한다. 부호를 뒤집지 않는다.
- web 타입 주석(`accountLiveApi.ts` `LiveCosts`)과 `/stats` 비용 표 `fundingText` 도 "받은 돈이 +, 부호 그대로" 다.
화면은 `fundingKrw` 를 그대로 쓰고 USDT × 환율로 다시 계산하지 않는다. `/stats` 의 펀딩 값(`fundingText(c.fundingKrw, …)`)과 같은 필드라 숫자가 같다.

**D2 순수 함수.** `fundingGauge(costs: LiveCosts, fundingUsdt: number | null): FundingGauge`. 이슈 예시는 `fundingGauge(costs)` 지만 USDT 원값이
`foreign.fundingUsdt` 에 있어 두 번째 인자로 받는다. 결과:
- `text`: `formatSignedKrw(fundingKrw)`(`+7,660원`), 미확보면 `미확보`
- `tone`: `toneOf(fundingKrw, 0)`(보이는 원 단위로 부호·색), 미확보면 `neutral`
- `usdtText`: `formatSignedUsdt(fundingUsdt)`, null 이거나 미확보면 null(그리지 않는다)
- `gauge`: `{ fillPct, left, right }` 또는 null(게이지·캡션을 숨긴다)

**D3 수수료 합계와 회수율.** 합계 = `koreaEntryFeeKrw + foreignEntryFeeKrw + koreaExitFeeKrw + foreignExitFeeKrw`(서버가 원 단위로 반올림한 값).
- 회수율 = `fundingKrw / 합계 × 100`. 표기는 소수 1자리(`15.8%`, `toFixed(1)`), 100% 를 넘으면 자르지 않은 값(`123.9%`).
- 채움 `fillPct` = 회수율을 0~100 으로 자르고 소수 2자리 반올림(`legBars` 폭과 같은 반올림).
- 캡션 왼쪽 `수수료 {합계}원 중 {X}% 회수`. 오른쪽은 `fundingKrw >= 합계` 이면 `수수료 전액 회수`, 아니면 `수수료 전액 회수까지 {합계 − 펀딩}원`.
  "전액 회수" 판정은 반올림한 % 가 아니라 원 단위 비교로 한다(99.96% 가 `100.0%` 로 보여도 2원이 남았으면 남은 금액을 보인다).
- 금액 표기는 부호 없는 천 단위(`formatKrw`) + `원`.

**D4 예외 상태** (이슈 결정 그대로, 위에서부터 먼저 맞는 것):
1. `fundingUnrecovered` 또는 `fundingKrw == null` → `text=미확보`, `usdtText=null`, `gauge=null`
2. 진입 수수료 미확보(`koreaEntryFeeUnrecovered`·`foreignEntryFeeUnrecovered` 중 하나, 또는 값 null) → 금액·USDT 만, `gauge=null`. 합계를 추정하지 않는다
3. 수수료 합계 ≤ 0 → 금액·USDT 만, `gauge=null` (이슈는 테스트 케이스로만 적었다 — 비율을 정의할 수 없어 게이지를 숨긴다. 계약 승인 때 확인)
4. 펀딩 ≤ 0(보이는 원 기준이 아니라 값 기준) → 금액 그대로, `fillPct=0`, 캡션 왼쪽 `회수 없음`, 오른쪽 없음
5. 그 밖 → D3
breakdown 이 없는 관측(`거래소별 손익 없음`)에서는 카드가 `FundingGauge` 자체를 그리지 않는다(함수에 넘길 costs 가 없다).

**D5 배치와 모양.** `LegBars` 바로 아래, 점선 구분선(`border-t border-dashed`) 뒤 한 블록. 세 줄로 끝낸다(#201 "텍스트를 늘리지 않는다"의 사용자 승인 예외).
1. 첫 줄: `펀딩 수익` 라벨(muted) · 금액(부호 색) · 오른쪽 끝 USDT(muted)
2. 게이지: `LegBars` 막대와 같은 높이(`h-1.5`)·배경(`bg-muted`), 채움은 `bg-funding`
3. 캡션: 왼쪽·오른쪽 한 줄(muted, `text-xs`). `회수 없음` 이면 왼쪽만
`gauge=null` 이면 2·3을 그리지 않는다. 글꼴·크기는 `LegBars` 와 같은 `font-mono text-xs tabular-nums`.

**D6 게이지 색.** 빨강(`--up`)·파랑(`--down`)은 손익에 예약돼 있고(globals.css 머리 주석), 기존 계열 색(`--entry`·`--exit`·`--chart-premium`·`--chart-fx`)은
같은 대시보드의 김프 카드·차트가 다른 뜻으로 쓴다. 그래서 새 토큰 `--funding` 을 하나 추가한다: 라이트 `#a88400`(흰 패널 대비 약 3.5:1, 그래픽 3:1 이상),
다크 `#d9b13b`. 직기입 hex·Tailwind 팔레트 클래스 금지 검사(`noHexColors.test.ts`·`noPaletteColors.test.ts`)는 토큰 클래스 `bg-funding` 으로 통과한다.

**D7 3줄 막대 불변.** `legBars` 입력(빗썸 `koreaPnlKrw`·바이낸스 `foreignPnlKrw`·비용 `costKrw`)과 순서·스케일을 바꾸지 않는다. 게이지 캡션의 수수료 합계는
수수료 필드 합계라 서버 잔차 `costKrw` 와 몇 원 어긋날 수 있다(반올림·환율). 둘을 맞추려고 막대 값을 고치지 않는다. 게이지 요소는 `leg-value`·`leg-label` testid 를
쓰지 않는다(기존 테스트의 `getAllByTestId('leg-value')` 가 세 줄만 세도록).

**D8 테스트 파일 분리.** 새 테스트는 새 파일 두 개에 둔다. vitest `-t` 필터는 맞는 테스트가 없어도 exit 0 이라 계약 검증 명령으로 쓸 수 없고,
`PositionCard.test.tsx` 를 바이트 그대로 두면 "기존 테스트가 그대로 통과" 를 `git diff --exit-code` 로 잴 수 있다.
