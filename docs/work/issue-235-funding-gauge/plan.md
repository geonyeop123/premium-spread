# 펀딩 수익 게이지 — 구현 계획

결정은 `design.md` D1~D8, 완료 기준은 `dod.md`(FROZEN). 검증 명령은 저장소 루트에서 Node 24 로 실행한다.
위임: 없음 — 태스크 3개, 서로 의존(T1 → T2 → T3)이라 3절 위임 조건에 맞지 않는다. 메인 세션이 구현한다.

## T1 순수 함수 `fundingGauge` (AC1)

- 파일: `apps/web/src/lib/account/positionView.ts`(추가), `apps/web/src/lib/account/fundingGauge.test.ts`(새 파일)
- 공개 시그니처:
  - `interface FundingGaugeFill { fillPct: number; left: string; right: string | null }`
  - `interface FundingGauge { text: string; tone: Tone; usdtText: string | null; gauge: FundingGaugeFill | null }`
  - `function fundingGauge(costs: LiveCosts, fundingUsdt: number | null): FundingGauge`
- 소비: `LiveCosts`(`accountLiveApi.ts`), `formatSignedKrw`·`formatSignedUsdt`·`formatKrw`·`toneOf`(`lib/format.ts`). 산출: T2 가 그린다
- 테스트(describe "펀딩 게이지"):
  - 정상: 펀딩 7,660·5.61 USDT → `+7,660원`/up/`+5.61 USDT`/15.81/`수수료 48,441원 중 15.8% 회수`/`수수료 전액 회수까지 40,781원`
  - 100% 초과: 60,000 → 100/`… 중 123.9% 회수`/`수수료 전액 회수`
  - 정확히 100%: 48,441 → `… 중 100.0% 회수`/`수수료 전액 회수`
  - 펀딩 0 → `0원`/neutral/0/`회수 없음`/right null; −1,200 → `-1,200원`/down/0/`회수 없음`
  - 미확보: `fundingUnrecovered` true, `fundingKrw` null(플래그 false) → `미확보`/neutral/usdt null/gauge null
  - 진입 수수료 미확보: 빗썸, 바이낸스 각각 → 금액 보임, gauge null
  - 수수료 합계 0 → 금액 보임, gauge null
- 검증: `npm --prefix apps/web run test -- src/lib/account/fundingGauge.test.ts`

## T2 컴포넌트 `FundingGauge` + 카드 연결 + 토큰 (AC2·AC3)

- 파일: `apps/web/src/components/position/FundingGauge.tsx`(새), `PositionCard.tsx`(`HoldingCard` 에 한 줄), `apps/web/src/app/globals.css`(`--funding`·`--color-funding`),
  `apps/web/src/components/position/FundingGauge.test.tsx`(새)
- 공개 시그니처: `function FundingGauge({ view }: { view: FundingGauge })` — 이름 충돌을 피해 타입은 `type FundingGauge as FundingGaugeView` 로 import
- testid: 블록 `funding-gauge`, 금액 `funding-krw`, USDT `funding-usdt`, 채움 `funding-fill`, 캡션 `funding-caption`. `leg-*` 는 쓰지 않는다(D7)
- 카드: `obs.breakdown` 이 있을 때 `<LegBars>` 다음에 `<FundingGauge view={fundingGauge(obs.breakdown.costs, obs.breakdown.foreign.fundingUsdt)} />`
- 테스트(새 파일, `PositionCardView` + `holdingLive()` 에서 펀딩만 바꿈):
  - 정상 → 블록 문구·text-up·width 15.81%·`leg-bars` 뒤(`compareDocumentPosition`)·막대 값 3개 불변·합 = 순손익
  - 펀딩 미확보 → `미확보`, `funding-fill`·`funding-caption` 없음
  - breakdown null → `funding-gauge` 없음
- 검증: `npm --prefix apps/web run test -- src/components/position/FundingGauge.test.tsx`, AC3 `git diff --exit-code origin/dev -- apps/web/src/components/position/PositionCard.test.tsx`,
  커밋 전 `npm --prefix apps/web run test -- src/components/position src/lib/account`

## T3 화면 캡처 (AC4)

- 임시 페이지 `apps/web/src/app/tmp-funding-gauge/page.tsx`(커밋하지 않음)에 `PositionCardView` 3개(정상·100% 초과·미확보)
- `next dev -p 3235`(Node 24) + 캐시된 Chrome for Testing headless 로 캡처, 파일은 workspace 밖 `/home/yeop/.orca/chat-scratch/716d39be53806346617e9ffb415c3be0/issue-235/`
- 끝나면 dev 서버를 내리고 임시 페이지를 지운다

## 최종 (1회)

`npm --prefix apps/web run lint`, `npm --prefix apps/web run test`, `npm --prefix apps/web run build` — 리뷰 수정까지 끝난 뒤 한 번.
