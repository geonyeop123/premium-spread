---
feature: web 쓰지 않는 코드 제거, 중복 포맷터·차트 통합, 신선도 판정
slug: issue-223-web-cleanup
status: FROZEN
frozen_at: 2026-12-16 (코디네이터 승인 msg_f44a2f01d2e4, 조건 3개 반영: AC1·AC21·AC22)
verdict_commit:
source: https://github.com/geonyeop123/premium-spread/issues/223
---

## 범위

**포함**

- 동작 3건: 김프 카드 신선도 서버 시각 판정(D1·D2), 손익 차트 첫 로드 때만 맞춤(D3·D4), 손익 접근 판별 재시도(D5)
- 삭제: axios, `public/` svg 5개, 안 쓰는 export 3개, 테스트 전용 코드, 옛 주석, README 재작성(D6~D9)
- 중복 통합: 부호 색·금액 포맷터·KST·상태 표식·화면 알림·손익 차트, 큰 파일 분할, 매직 넘버, `LedgerState` 타입(D10~D17)
- 테스트 정리 4건(D18~D20)

**제외**

- 백엔드 전부(stale 필드 추가 포함), `.ai/PROJECT_STATUS.md`의 다른 이슈 줄
- 화면 문구·레이아웃 변경(통합으로 생기는 원화 0 표기·색 외)

## 기존 gate 조사

| 찾아본 것 | 있었나 | 쓸 수 있나 |
|---|---|---|
| architecture test | 있음(`./gradlew architectureTest`) — Kotlin 모듈 대상 | 아니오. web 파일은 대상이 아니다 |
| lint 규칙 | 있음 — `apps/web/eslint.config.mjs`, `npm run lint` | 예 (AC17) |
| custom npm task | `npm test`(vitest, jsdom), `npm run build`(next build) | 예 |
| CI job | `quality-gate.yml`이 Node 24로 `npm ci`·lint·test·audit, Docker image job이 web 이미지 빌드(`apps/web/Dockerfile`) | 예. PR CI 결과로 Dockerfile 변경(D6)을 확인한다 |
| 색 토큰 검사 | `noHexColors.test.ts`·`noPaletteColors.test.ts` | 예 — 새 컴포넌트도 `npm test`로 같이 검사된다 |

## 수용기준

검증 명령은 `apps/web`에서 Node 24로 실행한다(이 머신은 `~/.cache/node24`의 Node 24.24.0을 PATH 앞에 둔다).

