# 개발자 이해문서 — fix: web apiClient 가 401 을 받으면 refresh 후 한 번 재시도 (#211)

- PR/MR: (생성 전)
- 브랜치: fix/issue-211-web-token-refresh-retry ← dev
- 작성: 2026-12-16 · 문맥: warm

## 1. TL;DR
- 웹 `apiClient`는 401을 받으면 refresh token(httpOnly cookie)으로 access token을 다시 받고, 원 요청을 **한 번만** 다시 보낸다. 동시에 401이 여러 건 나도 refresh는 한 번이다.
- refresh가 4xx로 거절되면 로그아웃한다. 네트워크 오류나 5xx면 토큰을 남긴다. 새로고침 때의 세션 복원도 401일 때만 로그아웃하고, 그 밖의 실패는 "로딩 중"을 유지한 채 백오프로 다시 시도한다.
- refresh·로그인·로그아웃은 한 세션 락으로 줄 세운다. 탭 안에서는 순서 큐, 탭 사이에서는 Web Locks다. 늦게 도착한 응답의 Set-Cookie가 다른 응답의 cookie를 덮지 않게 하려는 것이다.

## 2. 왜
- **문제:** access token(sessionStorage, 탭마다 따로)은 수명이 짧다. 만료 뒤 첫 요청이 401을 받으면 화면이 오류를 그리거나 비로그인처럼 보였다. 실제 refresh는 새로고침 때의 세션 복원(`/members/me` 401 → refresh)에서만 일어났다. 복원은 **어떤 오류든** 토큰을 지워서, 서버가 잠깐 5xx를 내도 사용자가 로그아웃됐다.
- **목표(이슈의 정해진 것):** 401은 한 번만 재시도하고, refresh·login·logout 경로는 재시도하지 않는다. refresh는 중복으로 보내지 않는다. 401일 때만 로그아웃하고, 그 밖의 실패는 토큰을 지우지 않는다.
- **제약:**
  - 맡은 파일은 `apps/web/src/lib/api.ts`·`auth.tsx`와 그 테스트뿐이다. 화면 컴포넌트와 백엔드는 다른 작업 몫이다.
  - 서버의 refresh 회전 계약은 그대로 둔다. 동시에 refresh하면 진 쪽은 401 `INVALID_REFRESH_TOKEN`을 받고, 이전 세대 cookie를 다시 쓰면 세션 전체가 지워진다. 그래서 같은 cookie로 refresh가 두 번 나가면 안 된다.

## 3. 무엇을 바꿨나

| 파일 | 변경 |
|---|---|
| `apps/web/src/lib/api.ts` | 1회 요청을 `send()`로 뺐다. `apiClient`가 401을 받으면 single-flight `refreshAccessToken()` 뒤 재요청한다. 공개 함수 `onSessionExpired`·`onSessionChanged`·`withSessionLock`이 생겼다. 세션 epoch를 둬서 늦게 도착한 refresh 결과를 버린다. refresh 전후 JWT `memberId`를 비교해 계정이 바뀐 것을 감지한다 |
| `apps/web/src/lib/auth.tsx` | 복원은 이제 `apiClient('/members/me')` 한 번이다(401 재시도는 apiClient가 한다). 401이면 로그아웃하고, 그 밖이면 토큰과 `loading=true`를 둔 채 2s→4s→8s→16s→30s로 다시 시도한다. 로그인·로그아웃은 `withSessionLock` 안에서 보내고, 로그인이 실패하면 복원을 다시 시작한다. 만료·계정 변경 알림을 구독한다 |
| `api.test.ts`·`auth.test.tsx` (신규) | 각각 22건·12건. fetch stub에 실제 모듈을 붙였다. 백오프 검증에는 가짜 타이머를 쓴다 |

`AuthContextType`(`user, loading, login, logout, register`)은 바뀌지 않아 소비 컴포넌트는 그대로다.

> 원본 `api.ts`·`auth.tsx`는 CRLF와 LF 줄끝이 섞여 있었고, 이번에 LF로 맞췄다. 그래서 `git diff`가 실제보다 크게 보인다. `git diff -w --ignore-cr-at-eol`로 보면 실제 변경만 남는다.

## 4. 설계

401 → refresh → 재요청 흐름과 세션 락:

