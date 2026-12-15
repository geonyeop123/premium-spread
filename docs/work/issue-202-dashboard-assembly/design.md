# 메뉴·주소·대시보드 조립과 옛 화면 정리 — 설계

이슈 [#202](https://github.com/geonyeop123/premium-spread/issues/202) · 상위 #196 wave 3(화면 개편 마지막) · 선행 #197~#201 전부 머지됨.
결정 요약 `docs/work/web-screen-restructure/README.md` §메뉴·§대시보드, 시안 `mockups/dashboard.html`(A안). 이슈 본문 "정해진 것"은 사용자 결정이다.
여기에는 그 결정을 코드로 옮길 때 이 세션이 정한 것만 적는다.

## 트랙

**M** — web 단일 모듈. 새 컴포넌트 1개 + 헤더·대시보드 페이지·`next.config.ts`·`PositionCard` 수정 + 옛 화면 파일 약 12개 삭제(300줄·8파일 초과).
API·스키마·인증·금액 계산 변경 없음(owner 판정은 기존 404 규칙 재사용).

## 결정

**D1 메뉴.** `NAV_ITEMS = [{ '/', 대시보드 }, { '/stats', 거래통계, auth, owner }]`. 노출 규칙은 지금 헤더 필터 그대로(`auth` = 로그인,
`owner` = `usePnlAccess() === 'owner'`, 지금 `/pnl` 판정과 같다). 활성 표시도 지금 `isActive`(접두 일치) 그대로라 `/stats/history` 에서도 거래통계가 활성이다.

**D2 진입 김프 전달 — `PositionCard` 가 알린다.** 대시보드의 김프 카드·차트는 보유 중일 때 내 진입 김프가 필요하고, 그 값은 내 포지션 카드가
이미 60초마다 읽는 `GET /account-pnl/live` 에 있다(`holding.observation.premium.entryPercent` — README "최신 관측의 진입 김프"). 같은 API 를 두 번 폴링하지 않으려고
`PositionCard` 에 선택 prop `onEntryPremium?: (entry: number | undefined) => void` 를 더한다.
- 값: `state = HOLDING` 이고 `observation` 이 있을 때 `observation.premium.entryPercent`, 그 밖(보유 없음, 관측 대기, 비 owner, 비로그인, 아직 응답 없음)은 `undefined`.
- 조회가 실패해도 마지막 응답의 값을 유지한다(카드가 마지막 값을 유지하는 것과 같다).
- 폴링 컴포넌트가 내려갈 때(404 판정, 로그아웃·사용자 변경) `undefined` 를 알린다 — 이전 사용자의 진입선이 남지 않게.
- 대안(대시보드가 `/live` 를 직접 폴링하고 카드는 View 만 쓰기)은 #201 이 카드 컨테이너에 넣은 404 언마운트·늦은 응답 무시·owner 캐시 보고를 옮겨야 해 변경이 커진다.

**D3 대시보드 구성.** 새 `components/dashboard/Dashboard.tsx`:
- `Dashboard`(client): `entryPremium` state 를 두고 `DashboardView` 에 `position={<PositionCard onEntryPremium={set} />}` 와 함께 넘긴다.
- `DashboardView({ position, entryPremium })`: 카드 줄 + `BoxChart entryPremium`. 화면 확인용 fixture 페이지가 `PositionCardView` 를 직접 꽂을 수 있게 분리한다.
- 카드 줄: `flex flex-col md:flex-row gap-2`. 김프 카드 `md:flex-[2]`, 내 포지션 칸 `md:flex-1` + **`empty:hidden`**.
  `PositionCard` 가 아무것도 그리지 않으면(비로그인·비 owner·첫 응답 전) 칸이 비어 숨고 김프 카드가 전체 폭이 된다 — owner 판정을 대시보드가 따로 하지 않는다.
  비율 2:1 과 760px 아래 한 줄 쌓기는 시안 `.hero` 그대로(Tailwind `md` = 768px).
- `app/page.tsx` 는 `<Dashboard />` 만 렌더한다. 차트 카드 제목 "BTC 김프 박스"는 그대로 둔다(#199 범위, 이슈가 정하지 않음).

**D4 옛 주소 이동 — `next.config.ts` redirects, 307.** `/box`→`/`, `/pnl`→`/stats/history`, `/trackings/:path*`→`/stats`(`:path*` 는 `/trackings` 자체도 맞는다).
`permanent: false`(307): 308 은 브라우저가 영구 캐시해 나중에 같은 경로를 다시 쓰기 어렵다. 개인 서비스라 검색 색인 이점이 없다. 쿼리는 Next 가 그대로 넘긴다.
목록은 단위 테스트가 `next.config.ts` 를 import 해 단언하고, 실제 동작은 dev 서버에 curl 로 확인한다(T3).

**D5 삭제.** 이슈 목록 그대로: `app/box/**`, `app/pnl/**`, `components/PremiumDisplay.tsx`, `PremiumChart.tsx`, `DashboardBoxTile.tsx`, `BoxTodayTiles.tsx`,
`BoxTable.tsx`(+test), `lib/box/boxTable.ts`(+test). `lib/box/boxTiles.ts` 는 `positionText`(김프 카드가 씀)만 남기고 `boxTodayTiles`·`dashboardBoxTile`·`TileSpec`·내부 도우미와
그 테스트를 지운다. 공용 파일 점검 결과 `StatTile`(PnlScreen 이 쓰고 김프 카드는 `StatusKind` 타입만 씀. `href`·`status` prop 은 지금 앱 코드가 안 쓰지만 공용 UI 부품의 API 라 남긴다 — 리뷰 보류), `ChartParts`·`premiumSeries`·`boxApi`(BoxChart) 는 계속 쓰여 남는다.
삭제 뒤 export 가 아무 데서도 안 쓰이는 것이 생기면 함께 지운다(구현 때 grep 으로 확인).

**D6 `PnlScreen` 위치는 그대로.** `components/pnl/*` 는 `lib/pnl/*`(손익 장부 API·판정)와 짝이고, 옮기면 #201 이 만든 import 와 테스트 경로가 함께 바뀌어 이력만 흐려진다.
`app/stats/history/page.tsx` 의 "#202 에서 정리" 주석만 고친다.

**D7 색·표기.** 새 색 없음. 기존 `noHexColors`·`noPaletteColors` 테스트가 새 파일에도 적용된다.

## 화면 확인(T3)

owner 로그인은 worker 가 할 수 없다. 3214 포트 web dev 서버(상시 api 8080 을 읽기만 함)로
- 비로그인 `/`(김프 카드 전체 폭 + 차트), 헤더 메뉴(대시보드만)
- 커밋하지 않는 임시 fixture 페이지: `DashboardView` 에 `PositionCardView`(보유 중 fixture) + `entryPremium` → 카드 2개 한 줄·김프 카드 진입 대비 줄·▼진입·차트 내 진입 칩,
  보유 없음 fixture → 진입 표시 없음
을 headless Chrome 으로 캡처한다. 일반 회원 화면은 단위 테스트로 대신한다(회원가입은 상시 DB 에 쓰므로 하지 않는다).
옛 주소 3개(+`/trackings/1`)는 curl 로 상태 코드와 Location 을 확인한다. 실계정 owner 화면 확인은 머지·재배포 뒤 코디네이터가 한다.

## 열린 결정

없음. 이슈 "정해진 것"이 메뉴·구성·이동·삭제를 모두 정했고, 위 D2~D6 은 구현 판단(이슈가 구현 판단으로 넘긴 PnlScreen 위치 포함)이다.
