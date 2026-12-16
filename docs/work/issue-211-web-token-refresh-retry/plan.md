# #211 plan

검증 명령은 모두 `apps/web`에서 Node 24로 실행한다(이 머신은 `node:24-alpine` 컨테이너). 위임 없음 — 태스크 2개가 같은 흐름이고 서로 의존한다(T2가 T1의 공개 함수를 쓴다).

## T1 — `api.ts`: 401 재시도·single-flight refresh·세션 epoch·Web Locks

위임: 안 함(메인 세션). L 위험 영역이고 태스크가 작다.

- 파일: `apps/web/src/lib/api.ts`, `apps/web/src/lib/api.test.ts`(신규)
- 공개 시그니처
  - `apiClient<T>(path, options?)` — 그대로. 401 재시도가 안에 들어간다
  - `setAccessToken(token)` — 그대로 + 세션 epoch 증가(D8)
  - `getAccessToken()` — 그대로
  - 신규 `onSessionExpired(listener: () => void): () => void` — refresh 거절 시 부른다(D6). 반환값은 구독 해제
  - ~~신규 `awaitPendingRefresh(): Promise<void>`~~ → 코드 리뷰 뒤 `withSessionLock<T>(task): Promise<T>`로 바꿈 — refresh·로그인·로그아웃을 탭 안 순서 큐 + Web Lock으로 줄 세운다(D10)
  - 신규 `onSessionChanged(listener): () => void` — refresh가 다른 회원 토큰을 받았을 때(D12, 코드 리뷰에서 추가)
- 내부 결정
  - 1회 요청 함수 `send(path, options, token)`가 응답을 `ApiError`로 바꾸는 기존 로직을 갖는다. 보낸 토큰을 함께 기억한다
  - `NO_RETRY_PATHS = ['/auth/refresh', '/members/login', '/auth/logout', '/members/register']`, `path.split('?')[0]`로 비교(D2)
  - 호출부가 Authorization을 직접 넣었으면 재시도하지 않는다(D9)
  - 401 처리: 보낸 토큰 ≠ 현재 토큰 → 현재 토큰으로 재요청(D4). 같으면 `refreshAccessToken()`(single-flight, D3) 뒤 재요청. 재요청 결과는 그대로 반환·throw(D1)
  - `refreshAccessToken()`: 시작 epoch 기록 → (Web Locks 있으면 락 안에서, D11) `POST /auth/refresh` → epoch 바뀌었으면 결과 무시하고 `'stale'` → 200이면 내부 setter로 토큰 저장(epoch 유지) `'refreshed'` → `ApiError` 4xx면 토큰 삭제(epoch 유지) + listener 호출 `'rejected'` → 그 밖의 오류는 throw(D5)
  - `'stale'`·`'rejected'`면 원 401 `ApiError`를 던진다
- 테스트(`api.test.ts`, `fetch`는 `vi.stubGlobal`, 모듈 상태는 `vi.resetModules()` + 동적 import로 테스트마다 새로)
  - `401 을 받으면 refresh 뒤 새 토큰으로 원 요청을 한 번 다시 보낸다` — fetch 3회 순서·재요청 Authorization `Bearer new`·반환 본문 (AC1)
  - `동시에 401 이 3건 나도 refresh 는 1회만 한다` — refresh fetch 1회, 3건 모두 200 본문 (AC2)
  - `refresh 가 401 이면 토큰을 지우고 세션 만료를 알린다` — 토큰 null·sessionStorage 없음·listener 1회·401 throw (AC3)
  - `%s 요청의 401 은 재시도하지 않는다` × 4 — fetch 1회, 401 throw (AC4)
  - `재요청도 401 이면 다시 refresh 하지 않는다` — refresh 1회, 401 throw (AC6)
  - `refresh 가 일시 장애면 토큰을 유지한다` × 2(500, 네트워크) — 토큰 유지·listener 0회·그 오류 throw (AC7)
  - `이미 갱신된 토큰이 있으면 refresh 없이 재요청한다` — 요청 중 토큰 교체 → refresh 0회, 재요청 Bearer 교체값 (AC8)
  - `refresh 중 로그아웃되면 refresh 결과를 버린다` — 토큰 null 유지, 401 throw (AC9)
  - `Web Locks 가 있으면 탭 간 락 안에서 refresh 한다` — 가짜 `navigator.locks.request`가 락 이름을 받고, 콜백 실행 전에는 refresh fetch 0회 (AC15)
- 검증: `npx vitest run src/lib/api.test.ts`

## T2 — `auth.tsx`: 복원 분류·백오프 재복원·세션 만료 구독·로그인 전 대기

위임: 안 함.

- 파일: `apps/web/src/lib/auth.tsx`, `apps/web/src/lib/auth.test.tsx`(신규)
- 공개 시그니처: `AuthProvider`, `useAuth()` — `AuthContextType` 그대로(필드 추가 없음)
- 내부 결정
  - `restoreAuthenticatedUser()` = `apiClient('/members/me')`(StrictMode 중복 방지용 in-flight 공유는 유지)
  - 복원 실패: 401 `ApiError` → `setAccessToken(null)`, user null, loading false. 그 밖 → 토큰 유지, loading true 유지, `RESTORE_BACKOFF_MS = [2000, 4000, 8000, 16000, 30000]`(마지막 값 반복)로 재시도(D7)
  - 재시도 타이머와 "취소됨" 플래그는 effect 안에 둔다. 언마운트·`login()`·`logout()`이 타이머를 지우고 복원을 끝낸 것으로 본다(login/logout은 loading false)
  - `onSessionExpired` 구독 → user null(D6)
  - `login()`·`logout()`은 `withSessionLock` 안에서 요청하고 토큰을 저장한다(D10). 로그인이 실패하면 멈췄던 복원을 다시 시작한다
  - `onSessionChanged` 구독 → `/members/me` 다시 불러 user 갱신(D12)
- 테스트(`auth.test.tsx`, fetch stub + 실제 `api.ts`, 모듈 리셋, 백오프는 `vi.useFakeTimers()`)
  - `복원 중 401 이면 refresh 로 세션을 되살린다` (R1)
  - `로그인 상태에서 refresh 가 401 이면 로그아웃 상태가 된다` (AC3)
  - `복원 중 500 이 나도 토큰을 지우지 않고 다시 복원한다` (AC5)
  - `로그인은 진행 중인 refresh 가 끝난 뒤 보낸다` (AC14)
  - `복원 재시도 타이머는 %s 때 정리된다` × 3(언마운트·로그인·로그아웃) (AC16)
- 검증: `npx vitest run src/lib/auth.test.tsx`

## 마무리

- 전체 1회: `npm run lint`, `npm test`, `npm run build` (AC10~12)
- 화면 확인(AC13): 컨테이너 안 mock api(8080, access 20초) + `next dev -p 3211` + Playwright headless chromium. 증거는 `evidence/`
