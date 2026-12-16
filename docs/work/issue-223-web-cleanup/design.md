# #223 web: 쓰지 않는 코드 제거, 중복 포맷터·차트 통합, 신선도 판정 — design

- 이슈: https://github.com/geonyeop123/premium-spread/issues/223 (상위 #210 wave 2)
- 트랙: **M** — 근거: `apps/web` 한 모듈, 동작 수정 3건(신선도·차트 줌·접근 재판별)과 정리·통합. 8파일·300줄을 넘지만 인증·금액 계산·동시성·외부 계약 변경이 없다. 손익 **표시 형식**(반올림)은 바뀌어도 금액 계산은 서버가 한다.
- 맡는 파일: `apps/web/**`. 백엔드는 건드리지 않는다. `.ai/PROJECT_STATUS.md`는 이 이슈 줄만 고친다.

## 결정

이슈 본문 "정해진 것"이 무엇을 할지를 정했다. 아래는 그것을 어떻게 할지 에이전트가 정한 것이다.

### 동작 수정

| # | 결정 | 근거 |
|---|---|---|
| D1 | **김프 카드 신선도는 서버 시각으로 판정한다.** `lib/serverClock.ts`가 응답 `Date` 헤더로 `offset = 서버시각 − Date.now()`를 기록하고, `serverNow()`는 `Date.now() + offset`을 돌려준다. `apiClient`의 `send()`가 모든 응답에서 기록한다. 김프 카드의 1초 시계(`useNow`)가 `serverNow()`를 쓴다. `premiumStatus(premium, error, now)`는 지금처럼 순수 함수로 두고 `now`만 바뀐다 | 백엔드 `/premiums/current/{symbol}` 응답에는 stale 필드가 없고 백엔드는 맡지 않는다. 그래서 이슈의 두 선택지 중 "서버 시각 기준"이다. `Date` 헤더는 Next `/api` rewrite를 그대로 통과한다(상시 web :3000에서 읽기 조회로 확인). 헤더가 없거나 읽히지 않으면 offset을 0으로 되돌려 브라우저 시계로 판정한다. 304 응답과 캐시가 낸 응답(`Age` 헤더가 있음)은 그 `Date`가 지금 시각이 아니므로 offset을 바꾸지 않는다. api 응답은 `Cache-Control: no-store`(Spring Security 기본)라 브라우저 캐시가 내는 일은 드물지만, 중간 캐시를 대비한다 *(계약 승인 조건 2)* |
| D2 | `Date` 헤더는 초 단위로 잘려 있다. 그대로 쓰면 서버 시각을 최대 1초 낮게 잡아 신선 판정이 최대 1초 관대해진다. 보정하지 않는다 | 기준이 10초(`FRESH_MS`)라 1초 오차는 판정을 뒤집지 않는다. PC 시계가 30초 어긋난 상황을 바로잡는 것이 목적이다 |
| D3 | **순손익 차트는 처음 데이터를 받았을 때만 `fitContent()` 한다.** 60초 폴링으로 점이 바뀌면 `setData`만 하고 사용자가 맞춘 줌·스크롤을 둔다. 차트를 새로 만들면(데이터 없음 → 있음) 다시 한 번 맞춘다 | 이슈 "처음 로드 때만 맞춘다" |
| D4 | **NetPnlChart·PnlCurveChart를 `components/chart/PnlLineChart.tsx` 하나로 합친다.** props: `points`, `height`, `formatValue`, `step?`(계단선), `zeroLine?`(0원 점선). D3의 맞춤 규칙은 이 컴포넌트가 가져 두 화면에 같이 적용된다. `netPnlPoints`·`curvePoints`는 `lib/chart/linePoints.ts`의 `toLinePoints(items, at, value)` 하나로 합친다 — 시각(ms)으로 안정 정렬하고, 같은 초는 뒤 항목이 이긴다 | 두 파일은 높이·선 모양·포맷터만 다르다. 지금 `curvePoints`는 입력 순서를 믿고 정렬하지 않는다. lightweight-charts는 시간 오름차순이 아니면 예외를 던지므로 정렬하는 쪽으로 맞춘다(서버는 이미 오름차순이라 결과는 같다) |
| D5 | **`usePnlAccess`는 판별 실패(404가 아닌 오류) 뒤 `PNL_ACCESS_RETRY_MS = 30_000` 후 다시 조회한다.** 모듈에 재시도 세대 번호를 두고 타이머가 끝나면 올려 구독자에게 알린다. 훅은 그 번호를 effect 의존성에 넣는다. 사용자가 바뀌거나 결과가 정해지면(owner/denied) 대기 중인 타이머를 취소한다 | 이슈 "unknown 이 되면 다시 판별하지 않는다 — 다시 시도한다". 30초는 화면 폴링(60초)보다 짧고 장애 중 요청 폭주는 막는다. 401은 #211의 refresh 경로가 먼저 처리하고, 그래도 401이면 다음 판별도 실패해 30초마다 1건이다 |

