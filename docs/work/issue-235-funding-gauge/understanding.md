# 개발자 이해문서 — feat: 보유 중 카드 3줄 막대 아래에 펀딩 수익 게이지를 붙인다

- PR: (생성 전 — PR 본문에 링크)
- 브랜치: feat/issue-235-funding-gauge ← dev
- 작성: 2026-12-17 · 문맥: warm (작업한 세션이 직접 작성)

## 1. TL;DR
대시보드 "내 포지션" 보유 중 카드의 3줄 막대(빗썸·바이낸스·비용) 아래에 펀딩 수익 블록을 붙였다.
블록은 펀딩 원화와 USDT, 그리고 수수료 합계(진입 2 + 정리 예상 2) 중 펀딩으로 얼마나 회수했는지를 금색 게이지와 캡션으로 보여 준다.
`apps/web` 만 바꿨다. 서버가 이미 주는 `costs`·`foreign.fundingUsdt` 를 쓰므로 API·DB·Redis·migration 변경은 없다.

## 2. 왜
- **문제:** #201 카드에서는 비용 막대가 수수료와 펀딩을 합친 잔차 하나라, 펀딩이 수수료를 얼마나 메웠는지 보이지 않았다. 김프 헤지는 펀딩 수익으로 수수료를 회수하는 구조라 이 비율이 보유 판단의 핵심 지표다.
- **목표(이슈 #235, 시안 B안 확정):** 3줄 막대 값·순서·스케일은 그대로 두고, 그 아래에 "펀딩 수익 +7,660원 · +5.61 USDT / 게이지 / 수수료 48,441원 중 15.8% 회수 · 전액 회수까지 40,781원"을 붙인다.
- **제약:**
  - #201의 "카드 텍스트를 늘리지 않는다" 원칙은 이번에 사용자가 예외로 승인했다.
  - 금액은 서버 값을 그대로 쓰고, 화면이 하는 계산은 회수율 비율 하나다.
  - 기존 `PositionCard.test.tsx` 는 한 줄도 바꾸지 않는다.

## 3. 무엇을 바꿨나

| 파일 | 변경 |
|---|---|
| `apps/web/src/lib/account/positionView.ts` | 순수 함수 `fundingGauge(costs, fundingUsdt)` 와 `FundingGauge`·`FundingGaugeFill` 타입 추가 |
| `apps/web/src/components/position/FundingGauge.tsx` | 새 컴포넌트. 함수 결과만 그린다(testid `funding-gauge`·`funding-krw`·`funding-usdt`·`funding-fill`·`funding-caption`) |
| `apps/web/src/components/position/PositionCard.tsx` | 보유 중 카드에서 `LegBars` 바로 아래에 연결. 연결 조건은 `obs.breakdown` 이 있을 때 |
| `apps/web/src/app/globals.css` | 색 토큰 `--funding`(라이트 `#a88400`, 다크 `#d9b13b`)과 `--color-funding` |
| `apps/web/src/lib/account/fundingGauge.test.ts` | 순수 함수 단위 테스트 11개(새 파일) |
| `apps/web/src/components/position/FundingGauge.test.tsx` | 카드 렌더 테스트 4개(새 파일) |
| `docs/work/issue-235-funding-gauge/` | design·plan·dod(VERIFIED)·이 문서 |

## 4. 설계

`fundingGauge` 는 위에서부터 먼저 맞는 분기 하나를 고른다.

```mermaid
flowchart TD
  A["fundingGauge(costs, fundingUsdt)"] --> B{"fundingUnrecovered 또는 fundingKrw null?"}
  B -- 예 --> B1["'미확보' · USDT 없음 · 게이지 없음"]
  B -- 아니오 --> C{"진입 수수료 미확보 플래그 또는 값 null?"}
  C -- 예 --> C1["금액·USDT만 · 게이지 없음"]
  C -- 아니오 --> D{"수수료 합계 ≤ 0?"}
  D -- 예 --> D1["금액·USDT만 · 게이지 없음"]
  D -- 아니오 --> E{"펀딩 ≤ 0?"}
  E -- 예 --> E1["채움 0 · 캡션 '회수 없음'"]
  E -- 아니오 --> F["채움 = min(100, 회수율) 소수 2자리<br/>왼쪽 '수수료 N원 중 X.X% 회수'<br/>오른쪽 '전액 회수까지 M원' 또는 '수수료 전액 회수'"]
```

카드 안 배치는 `LegBars`(3줄 막대) 다음에 점선 구분선, 그 뒤 세 줄이다: 라벨·금액·USDT 한 줄, 게이지, 캡션.
breakdown 이 없는 관측("거래소별 손익 없음")이면 블록을 그리지 않는다.

## 5. 주요 결정과 버린 대안
- **펀딩 부호를 그대로 쓴다.** 서버 `AccountNetPnl.kt` 가 `net = gross − entryFee + fundingKrw − exitFee` 로 더하고, `AccountLivePosition.kt` 는 USDT 합계에 환율을 곱해 반올림할 뿐 부호를 뒤집지 않는다. 그래서 받은 펀딩이 + 다.
  - 버린 대안: 화면에서 USDT × 환율로 다시 계산하는 방식. 그렇게 하면 `/stats` 의 펀딩 값(같은 `costs.fundingKrw` 필드)과 숫자가 어긋날 수 있다.
- **함수 시그니처는 `fundingGauge(costs, fundingUsdt)` 다.** 이슈 예시는 `fundingGauge(costs)` 였지만 USDT 원값이 `costs` 가 아니라 `breakdown.foreign.fundingUsdt` 에 있어 두 번째 인자로 받는다.
- **"전액 회수" 판정은 원 단위로 비교한다.** 반올림한 퍼센트로 판정하지 않는다. 99.996% 는 `100.0%` 로 보여도 2원이 남았으면 "전액 회수까지 2원"이 맞다. 이때 채움 막대는 100% 로 꽉 차 보이는데, 의도한 동작이다.
- **수수료 합계가 0이면 게이지를 숨긴다.** 이슈는 이 경우를 테스트 케이스 이름으로만 적었다. 비율을 정의할 수 없어서 숨기기로 했고, 이 처리만 출처가 `추론`이다. 계약 승인 때 코디네이터(사용자 대리)가 승인했다.
- **진입 수수료가 미확보면 합계를 추정하지 않는다.** 플래그가 서 있으면 값이 남아 있어도 게이지를 그리지 않는다.
- **색은 새 금색 토큰 `--funding` 이다.**
  - 빨강·파랑은 손익에 예약돼 있다. `--entry`·`--exit`·차트 색은 같은 대시보드에서 다른 뜻으로 쓴다.
  - 버린 대안 초록은 실시간·헤지 정상 표시와 겹친다.
  - 사용자가 승인했다.
- **3줄 막대는 건드리지 않는다.** 캡션의 수수료 합계는 수수료 4필드의 합이라 서버 잔차 `costKrw` 와 몇 원 어긋날 수 있다. 그래도 막대 값을 맞추지 않는다. 게이지 요소는 `leg-*` testid 를 쓰지 않아서 기존 테스트의 `getAllByTestId('leg-value')` 세 줄 단언이 그대로 통과한다.
- **테스트는 새 파일 두 개에 둔다.** vitest `-t` 필터는 맞는 테스트가 없어도 exit 0 이라 검증 명령으로 쓸 수 없다. 그리고 `PositionCard.test.tsx` 를 그대로 두면 "기존 테스트 불변"을 `git diff --exit-code` 로 잴 수 있다.

## 6. 동작 확인 방법
Node 24가 필요하다. Node 20에서는 vitest worker가 뜨지 않는다.

```bash
npm --prefix apps/web run test -- src/lib/account/fundingGauge.test.ts           # 11 passed
npm --prefix apps/web run test -- src/components/position/FundingGauge.test.tsx  # 4 passed
git diff --exit-code origin/dev -- apps/web/src/components/position/PositionCard.test.tsx  # exit 0
npm --prefix apps/web run lint && npm --prefix apps/web run test && npm --prefix apps/web run build  # 54 파일 / 453 테스트
```

- 변이 확인을 했다. 진입 수수료 플래그 검사를 지우면 `진입 수수료 미확보 플래그만 서고 값이 남아 있어도 …` 테스트가 실패한다.
- 화면은 커밋하지 않은 fixture 페이지를 dev 서버로 띄워 정상·100% 초과·미확보 상태를 라이트·다크·360px로 캡처했다. 관찰 내용은 `dod.md` 증거 로그 AC4에 있다.
- owner 계정 실화면 확인은 머지·재배포 뒤에 한다.

## 7. 후속·리스크·함정
- **금색과 경고색이 비슷하다.** `--funding` 과 `--status-warn`(호박색)의 색 대비는 약 1.03:1이다. 둘이 한 화면에 나란히 놓이면 구분이 약할 수 있다. 사용자가 승인한 색이라 이번에는 유지했다.
- **게이지 채움의 대비가 낮다.** 흰 패널 대비는 3.5:1이지만 게이지 바탕(`--muted`) 대비는 3.0:1로 경계선이다. 수치를 캡션 글자로도 보여 줘서 색만으로 정보를 전하지는 않는다.
- **좁은 화면에서 캡션이 두 줄이 된다.** 360px 폭에서는 캡션 왼쪽·오른쪽이 두 줄로 나뉜다. 넘치거나 겹치지는 않는다.
- **수수료 합계와 비용 막대가 몇 원 다를 수 있다.** 캡션 합계와 비용 막대(`costKrw`, 펀딩 포함 잔차)는 정의가 달라서 숫자가 일치하지 않는 것이 정상이다.
- **`next dev`/`next build` 가 `apps/web/AGENTS.md` 를 고칠 수 있다.** upgrade 블록을 써 넣는 경우가 있으니 커밋 전에 `git status` 를 확인한다.
