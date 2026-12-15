---
feature: 메뉴·주소·대시보드 조립과 옛 화면 정리
slug: issue-202-dashboard-assembly
status: FROZEN
frozen_at: 2026-12-15 (승인: 사용자 — 코디네이터 회신 msg_6c3f7492550f "이대로 승인". 조건: 문서 3곳 갱신, AC5 curl 을 standalone 빌드(node server.js)로도 확인 → AC5 에 반영)
verdict_commit: c8412166
source: https://github.com/geonyeop123/premium-spread/issues/202 · 이 디렉터리 design.md D1~D7
---

## 범위

**포함**

- 헤더 메뉴 재구성(대시보드 · 거래통계 owner 전용)
- 대시보드 `/` 조립: 김프 카드 + 내 포지션 카드(owner 로그인 때만, 아니면 김프 카드 전체 폭) 한 줄 + 박스 차트, 보유 중 진입 김프를 김프 카드·차트에 연결
- 옛 주소 이동 `/box`→`/`, `/pnl`→`/stats/history`, `/trackings`·`/trackings/*`→`/stats`
- 이슈가 정한 옛 화면 파일 삭제와 삭제로 안 쓰이게 된 함수·테스트 정리
- 문서: `README.md` 대시보드(Web) 절, `.ai/PROJECT_STATUS.md` #202 줄, `.ai/architecture/ARCHITECTURE_DESIGN.md` web 화면 서술

**제외**