```mermaid
sequenceDiagram
  participant C as 호출부(폴링 등)
  participant A as apiClient
  participant L as withSessionLock<br/>(탭 안 큐 + Web Lock)
  participant S as 서버
  C->>A: GET /account-pnl/live
  A->>S: Bearer old
  S-->>A: 401
  alt 보낸 토큰 == 현재 토큰
    A->>L: refreshAccessToken() (진행 중이면 그 promise 공유)
    L->>S: POST /auth/refresh (cookie)
    S-->>L: 200 accessToken / 4xx / 5xx
    L-->>A: refreshed | rejected(토큰 삭제+만료 알림) | stale(epoch 바뀜) | switched(다른 회원)
  else 그 사이 다른 요청이 이미 갱신
    Note over A: refresh 없이 현재 토큰으로
  end
  A->>S: 재요청 Bearer new (refreshed일 때만, 1회)
  S-->>C: 응답 또는 오류 그대로
```

세션 복원(AuthProvider 마운트):

```mermaid
flowchart TD
  M[apiClient /members/me<br/>401이면 내부에서 refresh·재요청] -->|200| OK[user 설정, loading=false]
  M -->|401 ApiError<br/>refresh 거절 포함| OUT[토큰 삭제, user=null, loading=false]
  M -->|5xx·네트워크·refresh 5xx| KEEP[토큰 유지, loading=true]
  KEEP --> T[백오프 2s→4s→8s→16s→30s 반복]
  T --> M
  X[언마운트·로그인·로그아웃·만료 알림] -.타이머 취소.-> T
```

## 5. 주요 결정과 버린 대안
- **재시도는 1회, 인증 입구 경로는 제외한다(D1·D2).** 제외 경로는 `/auth/refresh`, `/members/login`, `/auth/logout`, `/members/register`이고, 쿼리 앞 path로 비교한다. 공개 GET(`/premiums/**`)은 서버가 만료 토큰을 무시해 401을 내지 않으므로 목록에 넣지 않았다.
- **"이미 갱신됨"은 보낸 토큰과 현재 토큰을 비교해 판단한다(D4).** refresh가 끝난 직후에 도착한 401이 refresh를 또 돌리면, 서버 회전 계약 때문에 그 refresh는 이전 세대 cookie가 되어 세션이 지워진다.
- **refresh 실패를 나눈다(D5).** 4xx는 같은 cookie로 회복되지 않으므로 로그아웃한다. 403 `INVALID_ORIGIN`도 여기에 든다. 네트워크 오류와 5xx는 토큰을 남기고 그 오류를 던진다.
- **복원 5xx는 "아직 로딩"으로 둔다(D7, 계약 승인 Q1=B).** 버린 대안은 A안이었다. 토큰은 두고 `user=null`과 `restoreFailed`를 노출하는 방식인데, 화면이 비로그인처럼 보이고 표시를 고치려면 맡지 않은 컴포넌트를 건드려야 한다. 기존 화면은 `loading` 동안 이미 "로딩 중..."을 그린다. 승인 조건은 두 가지였다. 로딩 표시를 유지할 것, 그리고 타이머가 언마운트·로그인·로그아웃 때 정리되는지 테스트로 보일 것.
- **세션 epoch(D8).** 바깥에서 부르는 `setAccessToken`(로그인·로그아웃)은 epoch를 올린다. refresh가 끝났을 때 epoch가 달라졌으면 결과(새 토큰이든 거절이든)를 버린다. refresh 도중 로그아웃했는데 새 토큰이 되살아나거나, 도중에 로그인했는데 거절이 새 로그인을 지우는 일을 막는다.
- **세션 락(D10·D11), 코드 리뷰에서 넓혔다.**
  - 처음 결정은 로그인이 이 탭의 refresh만 기다리는 `awaitPendingRefresh()`였다. codex 리뷰가 두 가지를 짚었다. 다른 탭이 Web Lock을 쥔 채 진행 중인 refresh는 이 탭에서 보이지 않는다. 로그아웃도 같은 문제가 있다.
  - 그래서 refresh·로그인·로그아웃을 모두 `withSessionLock`에 넣었다.
  - 락은 재진입되지 않는다. 그래서 락 안에서는 재시도 제외 경로만 보낸다. 로그인·로그아웃 요청이 401을 받아도 refresh를 부르지 않으므로 교착이 없다.
  - Web Locks를 지원하지 않는 환경(jsdom, 구형 브라우저)에서는 탭 안 순서만 지킨다.
