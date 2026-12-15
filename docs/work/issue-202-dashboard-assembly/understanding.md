# 개발자 이해문서 — feat: 메뉴·주소·대시보드 조립과 옛 화면 정리 (#202)

- PR/MR: https://github.com/geonyeop123/premium-spread/pull/209
- 브랜치: feat/issue-202-dashboard-assembly ← dev
- 작성: 2026-12-15 · 문맥: warm

## 1. TL;DR
화면 개편(#196)의 마지막 조각이다. 헤더 메뉴를 **대시보드 · 거래통계(owner 만)** 두 개로 줄이고, `/` 를 김프 카드 + 내 포지션 카드(owner 만) + 박스 차트로 조립했다.
보유 중이면 내 포지션 카드가 읽은 진입 김프가 김프 카드와 차트에 함께 표시된다. 옛 `/box`·`/pnl`·`/trackings` 는 새 화면으로 307 이동하고, 옛 화면 파일 10개를 지웠다.

## 2. 왜
- 같은 데이터(현재 김프·박스 위치·김프 차트·환율 차트)가 대시보드와 박스 화면에 두 번씩 나와 난잡했다. 사용자가 HTML 시안으로 "카드 2개 + 차트" 구성을 정했다(`docs/work/web-screen-restructure/README.md`, 시안 A안).
- wave 1·2(#197~#201)가 부품(김프 카드 `PremiumCard`, 통합 차트 `BoxChart`, 내 포지션 카드 `PositionCard`, 거래통계 `/stats`)을 **새 파일로만** 만들어 두었다. 이 PR이 그것들을 붙이고 옛 화면을 지운다.
- 제약: API·DB 변경 없음. owner 여부는 응답 필드로 노출하지 않는다(404 가 곧 "owner 아님", #183 관례). 이슈 본문의 "정해진 것"은 사용자 결정이다.

## 3. 무엇을 바꿨나

| 파일 | 변경 |
|---|---|
| `apps/web/src/components/Header.tsx` | `NAV_ITEMS` = 대시보드(`/`) · 거래통계(`/stats`, `auth`+`owner`). 필터·활성 표시 로직은 그대로 |
| `apps/web/src/components/dashboard/Dashboard.tsx` (새) | `DashboardView`(배치) + `Dashboard`(진입 김프 state) |
| `apps/web/src/components/position/PositionCard.tsx` | 선택 prop `onEntryPremium` 과 `useEntryPremiumReport` |
| `apps/web/src/lib/account/positionView.ts` | `entryPremiumOf(live)` — HOLDING + 관측 있음일 때 `observation.premium.entryPercent` |
| `apps/web/src/app/page.tsx` | `<Dashboard />` 만 |
| `apps/web/next.config.ts` | `redirects()` 3개 규칙(307) |
| 삭제 | `app/box/page.tsx`, `app/pnl/page.tsx`, `PremiumDisplay`, `PremiumChart`, `DashboardBoxTile`, `BoxTodayTiles`, `BoxTable`(+test), `lib/box/boxTable`(+test). `lib/box/boxTiles.ts` 는 `positionText` 만 남김 |
| 테스트 | `Header.test.tsx`(재작성), `dashboard/Dashboard.test.tsx`(새, 9개), `lib/legacyRedirects.test.ts`(새), `boxTiles.test.ts`(축소) |
| 문서 | `README.md` 대시보드(Web) 절, `.ai/PROJECT_STATUS.md`(#202 줄·`apps:web` 행), `ARCHITECTURE_DESIGN.md` web 소비 서술, `docs/runbooks/account-pnl-alert.md` 의 `/pnl` 서술 |

## 4. 설계

진입 김프가 흐르는 길. `/account-pnl/live` 는 내 포지션 카드만 폴링하고, 대시보드는 그 결과를 콜백으로 받아 두 부품에 내려준다.

```mermaid
flowchart LR
  API["GET /account-pnl/live<br/>(60초, owner 만 200)"] --> Poller["PositionCard 폴러<br/>useAccountLive"]
  Poller -->|"카드 렌더"| Slot["내 포지션 칸<br/>(비면 empty:hidden)"]
  Poller -->|"onEntryPremium(entryPremiumOf(live))<br/>언마운트 때 undefined"| State["Dashboard<br/>entryPremium state"]
  State --> PC["PremiumCard entryPremium<br/>진입 대비 줄 · ▼진입"]
  State --> BC["BoxChart entryPremium<br/>내 진입 김프 칩·점선"]
```

배치는 `flex-col md:flex-row`. 김프 칸 `md:flex-[2]`, 내 포지션 칸 `md:flex-1 empty:hidden`, 두 칸 모두 `md:*:h-full` 로 카드 높이를 맞춘다.
`PositionCard` 가 아무것도 그리지 않는 모든 경우(비로그인·404·첫 응답 전·비 owner 의 조회 실패)에 칸이 DOM 상 비어 CSS 로 숨고, 김프 카드가 전체 폭이 된다.

## 5. 주요 결정과 버린 대안

- **진입 김프는 `PositionCard` 콜백으로 받는다.** 버린 대안: 대시보드가 `/live` 를 직접 폴링하고 카드는 View 만 쓰기. 그러면 #201 이 카드 컨테이너에 넣은 404 언마운트(비 owner 가 매분 404 를 보내지 않게)·늦은 응답 무시·owner 캐시 보고를 대시보드로 옮겨야 해서 변경이 커진다. 같은 API 를 두 번 폴링하는 안도 버렸다.
- **owner 판정을 대시보드에서 다시 하지 않는다.** 칸이 비었는지를 CSS `:empty` 로 본다. `usePnlAccess` 로 배치를 정하면 판정 전·후, 실패 카드 같은 경우마다 카드 렌더 규칙과 어긋날 수 있다. 대가: owner 는 첫 응답이 올 때 김프 카드가 전체 폭에서 2/3 로 한 번 줄어든다.
- **redirects 는 307(임시).** 308 은 브라우저가 영구 캐시해 같은 경로를 나중에 다시 쓰기 어렵고, 개인 서비스라 검색 색인 이점이 없다. `/trackings/:path*` 하나로 `/trackings` 자체와 하위를 모두 잡는다(`:path*` = 0개 이상).
- **`PnlScreen` 은 `components/pnl/` 에 그대로.** `lib/pnl/*` 과 짝이고, 옮기면 import·테스트 경로만 바뀐다(이슈가 구현 판단으로 넘긴 항목).
- **차트 카드 제목 "BTC 김프 박스"는 그대로.** 이슈가 정하지 않았고 #199 범위다.
- 리뷰 보류: `StatTile` 의 `href`·`status` prop 은 지금 앱 코드가 안 쓰지만 공용 UI 부품의 API 라 남겼다.

## 6. 동작 확인 방법

Node 24 필요(Node 20 에서는 vitest worker 가 뜨지 않는다). `apps/web` 에서 `npm ci` 뒤:

```bash
npm --prefix apps/web run lint
npm --prefix apps/web run test     # 46 파일 375 테스트
npm --prefix apps/web run build
npm --prefix apps/web run test -- src/components/dashboard/Dashboard.test.tsx   # 카드 노출 · 진입 김프
```

옛 주소 이동(dev 서버와 standalone 서버 모두 확인함):

```bash
cd apps/web && npm run build && (cd .next/standalone && PORT=3214 node server.js &)
for p in /box /pnl /trackings /trackings/1; do curl -s -o /dev/null -w "$p %{http_code} %{redirect_url}\n" localhost:3214$p; done
# /box 307 …/ · /pnl 307 …/stats/history · /trackings 307 …/stats · /trackings/1 307 …/stats
```

화면은 fixture 를 꽂은 임시 페이지(`DashboardView` + `PositionCardView`)로 보유 중·보유 없음·좁은 폭을 캡처했다(dod.md 증거 로그 AC7).

## 7. 후속·리스크·함정

- **실계정 owner 화면은 아직 사람이 보지 않았다.** worker 는 owner 로그인을 할 수 없어 fixture 로 대신했다. 머지·재배포 뒤 owner 로그인으로 보유 중/보유 없음 카드와 진입 표시를 확인해야 한다.
- `onEntryPremium` 에 `useState` setter 를 그대로 넘긴다. 값이 숫자/undefined 라 괜찮지만, 함수 값을 넘기게 바꾸면 setter 가 updater 로 해석하니 주의.
- `useEntryPremiumReport` 는 값이 **바뀔 때마다** 알린다(undefined 로 돌아가는 것 포함). "값이 있을 때만 알리기"로 바꾸면 정리 뒤에도 진입선이 남는다 — `Dashboard.test.tsx` "보유 중이다가 다음 조회가 보유 없음·관측 대기·404 면" 테스트가 이것을 잡는다.
- `next dev` 는 `apps/web/AGENTS.md` 에 안내 블록을 다시 써 넣는다. 화면 확인 뒤 커밋에 섞이지 않게 되돌려야 한다.
- Next redirects 는 경로를 대소문자 구분 없이 맞춘다(`/BOX` 도 이동). 지금 문제는 없다.
