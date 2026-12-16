# #211 web: access token 만료 뒤 401 → 재발급 후 재시도 — design

- 이슈: https://github.com/geonyeop123/premium-spread/issues/211 (상위 #210 wave 1)
- 트랙: **L** — 근거: 클라이언트 인증 세션 처리(언제 로그아웃 상태가 되는지)와 refresh 동시성(single-flight) 변경. 서버 refresh 회전은 grace 밖의 이전 세대 토큰 재사용을 탈취로 보고 세션을 지우므로(`refresh-session-rotate.lua`), 클라이언트가 refresh를 겹쳐 보내면 사용자 세션이 죽는다.
- 맡는 파일: `apps/web/src/lib/api.ts`, `apps/web/src/lib/auth.tsx`, 각 테스트(`api.test.ts`, `auth.test.tsx` 신규). 그 밖의 `apps/web`·백엔드는 건드리지 않는다.

## 현재 동작 (원인)

- `apiClient`(`api.ts`)는 401을 그대로 `ApiError`로 던진다. refresh는 세션 복원 `restoreAuthenticatedUser`(`auth.tsx`)에서만 한다.
  access 수명(local 30분)이 지나면 `/account-pnl/*` 폴링이 새로고침 전까지 실패한다. 헤더는 로그인 상태 그대로다.
- 복원 `catch`가 오류 종류를 보지 않고 토큰과 사용자를 지운다. 네트워크 오류·5xx에도 로그아웃 화면이 된다.

## 결정

이슈 본문 "정해진 것"(사용자 결정)이 D1·D2·D4·D7의 뼈대다. 나머지는 그것을 안전하게 구현하려고 에이전트가 정한 것이다.

| # | 결정 | 근거 |
|---|---|---|
| D1 | `apiClient`가 401을 받으면 refresh 후 원 요청을 **한 번만** 다시 보낸다. 재요청이 또 401이면 refresh 없이 그 401을 던진다 | 이슈 "401은 한 번만 재시도" |
| D2 | 재시도 제외 경로: `/auth/refresh`, `/members/login`, `/auth/logout`, `/members/register`. 쿼리 앞 path로 비교한다 | 이슈의 세 경로(무한 루프 방지) + register도 공개 인증 입구다. 공개 GET(`/premiums/**`, `/tickers/**`)은 만료 토큰을 보내도 서버가 익명으로 처리해 401이 나지 않으므로(`JwtAuthenticationFilter`) 목록에 두지 않는다 |
| D3 | refresh는 모듈 단위 single-flight다. 진행 중인 refresh promise가 있으면 새로 부르지 않고 그 결과를 기다린다. 세션 복원도 같은 `apiClient` 경로를 타므로 같은 single-flight를 공유한다 | 이슈 "동시 401에도 refresh 1회". 서버 reuse 탐지(D 근거 참조) |
| D4 | 401을 받은 요청이 보낸 토큰과 현재 토큰이 다르면(그 사이 다른 요청의 refresh가 끝남) refresh 없이 현재 토큰으로 한 번 재요청한다 | 시간상 겹치지 않은 401(앞 refresh가 끝난 뒤 도착한 401)이 두 번째 refresh를 부르지 않게 한다. 두 번째 refresh는 서버 grace 밖이면 세션 삭제로 이어진다 |
| D5 | refresh 결과 처리: 200이면 새 토큰을 저장한다. **4xx(`ApiError`)로 거절**되면 토큰을 지우고 세션 만료를 알린 뒤 원 요청의 401 `ApiError`를 던진다. **네트워크 오류·5xx**면 토큰을 지우지 않고 알리지 않으며 그 오류를 던진다 | 이슈 "refresh 자체가 실패하면 로그아웃". 서버의 refresh 거절은 401(`INVALID_REFRESH_TOKEN`)·403(`INVALID_ORIGIN`)이고 둘 다 같은 refresh token으로는 회복되지 않는다. 일시 장애로 로그아웃시키지 않는다는 이슈의 둘째 결정과 같은 기준을 refresh에도 적용한다 — 다음 폴링이 다시 시도한다 |
| D6 | 세션 만료 알림: `api.ts`가 `onSessionExpired(listener): () => void`를 내보내고 `AuthProvider`가 구독해 `user`를 `null`로 바꾼다 | 토큰은 `api.ts` 모듈이, 사용자 상태는 React context가 가진다. 알림 한 방향만 둔다. user가 null이 되면 `usePnlAccess`·`PositionCard`가 기존 로직대로 정리된다 |
| D7 | 세션 복원은 `apiClient('/members/me')` 한 번이다(401→refresh→재요청은 D1이 한다). 실패가 401 `ApiError`(refresh 거절 포함)면 토큰을 지우고 `user=null`. **그 밖의 오류**면 토큰을 지우지 않고 `user=null`, 새 context 필드 `restoreFailed=true`로 둔다 | 이슈 "401일 때만 로그아웃, 그 밖은 로딩 실패로 처리하고 토큰을 지우지 않는다". 토큰이 남으므로 새로고침하면 세션이 살아난다. 표시(`restoreFailed` 소비)는 맡지 않은 파일이라 이번 범위 밖이다 — **열린 결정 Q1** |
| D8 | 세션 epoch: 외부에서 부르는 `setAccessToken`(로그인·로그아웃·복원 실패)은 epoch를 올린다. refresh가 끝났을 때 epoch가 시작 때와 다르면 결과(새 토큰·만료 알림)를 버리고 원 요청의 401을 던진다 | refresh 진행 중 로그아웃하면 늦게 도착한 새 토큰이 로그아웃을 되돌린다. 반대로 진행 중 로그인하면 늦게 도착한 refresh 거절이 새 로그인을 지운다 |
| D9 | 재요청은 원 `RequestInit`을 그대로 다시 쓴다. Authorization 헤더만 새 토큰으로 바꾼다. 호출부가 Authorization을 직접 넣은 요청은 지금처럼 덮어쓰지 않고 재시도도 하지 않는다 | 현 호출부의 body는 전부 문자열이라 다시 보낼 수 있다. 호출부가 고른 토큰을 바꿔 끼우면 의도와 다른 주체로 요청한다 |

## 범위 밖 / 남는 위험

- **탭 간 경쟁:** access token은 탭마다(sessionStorage), refresh cookie는 탭끼리 공유다. 두 탭이 같은 순간 refresh하면 서버 grace(`auth.refresh.concurrent-grace-ms`) 안의 패자는 401을 받아 그 탭만 로그아웃된다. 탭 간 single-flight(BroadcastChannel/lock)는 이번 범위 밖이다.
- 복원 실패 표시 UI, 자동 재복원은 범위 밖(Q1).
- 백엔드 변경 없음.

## 열린 결정

- **Q1 — 복원이 401 이외로 실패했을 때.** (A, 권장) 토큰 유지 + `user=null` + context에 `restoreFailed` 노출. 자동 재시도 없음 — 새로고침으로 회복. 화면 표시는 맡지 않은 파일(W2-6)에서. (B) A + 일정 간격(예: 10초) 자동 재복원.