- **계정 바뀜 감지(D12), 코드 리뷰에서 추가했다.**
  - 이 변경으로 새로 생긴 문제다. 탭 1이 A로 로그인해 있는데 탭 2가 B로 로그인하면, 둘이 공유하는 cookie가 B의 것이 된다. 탭 1의 refresh는 그러면 B의 토큰을 받는다.
  - refresh 전후 JWT `memberId`가 다르면 원 요청은 다시 보내지 않는다. 대신 `onSessionChanged`를 알리고, AuthProvider가 `/members/me`로 사용자 정보를 다시 맞춘다.
  - 늦게 도착한 A 토큰 요청의 401도 이미 저장된 B 토큰으로 재요청하지 않는다(D4 경로에도 같은 비교).
  - 확인하는 동안 화면은 이전 사용자를 지우고 "로딩 중"을 보인다. 확인이 5xx면 복원과 같은 백오프로 다시 시도한다.
  - 진행 중이던 복원 요청(이전 회원의 401)은 물려받지 않는다. 물려받으면 방금 받은 B 토큰까지 지운다(codex 2라운드에서 드러난 버그).
  - 한쪽 토큰이라도 `memberId`를 읽지 못하면 비교하지 않고 예전처럼 재요청한다(테스트로 고정). memberId는 서명 검증 없이 디코드하므로 이 비교에만 쓰고 인증·권한 판단에는 쓰지 않는다.
  - 이 예외는 동결 AC1·AC8 문구를 좁혀서 dod에 변경 요청으로 남겼다.

## 6. 동작 확인 방법
- 단위 테스트는 Node 24에서 돌린다. vitest worker가 Node 20에서 뜨지 않아서다.
  ```bash
  cd apps/web
  npx vitest run src/lib/api.test.ts src/lib/auth.test.tsx   # 34 passed
  npm run lint && npm test && npm run build                   # 48 files / 409 passed
  ```
- 수용기준 표와 RED→GREEN 기록, 변형 확인은 `dod.md`의 증거 로그에 있다.
- `npm run build`는 꼭 돌린다. vitest는 타입을 검사하지 않아, 리뷰 수정 중 생긴 타입 오류(TS2322)를 빌드만 잡았다.
- 화면 확인은 `evidence/`에 있다. 스크린샷 7장, 요청 로그 JSON 4개, `result.json`이다.
  - 환경: 컨테이너 안에서 mock api(:8080)를 띄웠다. access 수명은 15초이고, refresh 회전은 서버 계약대로 흉내 냈다. 그 위에 `next dev -p 3211`을 올리고 Playwright headless chromium으로 다음 네 시나리오를 돌렸다.
  1. 폴링 중 만료: `GET live 401 → POST refresh 200 → GET live 200`. 로그인 상태가 유지됐다.
  2. 복원 중 `/members/me`가 500을 두 번 냄: "로딩 중..."이 보이고 토큰이 남았다. 약 2s·4s 뒤 회복했다.
  3. 두 탭이 동시에 만료됨: refresh가 두 번 모두 200이었다. Web Lock으로 줄 세워져 동시 패자의 401이 없었다.
  4. 세션 폐기 뒤 만료: refresh 401로 로그인 안내 화면이 되고 토큰이 지워졌다.

## 7. 후속·리스크·함정
- **Web Locks 미지원 브라우저:** 두 탭의 refresh가 겹치면 진 탭이 로그아웃될 수 있다. 새로고침하면 공유 cookie로 복원된다.
- **락을 쥔 refresh가 멈춤(codex C4, 보류):** 다른 탭의 refresh·로그인·로그아웃이 그 요청이 끝날 때까지 기다린다. 락 timeout은 일부러 두지 않았다. 클라이언트에서 끊으면 서버만 회전된 상태가 되어 다음 refresh가 재사용 감지로 세션을 지운다. 새로고침·탭 닫기로 풀린다. 근본 해결은 서버 쪽 세대 기법이라 후속 이슈 후보다.
- **memberId를 못 읽는 토큰:** 서버 토큰 형식이 바뀌어 `memberId` 클레임이 빠지면 계정 전환 감지가 조용히 꺼진다(재요청은 그대로 일어난다).
- **401 아닌 4xx 복원 실패:** `MEMBER_NOT_FOUND` 같은 오류도 무한 백오프로 "로딩 중"에 머문다. 리뷰 R4로 보류했다. D7 계약을 그대로 따른 것이고, 바꾸려면 계약을 개정해야 한다.
- **복원 실패를 "로딩 중"과 구분해 보여 주는 UI**는 없다. 맡지 않은 컴포넌트라서다.
- **함정:**
  - `withSessionLock` 안에서 `apiClient`로 재시도 대상 경로를 부르면 교착된다. 락 안의 401이 refresh를 부르고, 그 refresh가 같은 락을 기다리기 때문이다.
  - 테스트에서 `vi.mock('@/lib/api')`로 모듈을 통째로 바꾸고 실제 `AuthProvider`를 렌더하면 `onSessionExpired` 같은 새 export가 없어 깨진다. 지금의 소비 테스트는 auth도 함께 mock해서 영향이 없다.
  - `next dev`(16.5)는 처음 뜰 때 `apps/web/AGENTS.md`에 업그레이드 안내를 덧붙인다. 커밋하지 않도록 조심한다.