### 삭제

| # | 결정 | 근거 |
|---|---|---|
| D6 | `npm uninstall axios`로 의존성을 지운다(lockfile은 npm만 바꾼다). `public/`의 svg 5개를 지우고, 빈 디렉터리가 되므로 `Dockerfile`의 `COPY --from=builder /app/public ./public` 줄도 지운다 | 코드 어디에서도 import하지 않는다. git은 빈 디렉터리를 담지 않아 CI 이미지 빌드에서 COPY가 실패한다. standalone 서버는 `public/`이 없어도 뜬다 |
| D7 | `DashboardView`는 `Dashboard` 안으로 합치고, `StatsCurrentView`·`getAccessToken`은 export를 뗀다. `api.test.ts`는 `getAccessToken()` 대신 sessionStorage 키를 직접 읽는다 | 이슈 목록. 같은 파일 안에서만 쓰거나 테스트만 쓴다 |
| D8 | 테스트만 쓰는 코드: `StatTile`의 `href`·`status` prop, `mergeAggregationRows`의 `mode`(append만 남김), `hasMore` 타입 필드를 지운다. `lib/account/liveFixtures.ts`는 `src/test/liveFixtures.ts`로 옮긴다 | 이슈 목록. `keepViewAfterPrepend`는 실제 화면이 쓰므로 남긴다 |
| D9 | 옛 대시보드 주석(`premiumCard.ts`, `premiumSeries.ts`)을 지우고 README를 이 앱 기준(실행·standalone 배포·`/api` rewrite·Node 24)으로 다시 쓴다 | 이슈 목록 |

### 중복 통합