| # | 수용기준 (관찰 가능) | 근거 | 출처 | 티어 | 검증 수단 | 검증 명령 | 통과 조건 |
|---|---|---|---|---|---|---|---|
| AC1 | 응답 `Date` 헤더가 PC 시각보다 30초 앞서면 `serverNow()`가 `Date.now()+30초`(±1초)를 돌려준다. 헤더가 없거나 파싱되지 않으면 브라우저 시계(`Date.now()`)로 돌아간다. 304 응답이나 `Age` 헤더가 있는(캐시가 낸) 응답은 앞서 기록한 차이를 바꾸지 않는다 | D1, 계약 승인 조건 2 | `요구` | T1 | `신규테스트` `src/lib/serverClock.test.ts` › `Date 헤더로 서버 시각 차이를 기록한다`, `Date 헤더가 없거나 깨졌으면 브라우저 시계로 돌아간다`, `304 응답의 Date 로는 갱신하지 않는다`, `캐시가 낸 응답(Age)의 Date 로는 갱신하지 않는다` | `npx vitest run src/lib/serverClock.test.ts` | exit 0, 4 passed 이상 |
| AC2 | `apiClient` 응답(성공·실패 모두)의 `Date` 헤더가 `serverNow()`에 반영된다 | D1 | `추론` | T1 | `신규테스트` `src/lib/api.test.ts` › `응답 Date 헤더로 서버 시각을 기록한다` | `npx vitest run src/lib/api.test.ts -t "Date 헤더"` | exit 0, 1 passed |
| AC3 | PC 시각이 서버보다 30초 늦고 시세 `observedAt`이 서버 시각 5초 전이면 김프 카드가 "실시간", 서버 시각 15초 전이면 "지연"을 보인다(PC 시각으로는 반대 판정) | D1 | `요구` | T1 | `신규테스트` `src/components/dashboard/PremiumCard.test.tsx` › `신선도는 PC 시계가 아니라 서버 시각으로 판정한다` | `npx vitest run src/components/dashboard/PremiumCard.test.tsx -t "서버 시각"` | exit 0, 1 passed |
| AC4 | 손익 차트는 첫 데이터에서 `fitContent()`를 1번 부르고, 이후 점이 바뀌어도(폴링) 다시 부르지 않으며 `setData`만 한다 | D3·D4 | `요구` | T1 | `신규테스트` `src/components/chart/PnlLineChart.test.tsx` › `처음 데이터에서만 화면을 맞추고 갱신 때는 줌을 둔다` | `npx vitest run src/components/chart/PnlLineChart.test.tsx` | exit 0, 1 passed 이상 |
| AC5 | `NetPnlChart.tsx`·`PnlCurveChart.tsx`가 없고 두 화면이 `PnlLineChart`를 쓴다. `netPnlPoints`·`curvePoints`가 `toLinePoints` 하나로 바뀌고, 순서가 섞인 입력을 시각 오름차순·같은 초 마지막 값으로 낸다 | D4 | `요구` | T1 | `신규테스트` `src/lib/chart/linePoints.test.ts` + 파일 부재 | `npx vitest run src/lib/chart/linePoints.test.ts && test ! -e src/components/stats/NetPnlChart.tsx && test ! -e src/components/pnl/PnlCurveChart.tsx && ! grep -rnE "netPnlPoints\|curvePoints" src` | exit 0 |
| AC6 | 손익 접근 판별이 5xx로 실패하면 `PNL_ACCESS_RETRY_MS`(30초) 뒤 summary를 다시 조회하고, 200이면 owner가 된다. 그 사이 로그아웃하면 재조회하지 않는다 | D5 | `요구` | T1 | `신규테스트` `src/lib/pnl/usePnlAccess.test.tsx` › `판별이 일시 실패하면 30초 뒤 다시 조회한다`, `재시도 대기 중 로그아웃하면 다시 조회하지 않는다` | `npx vitest run src/lib/pnl/usePnlAccess.test.tsx` | exit 0, 기존 7 + 신규 2 passed |
| AC7 | `axios`가 `package.json`·`package-lock.json`·`src`에 없고 `npm ls axios`가 비어 있다 | D6 | `요구` | T1 | `기존` npm | `npm ls axios; ! grep -rn axios package.json src` | `npm ls` 출력에 axios 없음(`(empty)`), grep 0건 |
| AC8 | `public/`의 svg 5개와 `Dockerfile`의 public COPY 줄이 없고, CI web 이미지 빌드가 통과한다 | D6 | `요구` | T1 | `기존` CI Docker image job | `test ! -e public && ! grep -n public Dockerfile` + PR CI `docker image (web)` | exit 0, CI 녹색 |
| AC9 | `DashboardView`·`StatsCurrentView`·`getAccessToken`이 export되지 않는다 | D7 | `요구` | T1 | `신규스크립트` grep | `! grep -rnE "export (function\|const) (DashboardView\|StatsCurrentView\|getAccessToken)" src && ! grep -rn "DashboardView" src` | exit 0 |
| AC10 | `StatTile`에 `href`·`status` prop이 없고, `mergeAggregationRows`에 `mode` 인자가 없고, `hasMore`가 `src`에 없고, `liveFixtures.ts`가 `src/test/`에만 있다 | D8 | `요구` | T1 | `신규스크립트` grep | `! grep -nE "href\|status" src/components/StatTile.tsx && ! grep -rn "'prepend'\|hasMore" src && test -e src/test/liveFixtures.ts && test ! -e src/lib/account/liveFixtures.ts` | exit 0 |
| AC11 | 옛 대시보드 주석이 없고 README가 create-next-app 기본 문구가 아니며 실행·standalone 배포·`/api` rewrite를 설명한다 | D9 | `요구` | T1 | `신규스크립트` grep | `! grep -rn "옛 대시보드" src && ! grep -n "create-next-app\|vercel" README.md && grep -n "standalone" README.md && grep -n "/api" README.md` | exit 0 |
| AC12 | 부호 색 판정이 `toneOf` 하나다. 원화는 정수 반올림 뒤 판정·표시한다(0.4 → `0원`·flat, −0.6 → `-1원`·down) | D10 | `요구` | T1 | `신규테스트` `src/lib/format.test.ts` › `toneOf 는 보이는 자릿수로 반올림해 판정한다`, `formatSignedKrw 는 정수로 반올림한 뒤 부호를 붙인다` + grep | `npx vitest run src/lib/format.test.ts && ! grep -rnE "function (krwTone\|signTone)\|const krwTone" src` | exit 0 |
| AC13 | 금액 포맷터가 `format.ts`에 모이고 로컬 `num`·`usdt`·`usdtAmount`·`formatKrwOrDash`가 없다. 환율 표시(BoxChart 툴팁, 김프 카드 환율)가 `formatFxRate`를 쓴다 (CR1로 개정) | D11 | `요구` | T1 | `신규테스트` `src/lib/format.test.ts` › `formatFxRate`·`orDash`, `src/lib/dashboard/premiumCard.test.ts` › `환율 줄은 원/달러 환율을 소수 둘째 자리 원 단위로 보인다` + grep | `npx vitest run src/lib/format.test.ts src/lib/dashboard/premiumCard.test.ts && ! grep -rnE "function (num\|usdt\|usdtAmount\|formatKrwOrDash)\b\|const (num\|usdt\|usdtAmount) =" src && ! grep -n "formatUsd" src/components/BoxChart.tsx` | exit 0 |
| AC14 | KST 오프셋 상수가 `lib/time.ts` 한 곳에만 있고, `kstDate`라는 이름이 없으며 `kstDay`·`kstMonthDay`가 있다 | D12 | `요구` | T1 | `신규테스트` `src/lib/time.test.ts` + grep | `npx vitest run src/lib/time.test.ts && [ "$(grep -rnE '9 \* (60 \* 60\|HOUR_MS\|3600)' src --include=*.ts --include=*.tsx \| grep -v test \| wc -l)" = 1 ] && ! grep -rn "kstDate\b" src` | exit 0 |
| AC15 | `StatusKind`·`STATUS_DOT_CLASS`가 `lib/status.ts`에만 정의되고 `src/lib`가 `@/components`를 import하지 않는다 | D13 | `요구` | T1 | `신규스크립트` grep | `[ "$(grep -rnE '(type StatusKind\|STATUS_DOT_CLASS)\s*[=:]' src \| wc -l)" = 2 ] && ! grep -rn "@/components" src/lib --include=*.ts --include=*.tsx \| grep -v "\.test\."` | exit 0 |
| AC16 | 화면 알림·인증 흐름이 `ScreenNotice`로 모이고, `StatsCurrent.tsx`·`BoxChart.tsx`가 각 300줄 이하이며, 매직 넘버(`'BTC'`·`size: '20'`·`30_000`·"60초" 문구 리터럴)가 상수로 바뀌고, `as LedgerState` 캐스트가 없다 | D14~D17 | `요구` | T1 | `신규스크립트` wc·grep | `[ $(wc -l < src/components/stats/StatsCurrent.tsx) -le 300 ] && [ $(wc -l < src/components/BoxChart.tsx) -le 300 ] && ! grep -rn "as LedgerState\|size: '20'\|function Notice" src && ! grep -n "'BTC'" src/components/BoxChart.tsx && ! grep -n "30_000" src/components/position/PositionCard.tsx && ! grep -rn "60초" src --include=*.tsx \| grep -v test` | exit 0 |
| AC17 | web lint가 통과한다 | 이슈 완료 기준 | `요구` | T1 | `기존` | `npm run lint` | exit 0 |
| AC18 | web 테스트 전체가 통과한다(정리한 테스트 D18~D20 포함: BoxChart 고정 시각·가짜 interval, 칩 개수/진입선 분리, redirect 경로 매칭, StatTile 링크 테스트 제거) | 이슈 완료 기준, D18~D20 | `요구` | T1 | `기존` + 바뀐 테스트 | `npm test` | exit 0, 실패 0 |
| AC19 | web 빌드가 통과한다 | 이슈 완료 기준 | `요구` | T1 | `기존` | `npm run build` | exit 0 |
| AC20 | 실제 화면: 손익 차트(/stats)를 확대·이동한 뒤 60초 폴링이 한 번 지나도 보이는 시간 범위가 그대로다. 대시보드 김프 카드는 브라우저 시계를 30초 앞당기거나 늦춰도 신선한 시세를 "실시간"으로 보인다 | 이슈 완료 기준 | `요구` | T3 | `신규스크립트` 범위 밖 — 기록된 관찰: Playwright headless chromium 스크린샷·로그 (`docs/work/issue-223-web-cleanup/evidence/`) | 실행 절차는 증거 로그에 기록 | 폴링 전후 visible range 같음, 시계 ±30초에서 "실시간" |
| AC21 | `public/` COPY 줄을 지운 `apps/web/Dockerfile`로 저장소 루트에서 이미지를 빌드할 수 있고, 그 컨테이너가 기동해 HTTP 요청에 응답한다 | D6, 계약 승인 조건 1 (로컬 배포 스크립트가 이 Dockerfile을 쓴다) | `요구` | T2 | `신규스크립트` docker 실측 (`evidence/docker-build.log`) | `docker build -f apps/web/Dockerfile -t ps-web-223 .` 뒤 `docker run -d -p 13223:3000 ps-web-223` (상시 3000 포트와 겹치지 않게) → `curl -s -o /dev/null -w '%{http_code}' localhost:13223/` → 컨테이너 정리 | build exit 0, HTTP 200 |
| AC22 | PR 본문에 "0.5원 미만 원화 손익 표시가 `+0원`(초록)에서 `0원`(회색)으로 바뀐다"는 표시 변경 절이 따로 있다 | D10, 계약 승인 조건 3 | `요구` | T1 | `신규스크립트` gh | `gh pr view --json body -q .body \| grep -n "0원"` | 표시 변경 절 1건 |

