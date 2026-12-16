# 개발자 이해문서 — refactor: web 쓰지 않는 코드 제거, 중복 포맷터·차트 통합, 신선도 판정 (#223)

- PR: (생성 후 본문에 링크)
- 브랜치: `refactor/issue-223-web-cleanup` ← `dev`
- 작성: 2026-12-16 · 문맥: warm (작업한 세션이 작성)

## 1. TL;DR
- 김프 카드의 "실시간/지연" 판정을 PC 시계가 아니라 응답 `Date` 헤더로 추정한 **서버 시각**으로 한다. 손익 추이 차트는 60초 폴링이 와도 사용자가 맞춘 줌·스크롤을 되돌리지 않는다. 손익 접근 판별은 일시 실패하면 30초 뒤 다시 한다.
- axios, `public/` svg 5개, 안 쓰는 export, 테스트만 쓰던 prop·인자를 지웠다. Dockerfile에서 `public` COPY 줄도 지웠다.
- 포맷터는 `lib/format.ts`, KST 헬퍼는 `lib/time.ts`, 상태 표식은 `lib/status.ts`, 손익 차트는 `PnlLineChart`로 모았다. `StatsCurrent`(→ `components/stats/current/*`)와 `BoxChart`(→ `lib/chart/boxChartSetup.ts`·`components/box/*`)는 나눴다.

## 2. 왜
- **배경:** #210 전수조사에서 web 앱에 쌓인 군더더기와 동작 결함이 나왔다. 이 PR이 그중 web 묶음이다(wave 2).
- **동작 결함 3건:**
  - **김프 카드:** `Date.now() - observedAt ≤ 10초`로 신선도를 봐서, PC 시계가 30초 빠르면 정상 시세도 늘 "지연"으로 보였다.
  - **손익 차트:** 폴링마다 `fitContent()`를 불러 사용자가 확대한 범위를 60초마다 되돌렸다.
  - **손익 메뉴:** 접근 판별(`usePnlAccess`)이 5xx 한 번에 `unknown`으로 굳어, 새로고침 전까지 메뉴가 숨었다.
- **중복:** 부호 색 함수 5개, 같은 이름에 뜻이 다른 `kstDate` 두 개, 거의 같은 손익 차트 두 개(`NetPnlChart`·`PnlCurveChart`)가 있었다. `lib`가 `components`를 import하는 역방향 의존도 있었다.
- **제약:**
  - 백엔드는 맡지 않는다. 그래서 응답에 stale 필드를 추가하는 선택지는 쓸 수 없었다.
  - 금액 계산은 서버가 하고, 이 PR은 표시 형식만 바꾼다.
  - 사용자 상시 서비스(api 8080, web 3000)는 건드리지 않는다.

## 3. 무엇을 바꿨나

| 영역 | 핵심 파일 | 요지 |
|---|---|---|
| 서버 시각 | `src/lib/serverClock.ts`, `src/lib/api.ts`(`send()`), `components/dashboard/PremiumCard.tsx`(`useServerNow`) | 모든 응답의 `Date`로 offset 기록, `serverNow()`로 판정 |
| 손익 차트 | `components/chart/PnlLineChart.tsx`, `lib/chart/linePoints.ts` | 두 차트 통합, 처음 데이터에서만 `fitContent`, `toLinePoints`가 정렬·같은 초 dedupe |
| 접근 재판별 | `lib/pnl/usePnlAccess.ts` | 404 아닌 실패 → `PNL_ACCESS_RETRY_MS`(30초) 뒤 재조회, 로그아웃·결과 확정 시 타이머 취소 |
| 삭제 | `package.json`/lock(axios), `public/`, `Dockerfile`, `Dashboard.tsx`, `StatTile.tsx`, `premiumSeries.ts`, `boxChartData.ts` | 미사용 의존성·asset·export·prop·`mode` 인자·`hasMore` |
| 통합 | `lib/format.ts`(`toneOf`, `formatSigned*`, `formatFxRate`, `orDash`), `lib/time.ts`(`kstDay`/`kstMonthDay` 등), `lib/status.ts`, `components/ScreenNotice.tsx`, `lib/symbol.ts` | 화면별 로컬 포맷터·상수 제거 |
| 분할 | `components/stats/current/*`, `lib/chart/boxChartSetup.ts`, `components/box/useChartToggles.ts`·`BoxChartControls.tsx` | `StatsCurrent` 89행, `BoxChart` 293행. 렌더 결과와 effect 순서는 그대로 |
| 테스트 | `BoxChart.test.tsx`(고정 시각·가짜 interval), `legacyRedirects.test.ts`(Next `getPathMatch`), `src/test/liveFixtures.ts`(이동) | 시각 의존 제거, 설정 복사 대신 실제 경로 매칭 |
| 문서 | `apps/web/README.md` 재작성, `.ai/PROJECT_STATUS.md` #223 줄 | — |

**표시가 바뀌는 곳(의도):**
- 0.5원 미만 원화 손익: 예전에는 `+0원`(초록)이었고, 이제 `0원`(중립색)이다. 부호와 색을 "보이는 값"(정수로 반올림한 값)으로 정하기 때문이다.
- 환율 줄·BoxChart 환율 툴팁: `formatFxRate`(ko-KR, 소수 2자리)를 쓴다. 숫자 모양(`1,380.50`)은 같다.

## 4. 설계