| # | 결정 | 근거 |
|---|---|---|
| D10 | 부호 색 함수 5개를 `format.ts`의 `toneOf(value, digits = 2)` 하나로 바꾼다. 판정 기준은 "보이는 값"이다 — `digits` 자리로 반올림한 값이 0이면 `flat`. 원화는 `digits = 0`. 원화 부호 포맷터도 정수로 반올림한 뒤 부호를 붙인다(0.4원 → `0원`, 지금은 `+0원`) | 지금 원화 색 함수들은 반올림 없이 `v > 0`으로 보고 화면은 정수로 보여 줘, `+0원`이 초록으로 그려진다. 반올림 규칙을 하나로 |
| D11 | 금액 포맷터는 `format.ts`에 모은다: `formatSignedKrw`, `formatSignedUsdt`(`signedUsdt`), `formatSignedAmount`(`signedAmount`), `formatUsdtPrice`, `formatFxRate`(원/달러 환율, 소수 2자리, ko-KR), 그리고 `null`이면 `EMPTY_AMOUNT('—')`를 돌려주는 `orDash(value, format)`. `num()`·`usdt`·`usdtAmount`·`formatKrwOrDash`는 이것으로 바꾼다 | 이슈 목록. `BoxChart` 환율 툴팁과 김프 카드 환율 줄이 `formatUsd`(en-US)를 쓰던 것을 `formatFxRate`로 고친다 — 원/달러 환율은 원화 단위다 |
| D12 | KST 처리를 `lib/time.ts`에 모은다(`lib/chart/time.ts`를 옮김). 상수는 `KST_OFFSET_MS` 하나, 초 단위는 거기서 나눈다. 이름이 같고 뜻이 다른 두 `kstDate`는 `kstDay`(Date → `YYYY-MM-DD`, 박스 날짜 범위)와 `kstMonthDay`(ISO → `MM/DD`, 화면 표시)로 나눈다. `kstClock`·`kstShort`·`formatKstDateTime`·`kstMonthOf`·`toKstChartTime`·`formatChartTime`도 이 파일로 | 이슈 목록 |
| D13 | `StatusKind`·`STATUS_DOT_CLASS`·`STATUS_TEXT_CLASS`를 `lib/status.ts`에 둔다. `premiumCard.ts`의 `components/StatTile` import가 사라진다 | 이슈 목록(lib → components 역방향 import 제거) |
| D14 | 화면 공통 알림을 `components/ScreenNotice.tsx`로 합친다: `Notice`(문구 한 줄)와 `AuthGate`(인증 로딩 → "로딩 중...", 비로그인 → "{대상}은 로그인 뒤 볼 수 있습니다" + 로그인 링크). 권한 없음·오류 문구는 각 화면이 `Notice`로 낸다 | `PnlScreen`·`StatsCurrent`가 같은 흐름을 따로 가진다. 문구는 지금 화면 문구를 그대로 둔다 |
| D15 | `StatsCurrent.tsx`는 패널을 `components/stats/current/` 아래 파일로 나눈다(보유·정리 상세, 추이·다리·비용·위험·이력 패널, 공통 `Panel`/`Kv`). `BoxChart.tsx`는 차트 생성·테마·가시성 적용을 `lib/chart/boxChartSetup.ts`(순수 함수)로, 토글 상태를 훅으로, 칩 줄을 컴포넌트로 뺀다. 렌더 결과와 effect 순서는 바꾸지 않는다 | 이슈 목록. 기존 화면 테스트(`StatsCurrent.test.tsx`, `BoxChart.test.tsx`)가 회귀 방어선이다 |
| D16 | 매직 넘버를 이름 있는 상수로: "60초 갱신"·"60초 안에" 문구는 `POSITION_POLL_MS`에서 만든다. `BoxChart`의 `'BTC'`와 `PremiumCard`의 기본 심볼은 `DEFAULT_SYMBOL`, `pnlApi`의 `size: '20'`은 `EPISODE_PAGE_SIZE`, `PositionCard`의 `30_000`은 `HOLDING_CLOCK_MS` | 이슈 목록 |
| D17 | `LiveLastClosed.ledgerState`를 `LedgerState` 유니온으로 바꾸고 `as LedgerState` 캐스트를 지운다. `PositionCard`의 `LEDGER_TEXT`도 `Record<LedgerState, string>` | 이슈 목록. 서버 값은 같은 enum이다 |

### 테스트 정리

| # | 결정 | 근거 |
|---|---|---|
| D18 | `BoxChart.test.tsx`는 `vi.useFakeTimers({ toFake: ['Date', 'setInterval', 'clearInterval'] })`와 고정 시각으로 돌리고, ROWS도 그 시각으로 만든다. "칩 개수" 테스트에서 진입선 단언을 떼어 따로 둔다 | 이슈 목록. `setTimeout`은 React·testing-library가 쓰므로 가짜로 바꾸지 않는다 |
| D19 | `legacyRedirects.test.ts`는 설정 배열을 다시 적지 않고, Next의 `getPathMatch`로 실제 경로(`/box`, `/pnl`, `/trackings/1`)가 어디로 가는지 단언한다 | 이슈 목록 |
| D20 | `StatTile.test.tsx`에서 지운 prop(`href`·`status`) 테스트를 지운다 | D8 |

## 범위 밖 / 남는 위험

- 서버 시각은 응답이 와야 알 수 있다. 첫 응답 전 1초 동안은 PC 시각으로 판정한다(첫 조회가 바로 나가므로 사실상 없다).
- 포맷 통합으로 바뀌는 표시: 0.5원 미만 원화 손익이 `+0원`/초록 → `0원`/회색, 환율은 `formatFxRate`(ko-KR, 소수 2자리)로 바뀌지만 숫자 표기는 `1,380.50`으로 같다. 그 밖의 문구는 그대로다.
- 백엔드에 stale 필드를 추가하는 것은 맡지 않는다.

## 열린 결정

없음. 동작 3건과 삭제·통합 목록은 이슈가 정했고, 이 문서의 결정은 그 범위 안의 구현 선택이다.