**기준 개수**: 22개

**분할하지 않는 이유**: 이슈 하나(#223)가 동작 3건·삭제·통합·테스트 정리를 한 단위로 정했다. 통합 대상(포맷터·KST·상태 표식·손익 차트)이 같은 화면 파일(`StatsCurrent`·`PnlScreen`·`PositionCard`·`BoxChart`)에 겹쳐 있어, 나누면 같은 파일을 여러 PR이 고친다.

**티어 강등 사유**

- AC20 → T3: 상시 web(3000)·api(8080)는 내리거나 재시작할 수 없고 `/stats` 손익 차트는 owner 로그인이 필요하다(로그인은 상시 api의 Redis에 refresh session을 쓴다). 그래서 #211처럼 자체 node:24 컨테이너 안에서 web 개발 서버를 띄우고, 컨테이너 안 `localhost:8080`에 `/members/me`·`/account-pnl/*`·`/premiums/*`를 흉내 내는 mock api(응답 `Date` 헤더는 실제 시각)를 둬서 Playwright로 관찰한다. 브라우저 시계는 Playwright `clock`으로 ±30초 옮긴다. 60초 폴링은 실제로 기다린다.

## 회귀 방어선

| # | 지켜야 할 동작 | 검증 명령 |
|---|---|---|
| R1 | 기존 web 테스트(409건, 이 작업에서 지우거나 옮긴 테스트 제외)가 통과한다. 화면 분할(D15) 뒤에도 `StatsCurrent.test.tsx`·`BoxChart.test.tsx`·`PnlScreen.test.tsx`·`Dashboard.test.tsx`가 같은 단언으로 통과한다 | `npm test` (AC18과 같은 실행) |
| R2 | 색 토큰 검사(hex·팔레트 금지)가 새 파일에도 통과한다 | `npx vitest run src/lib/noHexColors.test.ts src/lib/noPaletteColors.test.ts` |

## 변경 요청

### CR1 — AC13 판정 명령의 `premiumCard.ts` grep 범위 (2026-12-16, 승인됨)

- **문제:** AC13 판정 명령 끝의 `! grep -n "formatUsd" ... src/lib/dashboard/premiumCard.ts`는 부분 문자열 검사라서 환율 줄뿐 아니라
  같은 파일의 바이낸스 가격 줄(`바이낸스 ${formatUsd(premium.foreignPrice)} USDT`)에도 걸린다. 이 줄은 원/달러 환율이 아니라
  USDT 가격이라 D11의 의도(환율 표시는 `formatFxRate`)와 무관하다. USDT 포맷터 이름은 모두 `formatUsd`로 시작해(`formatUsdtPrice`
  포함) 어떤 USDT 포맷터로 바꿔도 이 grep은 실패한다. 환율 줄은 이미 `formatFxRate(premium.fxRate)`를 쓴다.
- **제안:** `premiumCard.ts` 부분을 환율 줄 단언으로 좁힌다. 바이낸스 가격 표시(`44,429.15 USDT`, 소수 2자리 고정)는 그대로 둔다.
  - 기존: `! grep -n "formatUsd" src/components/BoxChart.tsx src/lib/dashboard/premiumCard.ts`
  - 변경: `! grep -n "formatUsd" src/components/BoxChart.tsx && grep -n "formatFxRate(premium.fxRate)" src/lib/dashboard/premiumCard.ts && ! grep -n "formatUsd(premium.fxRate)" src/lib/dashboard/premiumCard.ts`
- **대안:** 바이낸스 가격 줄을 다른 이름의 포맷터로 바꾸는 것은 grep을 피하려는 이름 바꾸기일 뿐이라 택하지 않는다.
- **승인:** 코디네이터 msg_be1b84478f44(2026-12-16). 이슈가 고치라고 한 것은 KRW 환율을 USD 포맷터로 그리는 오류이고 바이낸스
  USDT 가격 표시는 대상이 아니다. 조건: `premiumCard.ts` 부분은 grep 대신 환율 줄 표시값을 단언하는 단위 테스트로 판정한다.
  → AC13 행을 `premiumCard.test.ts` › `환율 줄은 원/달러 환율을 소수 둘째 자리 원 단위로 보인다`로 개정했다(`BoxChart.tsx` grep은 유지).

## 증거 로그

> 구현 중 append only.

| 시각 | 기준 | 명령 / 절차 | 결과 |
|---|---|---|---|
| 2026-12-16 | AC1~AC16 | `evidence/ac-commands.log` (HEAD bb60608a, apps/web, Node 24.24.0) | 16건 모두 exit 0. AC1 6 passed, AC2 2 passed, AC3 2 passed, AC4 2 passed, AC5 2 passed, AC6 11 passed(기존 7·신규 2 포함), AC7 `npm ls axios` → `(empty)`, AC12 14 passed, AC13 39 passed(CR1 개정 명령), AC14 5 passed, grep 기준(AC8~AC11·AC15·AC16) 위반 0건 |
| 2026-12-16 | AC17·AC18·AC19·R1 | `npm run lint && npm test && npm run build` 한 번(리뷰 수정 뒤) | exit 0. lint 오류 0, vitest 52 files / 438 tests passed, next build 성공(라우트 /, /login, /register, /stats, /stats/history) |
| 2026-12-16 | AC20 (T3, 기록된 관찰) | `evidence/ac20/ac20.mjs`, 로그 `evidence/ac20/ac20.log`, 스크린샷 6장 | PASS. 김프 카드: 브라우저 시계 +30초·−30초에서 "실시간", 대조군(Date 헤더 없음, +30초)은 "지연". /stats 순손익 추이: 줌·이동으로 화면이 바뀐 뒤 60초 폴링 1회(series 요청 2→3) 전후 차트 픽셀 동일 |
| 2026-12-16 | AC20 절차 차이 | 강등 사유에 적은 "컨테이너 안 mock api + 60초 실제 대기" 대신 호스트 `next dev -p 3223`(Node 24) + Playwright `page.route`로 브라우저의 `/api/v1/**` 요청을 가로채 mock 응답(실제 시각 `Date` 헤더) + `page.clock.install`·`runFor(61000)`로 폴링 1회 | 관찰 대상(신선도 판정, 폴링 뒤 visible range)은 같다. 요청이 브라우저 밖으로 나가지 않아 상시 api(8080)·web(3000)에 닿지 않는다. chromium은 캐시된 Chrome for Testing 151 |
| 2026-12-16 | AC21 | `evidence/docker-build.log`: 루트에서 `docker build -f apps/web/Dockerfile -t ps-web-223 .` → `docker run -d -p 13223:3000` → curl → `docker rm -f` | build exit=0, HTTP 200, 컨테이너·이미지 정리 |
| 2026-12-16 | 리뷰 | codex 표준 리뷰 0건. 새 컨텍스트 Claude 리뷰 6건 → 수정 2(USDT 센트 반올림 회귀, 장부 상태 fallback), 해소 확인 1(AC13 — CR1 승인 반영 전 상태를 본 지적), 보류 3(Date 헤더 없을 때 0 복귀는 계약 승인 조건 2가 정한 동작, 첫 1초 지연 표시는 design D2가 인정한 범위, 사용자 전환 시 남는 재시도 타이머는 관측 가능한 동작 차이 없음) | 수정 커밋 bb60608a, 신규 테스트 2건 |
| 2026-12-16 | AC8 (CI)·AC22 | PR #232 CI run 49734996847: `6. Dependency + security scan`(web `npm ci`·lint·test·audit), `7a. Docker image (web)` 포함 11개 job · `gh pr view 232 --json body -q .body \| grep -n "0원"` | CI 11/11 pass. PR 본문 `## 표시 변경` 절 42행에 0원 표시 변경 1건. **판정: PASS** (AC1~AC22, R1) |
