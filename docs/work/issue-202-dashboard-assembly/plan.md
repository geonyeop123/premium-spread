# #202 구현 계획 (결정 수준)

설계: [design.md](design.md) · 계약: [dod.md](dod.md) (FROZEN). 구현은 메인 세션이 태스크 순서대로 한다(위임 없음 — 태스크 5개, T2·T3 이 같은 파일을 이어 쓴다).
명령은 저장소 루트에서 Node 24 를 PATH 앞에 두고 실행한다.

## T1 헤더 메뉴 — AC1

- 파일: `apps/web/src/components/Header.tsx`, `apps/web/src/components/Header.test.tsx`
- `NAV_ITEMS` = `[{ href: '/', label: '대시보드' }, { href: '/stats', label: '거래통계', auth: true, owner: true }]`. 필터·`isActive` 는 그대로.
- 테스트 describe "헤더 메뉴": 비로그인 → 링크 이름 목록 `['대시보드']`, 로그인 denied·unknown → `['대시보드']`, owner → `['대시보드','거래통계']`·거래통계 href `/stats`,
  모든 경우 `/box`·`/pnl`·`/trackings` href 없음, `usePathname` 이 `/stats/history` 면 거래통계 `aria-current=page`.
- 검증: `npm --prefix apps/web run test -- src/components/Header.test.tsx`

## T2 PositionCard 진입 김프 알림 — AC3 의 기반

- 파일: `apps/web/src/components/position/PositionCard.tsx`
- `PositionCard({ onEntryPremium }: { onEntryPremium?: (entry: number | undefined) => void } = {})` — Loader·Poller 로 넘긴다.
- Poller: `live.data` 가 바뀔 때 `entryPremiumOf(live.data)` 를 알린다(effect). 언마운트(404 판정·로그아웃·사용자 변경) 때 `undefined`.
  `entryPremiumOf(live: AccountLive | null): number | undefined` = HOLDING 이고 observation 있으면 `observation.premium.entryPercent`. `lib/account/positionView.ts` 에 둔다.
- 콜백은 ref 로 들고 있어 부모 리렌더가 effect 를 다시 돌리지 않게 한다.

## T3 대시보드 조립 — AC2·AC3

- 파일: `apps/web/src/components/dashboard/Dashboard.tsx`(새), `Dashboard.test.tsx`(새), `apps/web/src/app/page.tsx`
- `DashboardView({ position, entryPremium }: { position: ReactNode; entryPremium?: number })`:
  `div.mx-auto.max-w-6xl.space-y-3.px-4.py-4` > (`div.flex.flex-col.gap-2.md:flex-row` > `div[data-testid=premium-slot].min-w-0.md:flex-[2]` > `PremiumCard entryPremium` +
  `div[data-testid=position-slot].min-w-0.md:flex-1.empty:hidden` > position) + `BoxChart entryPremium`.
- `Dashboard()`: `useState<number | undefined>()` → `DashboardView position={<PositionCard onEntryPremium={setEntry} />} entryPremium={entry}`.
- `app/page.tsx` → `<Dashboard />`.
- 테스트(PremiumCard·BoxChart 는 `vi.mock` 으로 받은 prop 을 data 속성에 적는 가짜, `apiClient` mock, `useAuth` mock):
  describe "카드 노출" — 비로그인(live 호출 0, slot 비어 있음, `empty:hidden` 클래스), 404(slot 비어 있음), 보유 중(slot 안 링크 `/stats`), 보유 없음("보유 없음").
  describe "진입 김프" — 보유 중 1.3 전달, 보유 없음·관측 대기·404·비로그인 undefined, 로그아웃 rerender → undefined, 다음 조회 실패 뒤 1.3 유지(fake timer 60초).
- 검증: `npm --prefix apps/web run test -- src/components/dashboard/Dashboard.test.tsx src/components/position/PositionCard.test.tsx`

## T4 옛 주소 이동 — AC4

- 파일: `apps/web/next.config.ts`, `apps/web/src/lib/legacyRedirects.test.ts`(새)
- `redirects()` 3개 규칙(`permanent: false`). 테스트는 `../../next.config` 를 import 해 `await config.redirects!()` 가 기대 배열과 같음을 단언.
- 검증: `npm --prefix apps/web run test -- src/lib/legacyRedirects.test.ts`

## T5 옛 화면 삭제 — AC6

- 삭제: `app/box/page.tsx`, `app/pnl/page.tsx`, `components/PremiumDisplay.tsx`·`PremiumChart.tsx`·`DashboardBoxTile.tsx`·`BoxTodayTiles.tsx`·`BoxTable.tsx`·`BoxTable.test.tsx`,
  `lib/box/boxTable.ts`·`boxTable.test.ts`. `lib/box/boxTiles.ts` 는 `positionText` 만, `boxTiles.test.ts` 는 `positionText` 테스트만 남긴다.
- 삭제 뒤 안 쓰이는 export 를 grep 으로 찾아 함께 지운다. `app/stats/history/page.tsx`·`app/stats/layout.tsx` 의 "#202" 주석 정리.
- 검증: `npm --prefix apps/web run lint`, `npm --prefix apps/web run test`(모듈 하나라 이것이 곧 전체), `npm --prefix apps/web run build`

## 마무리

- T3 화면 확인(AC5·AC7): 3214 dev 서버 + fixture 페이지(커밋 안 함) 캡처, curl; 이어서 standalone 서버로 curl.
- 문서: `README.md` §3 대시보드(Web), `.ai/PROJECT_STATUS.md` #202 줄(+#199~#201 줄의 "#202 에서" 문구는 그 이슈 줄이라 건드리지 않음), `ARCHITECTURE_DESIGN.md` web `/pnl` 서술.