```mermaid
sequenceDiagram
  participant Card as PremiumCard(useServerNow 1초 tick)
  participant Api as apiClient.send()
  participant Clock as serverClock
  participant Srv as API(/api rewrite)
  Api->>Srv: GET /premiums/current/BTC
  Srv-->>Api: 200 + Date 헤더
  Api->>Clock: recordServerDate(res)
  Note over Clock: 304·Age 있으면 유지<br/>Date 없음/깨짐이면 offset=0<br/>그 밖: offset = Date − Date.now()
  Card->>Clock: serverNow() = Date.now() + offset
  Card->>Card: premiumStatus(premium, error, now) → 실시간/지연(10초)
```

```mermaid
flowchart LR
  P[points 변경] --> Q{차트를 만든 뒤 첫 데이터?}
  Q -- 예 --> F[setData + fitContent]
  Q -- 아니오(폴링) --> S[setData만 — 줌·스크롤 유지]
```

## 5. 주요 결정과 버린 대안
- **서버 시각 추정 vs 서버 stale 필드:**
  - 백엔드는 이 이슈의 범위가 아니어서 `Date` 헤더를 쓰는 쪽을 골랐다.
  - `Date`는 초 단위로 잘려 최대 1초 관대하다(D2). 기준이 10초라 보정하지 않는다.
- **헤더가 없으면 offset을 0으로 되돌린다:** 코디네이터 계약 승인 조건 2다.
  - Claude 리뷰는 "직전 offset을 유지하자"고 제안했지만, 계약이 정한 동작이라 보류했다.
  - `Date`는 CORS 노출 헤더가 아니다. 같은 출처(`/api` rewrite)에서만 읽힌다는 전제를 `serverClock.ts` 주석에 적었다.
- **USDT 반올림:** 처음 통합할 때 `toFixed(2)`를 썼다. 이진 표현 탓에 2.675가 `+2.67`, −0.005가 `-0.01`로 바뀌는 회귀가 나왔고 리뷰가 잡았다. `formatSignedUsdt`만 옛 다리 패널과 같은 `Math.round(v*100)`으로 되돌렸다.
  - 김프 %(`fixed2`)는 원래 `toFixed`라 그대로 둔다.
  - USDT 값에는 `toneOf`를 쓰지 않아 색 판정과 어긋날 곳이 없다.
- **AC13 판정 범위(CR1):** `formatUsd` 전역 grep은 바이낸스 USDT 가격 줄에도 걸린다. 그 줄은 이슈 대상이 아니다.
  - 그래서 코디네이터 승인을 받아 판정을 바꿨다. 이제 환율 줄 표시값을 단언하는 단위 테스트와 BoxChart grep으로 판정한다.
- **BoxChart 테스트의 가짜 타이머:** `setInterval`을 가짜로 두면 testing-library `waitFor`가 멈춘다. 그래서 `vi.waitFor`로 바꿨다. `setTimeout`은 React가 쓰므로 가짜로 바꾸지 않는다.
- **구현 위임 없음:** 태스크가 같은 화면 파일에 겹쳐 병렬 이득이 없었다.

## 6. 동작 확인 방법
`apps/web`에서 Node 24로 실행한다(Node 20에서는 vitest worker가 뜨지 않는다).

```bash
npm ci
npm run lint && npm test && npm run build      # 52 files / 438 tests passed, build 성공
npx vitest run src/lib/serverClock.test.ts src/components/dashboard/PremiumCard.test.tsx \
  src/components/chart/PnlLineChart.test.tsx src/lib/pnl/usePnlAccess.test.tsx
npm ls axios                                    # (empty)
# 저장소 루트에서 이미지 빌드·기동
docker build -f apps/web/Dockerfile -t ps-web-223 . && docker run --rm -p 13223:3000 ps-web-223
```

**실화면 증거:** `docs/work/issue-223-web-cleanup/evidence/ac20/`
- `ac20.mjs`: Playwright 스크립트. 브라우저의 `/api/v1/**`를 `page.route`로 mock하고 `page.clock`으로 시계를 옮긴다.
- 김프 카드:
  - 브라우저 시계 ±30초에서 "실시간"으로 보인다.
  - 대조군(Date 헤더 없음, +30초)에서는 "지연"으로 보인다.
- /stats 손익 차트: 줌·이동 뒤 60초 폴링 전후로 픽셀이 같다.

AC별 명령 로그는 `evidence/ac-commands.log`, docker 로그는 `evidence/docker-build.log`에 있다.

## 7. 후속·리스크·함정
- **다른 출처 API:** `NEXT_PUBLIC_API_URL`을 다른 출처로 두면 `Date`가 읽히지 않는다. 그러면 신선도 판정이 조용히 브라우저 시계로 돌아간다. 서버가 `Access-Control-Expose-Headers: Date`를 내야 한다.
- **첫 응답 전:** 첫 응답이 오기 전과 offset이 바뀐 직후에는 최대 1초 동안 PC 시계 기준으로 판정한다(design에서 인정).
- **`usePnlAccess` 재시도 타이머:** 사용자를 A에서 B로 바꿀 때 A의 타이머가 남을 수 있다. 그래도 effect 가드(inFlight·cache) 때문에 B가 추가 요청을 보내지 않으므로 그대로 두었다.
- **`apps/web/AGENTS.md`:** `next dev`·`next build`가 이 파일에 Next 블록을 다시 써 넣는다. 작업 중 생긴 이 변경은 커밋하지 않았다.
- 바뀐 표시는 3절 "표시가 바뀌는 곳" 두 가지뿐이다. 다른 문구는 그대로다.