- API·DB·Redis 변경, `globals.css` 토큰 추가, 차트·김프 카드·내 포지션 카드의 표시 규칙 변경(#199~#201 범위)
- 실계정 owner 로그인 화면 확인 — worker 가 할 수 없어 머지·재배포 뒤 코디네이터가 한다(task 지시)

## 기존 gate 조사

| 찾아본 것 | 있었나 | 쓸 수 있나 |
|---|---|---|
| architecture test | 있음 — root `architectureTest`(Kotlin 모듈만) | 아니오 — web 은 대상 밖 |
| lint 규칙 | 있음 — `apps/web/eslint.config.mjs`, `npm run lint` | 회귀 R1 |
| custom npm task | 있음 — `npm run test`(vitest jsdom), `npm run build`(next build, 타입 검사 포함) | test 는 신규 테스트 실행 수단, build 는 회귀 R3(삭제한 파일을 import 하는 곳이 남으면 실패) |
| CI job | 있음 — `.github/workflows/quality-gate.yml` 웹 잡: `npm ci`·lint·test·audit | 예 — 신규 vitest 가 CI 에서 돈다 |
| 기존 색 검사 | 있음 — `src/lib/noHexColors.test.ts`, `src/lib/noPaletteColors.test.ts` | 회귀 R2 에 포함 |
| 기존 헤더 테스트 | 있음 — `src/components/Header.test.tsx`(손익 링크 owner 노출) | 고쳐서 AC1 로 쓴다 |

## 수용기준

검증 명령은 저장소 루트에서 Node 24 를 PATH 앞에 두고 실행한다(Node 20 에서는 vitest worker 가 뜨지 않는다).

| # | 수용기준 (관찰 가능) | 근거 | 출처 | 티어 | 검증 수단 | 검증 명령 | 통과 조건 |
|---|---|---|---|---|---|---|---|
| AC1 | `Header` 렌더: 비로그인이면 링크가 "대시보드"(`/`) 하나다. 로그인했지만 owner 가 아니면(denied·unknown) 역시 "대시보드" 하나다. 로그인한 owner 면 "대시보드"(`/`)·"거래통계"(`/stats`) 두 개다. 어느 경우에도 `/box`·`/pnl`·`/trackings` 링크가 없다. 경로가 `/stats/history` 면 거래통계 링크가 `aria-current="page"` 다 | 이슈 "메뉴: 대시보드(`/`) · 거래통계(`/stats`, owner 만)", D1 | `요구` | T1 | `신규테스트` `src/components/Header.test.tsx` (describe "헤더 메뉴") | `npm --prefix apps/web run test -- src/components/Header.test.tsx -t "헤더 메뉴"` | exit 0 |
| AC2 | `Dashboard`(김프 카드·차트·live API mock): 김프 카드와 차트가 항상 렌더된다. 비로그인 → 내 포지션 칸이 비어 있고(`empty:hidden` 클래스로 숨어 김프 카드 전체 폭) `/account-pnl/live` 호출 0회. 로그인 비 owner(`/live` 404) → 내 포지션 칸이 비어 있다. owner 보유 중 → 칸에 내 포지션 카드(링크 `/stats`)가 있다. owner 보유 없음 → 칸에 "보유 없음" 카드가 있다 | 이슈 "대시보드: [김프 카드] [내 포지션 카드, owner 로그인 때만] 한 줄 + 차트. owner 가 아니면 김프 카드가 전체 폭", D3 | `요구` | T1 | `신규테스트` `src/components/dashboard/Dashboard.test.tsx` (describe "카드 노출") | `npm --prefix apps/web run test -- src/components/dashboard/Dashboard.test.tsx -t "카드 노출"` | exit 0 |
| AC3 | `Dashboard`: owner 보유 중 응답(`observation.premium.entryPercent = 1.3`)이면 김프 카드와 차트가 `entryPremium = 1.3` 을 받는다. 보유 없음·관측 대기(`observation = null`)·비 owner·비로그인이면 둘 다 `undefined` 를 받는다. 보유 중이던 사용자가 로그아웃하면 둘 다 `undefined` 로 돌아온다. 다음 조회가 실패해도 마지막 값 1.3 을 유지한다 | 이슈 "김프 카드·차트에 진입 김프 prop 연결(보유 중일 때 B 의 api 값)", README "최신 관측의 진입 김프", D2 | `요구` | T1 | `신규테스트` `src/components/dashboard/Dashboard.test.tsx` (describe "진입 김프") | `npm --prefix apps/web run test -- src/components/dashboard/Dashboard.test.tsx -t "진입 김프"` | exit 0 |
| AC4 | `next.config.ts` 의 `redirects()` 가 정확히 3개 규칙 `/box`→`/`, `/pnl`→`/stats/history`, `/trackings/:path*`→`/stats` 를 `permanent: false` 로 낸다 | 이슈 "옛 주소 이동", D4 | `요구` | T1 | `신규테스트` `src/lib/legacyRedirects.test.ts` | `npm --prefix apps/web run test -- src/lib/legacyRedirects.test.ts` | exit 0 |
| AC5 | 3214 포트에 띄운 (a) web dev 서버와 (b) `npm run build` 결과물 standalone 서버(`node .next/standalone/server.js`, 차례로 띄움)에 각각 `curl -s -o /dev/null -w '%{http_code} %{redirect_url}'` 로 `/box`·`/pnl`·`/trackings`·`/trackings/1` 을 부르면 각각 `307 http://localhost:3214/`·`307 …/stats/history`·`307 …/stats`·`307 …/stats` 가 나온다 | 이슈 완료 기준 "옛 주소 3개 이동", task "curl 로 상태 코드와 Location 확인", 승인 조건 "standalone 빌드에서도" | `요구` | T2 | 재현 명령(서버 필요) | `curl -s -o /dev/null -w '%{http_code} %{redirect_url}\n' http://localhost:3214/box` (경로 4개 반복) | 서버 (a)·(b) 각각 출력 4줄이 기대값과 같다 |
| AC6 | 이슈가 정한 삭제 대상이 브랜치에서 지워져 있다: `app/box/page.tsx`, `app/pnl/page.tsx`, `components/PremiumDisplay.tsx`, `PremiumChart.tsx`, `DashboardBoxTile.tsx`, `BoxTodayTiles.tsx`, `BoxTable.tsx`, `BoxTable.test.tsx`, `lib/box/boxTable.ts`, `boxTable.test.ts`. `lib/box/boxTiles.ts` 에는 `positionText` 외 export 가 없다 | 이슈 "삭제", D5 | `요구` | T2 | 재현 명령 | `git diff --name-status origin/dev...HEAD -- apps/web/src` | 위 10개 파일이 `D` 로 나온다. `grep -n "^export" apps/web/src/lib/box/boxTiles.ts` 출력이 `positionText` 한 줄 |
| AC7 | 3214 dev 서버(상시 api 8080 읽기만)와 커밋하지 않는 fixture 페이지를 headless Chrome 으로 캡처한다: 비로그인 `/`(김프 카드 전체 폭 + 차트, 메뉴 대시보드만), fixture 보유 중(카드 2개 한 줄 2:1, 김프 카드 "진입 … 대비" 줄과 ▼진입, 차트 "내 진입" 칩), fixture 보유 없음(카드 2개, 진입 표시 없음), 좁은 폭(390px) 보유 중(카드 세로로 쌓임) | 이슈 완료 기준 "실제 화면 확인: 비로그인/일반 회원/owner 메뉴·카드, 보유 중·보유 없음" 중 worker 가 할 수 있는 부분 | `요구` | T3 | 기록 — 캡처 파일(scratchpad) + 증거 로그 + PR 본문 | 해당 없음(관찰 기록) | 캡처 4장 경로와 관찰 내용이 증거 로그에 있음 |

**기준 개수**: 7개

**분할하지 않는 이유**: 해당 없음(8개 이하)

**티어 강등 사유**

- AC5 → T2: Next redirects 는 서버 라우팅이 처리해 jsdom 단위 테스트로 잴 수 없다. 규칙 목록은 AC4 가 T1 으로 재고, 실제 이동은 dev 서버가 필요하다.
- AC6 → T2: 파일이 없다는 것 자체를 재는 테스트는 의미가 없고, 삭제한 파일을 import 하는 곳이 남으면 R3(build)·R2(test)가 실패한다. 삭제 목록 대조는 diff 로 사람이 재현한다.
- AC7 → T3: 레이아웃(한 줄 2:1·전체 폭·쌓임)은 jsdom 이 계산하지 않는다. 노출·prop 은 AC1~AC3 이 T1 으로 잰다.
  일반 회원 실화면은 회원가입이 상시 DB 에 쓰므로 하지 않고 AC1·AC2 로 대신한다. 실계정 owner 화면은 머지·재배포 뒤 코디네이터가 확인한다.

## 검사 산출물

해당 없음.

## 회귀 방어선

| # | 지켜야 할 동작 | 검증 명령 |
|---|---|---|
| R1 | web lint 통과 | `npm --prefix apps/web run lint` |
| R2 | web 전체 테스트 통과(hex·팔레트 색 검사 포함) | `npm --prefix apps/web run test` |
| R3 | web 빌드(타입 검사) 통과 | `npm --prefix apps/web run build` |

## 증거 로그

명령은 저장소 루트, Node 24.23.0. 

**AC1** — RED(구현 전, 8e02a717 + 새 테스트): `npm --prefix apps/web run test -- src/components/Header.test.tsx -t "헤더 메뉴"` → `Tests 4 failed (4)`,
`AssertionError: expected [ '대시보드', '박스' ] to deeply equal [ '대시보드' ]`, owner 는 `[ '대시보드', '박스', '손익' ]` ≠ `[ '대시보드', '거래통계' ]`.
GREEN(c8412166): exit 0, `Tests 4 passed (4)`.

**AC2·AC3** — RED(빈 `Dashboard` 뼈대: 김프 카드·차트만): `Tests 7 failed | 1 passed (8)` — `Unable to find an element by: [data-testid="position-slot"]`(4건),
`expected { card: 'undefined', … } to deeply equal { card: '1.3', chart: '1.3' }`, `expected 'undefined' to be '1.3'`, `expected +0 to be 2`.
리뷰 반영으로 "보유 중 → 보유 없음·관측 대기·404 전이" 테스트를 더했고, 코드를 `if (entry !== undefined)` 로 망가뜨리면 그 테스트만 실패함을 확인했다(`1 failed | 8 passed`).
GREEN(c8412166): "카드 노출" exit 0 `4 passed | 5 skipped (9)`, "진입 김프" exit 0 `5 passed | 4 skipped (9)`.

**AC4** — RED: `AssertionError: expected undefined to be type of 'function'`(redirects 없음). GREEN(c8412166): exit 0, `Tests 1 passed (1)`.

**AC5** (T2) — (a) dev 서버 `next dev -p 3214`:
```
/box -> 307 http://localhost:3214/
/pnl -> 307 http://localhost:3214/stats/history
/trackings -> 307 http://localhost:3214/stats
/trackings/1 -> 307 http://localhost:3214/stats
/box?x=1 -> 307 http://localhost:3214/?x=1
```
(b) `npm run build` 뒤 `.next/standalone` 에서 `PORT=3214 node server.js`:
```
/box -> 307 http://localhost:3214/
/pnl -> 307 http://localhost:3214/stats/history
/trackings -> 307 http://localhost:3214/stats
/trackings/1 -> 307 http://localhost:3214/stats
```
두 서버 모두 확인 뒤 내렸다(상시 3000 web 은 건드리지 않음).

**AC6** (T2) — `git diff --name-status origin/dev...HEAD -- apps/web/src` 의 `D` 10줄: app/box/page.tsx, app/pnl/page.tsx, components/BoxTable.test.tsx, BoxTable.tsx,
BoxTodayTiles.tsx, DashboardBoxTile.tsx, PremiumChart.tsx, PremiumDisplay.tsx, lib/box/boxTable.test.ts, boxTable.ts. `boxTiles.ts` export 는 `positionText` 한 줄.

**AC7** (T3) — 캡처(scratchpad, 커밋 안 함): 
- `/tmp/claude-1000/s/042135757313/scratchpad/202-anon-dashboard.png` — 비로그인 `/`: 메뉴 "대시보드" 하나, 김프 카드 전체 폭(진입 표시 없음), 박스 차트(내 진입 칩 없음).
- `/tmp/claude-1000/s/042135757313/scratchpad/202-owner-holding.png` — fixture 보유 중: 김프 카드 : 내 포지션 카드 = 2:1 한 줄, 두 카드 높이 같음, "진입 1.30% 대비 +0.2x%p" 줄·▼진입(노랑), 차트 "내 진입 김프" 칩과 "진입 1.30%" 점선.
- `/tmp/claude-1000/s/042135757313/scratchpad/202-owner-flat.png` — fixture 보유 없음: 카드 2개, "보유 없음"·누적 확정·마지막 정리 막대, 김프 카드·차트에 진입 표시 없음.
- `/tmp/claude-1000/s/042135757313/scratchpad/202-owner-holding-narrow.png` — 390px 보유 중: 김프 카드 → 내 포지션 카드 → 차트 세로로 쌓임.
캡처 중 상시 api(8080)는 공개 김프 API 를 읽기만 했다. fixture 페이지는 지웠다.

**회귀**(c8412166): R1 `npm --prefix apps/web run lint` exit 0 · R2 `npm --prefix apps/web run test` exit 0 `Test Files 46 passed (46)`, `Tests 375 passed (375)` · R3 `npm --prefix apps/web run build` exit 0(라우트 `/`·`/login`·`/register`·`/stats`·`/stats/history`).

## 판정

```
DoD VERDICT: issue-202-dashboard-assembly @ c8412166
  수용기준 표:     7개  (T1 4 · T2 2 · T3 1 · T4 0)
  T1/T2 자동:      6개 중 6개 PASS
  T3 기록 제출:    1개 중 1건
  T4 사람 확인:    0개
  변경 요청:       0건
  => VERIFIED
```

실계정 owner 로그인 화면 확인은 계약 밖(범위 제외)이며 머지·재배포 뒤 코디네이터가 한다.
