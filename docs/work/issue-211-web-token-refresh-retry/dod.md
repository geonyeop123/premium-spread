---
feature: web access token 만료 뒤 401 → 재발급 후 재시도
slug: issue-211-web-token-refresh-retry
status: FROZEN
frozen_at: 2026-12-16 (코디네이터 승인 msg_7c3be0626d0c, Q1=B)
verdict_commit:
source: https://github.com/geonyeop123/premium-spread/issues/211
---

## 범위

**포함**

- `apiClient`의 401 → single-flight refresh → 원 요청 1회 재시도 (design D1~D5, D8, D9)
- refresh 거절 시 로그아웃 상태 전환 알림 (D5·D6)
- 세션 복원 실패를 401과 그 밖으로 나눠 처리, 그 밖은 로딩 유지 + 재복원 (D7)
- 로그인 전 진행 중 refresh 대기 (D10), Web Locks 탭 간 refresh 직렬화 (D11)

**제외**

- `apps/web`의 다른 파일, 백엔드 전부(서버 CONCURRENT_LOSER 계약 포함)
- 복원 실패를 "로딩 중"과 다르게 보여 주는 UI

## 기존 gate 조사

| 찾아본 것 | 있었나 | 쓸 수 있나 |
|---|---|---|
| architecture test | 있음(`./gradlew architectureTest`) — Kotlin 모듈 대상 | 아니오. web 파일은 대상이 아니다 |
| lint 규칙 | 있음 — `apps/web/eslint.config.mjs`, `npm run lint` | 예 (AC10) |
| custom gradle/npm task | `npm test`(vitest, jsdom), `npm run build`(next build) | 예 (AC1~9, AC11, AC12) |
| CI job | `quality-gate.yml` 6번 job이 Node 24로 `npm ci`·lint·test 실행. build는 7a Docker image job이 web 이미지를 빌드 | 예. PR CI 결과를 함께 본다 |

## 수용기준

검증 명령은 `apps/web`에서 Node 24로 실행한다(이 머신은 `node:24-alpine` 컨테이너에 workspace를 마운트해 실행).

| # | 수용기준 (관찰 가능) | 근거 | 출처 | 티어 | 검증 수단 | 검증 명령 | 통과 조건 |
|---|---|---|---|---|---|---|---|
| AC1 | 보호 경로 요청이 401을 받으면 `apiClient`가 `POST /auth/refresh`를 1회 보내고, 받은 새 토큰을 Authorization에 넣어 원 요청을 다시 보내 그 응답 본문을 반환한다. *(변경 요청 승인: 단, refresh 전 토큰과 새 토큰의 `memberId`가 모두 읽히고 서로 다르면 재요청하지 않는다 — D12)* | D1 | `요구` | T1 | `신규테스트` `src/lib/api.test.ts` › `401 을 받으면 refresh 뒤 새 토큰으로 원 요청을 한 번 다시 보낸다` | `npx vitest run src/lib/api.test.ts -t "401 을 받으면 refresh 뒤"` | exit 0, 1 passed |
| AC2 | 동시에 보낸 보호 경로 요청 3건이 모두 401을 받아도 refresh 요청은 1회이고, 3건 모두 재요청 응답을 반환한다 | D3 | `요구` | T1 | `신규테스트` `src/lib/api.test.ts` › `동시에 401 이 3건 나도 refresh 는 1회만 한다` | `npx vitest run src/lib/api.test.ts -t "동시에 401 이 3건"` | exit 0, 1 passed |
| AC3 | refresh가 401로 거절되면 `apiClient`는 토큰을 지우고(`getAccessToken()===null`, sessionStorage 키 없음) 세션 만료 listener를 1회 부르고 401 `ApiError`를 던진다. 로그인된 `AuthProvider`에서 이 일이 나면 `user`가 `null`이 된다 | D5·D6 | `요구` | T1 | `신규테스트` `src/lib/api.test.ts` › `refresh 가 401 이면 토큰을 지우고 세션 만료를 알린다`, `src/lib/auth.test.tsx` › `로그인 상태에서 refresh 가 401 이면 로그아웃 상태가 된다` | `npx vitest run src/lib/api.test.ts src/lib/auth.test.tsx -t "refresh 가 401 이면"` | exit 0, 2 passed |
| AC4 | `/auth/refresh`·`/members/login`·`/auth/logout`·`/members/register` 요청이 401을 받으면 refresh 없이(fetch 1회) 401 `ApiError`를 던진다 | D2 | `요구` | T1 | `신규테스트` `src/lib/api.test.ts` › `%s 요청의 401 은 재시도하지 않는다` (4 경로) | `npx vitest run src/lib/api.test.ts -t "요청의 401 은 재시도하지 않는다"` | exit 0, 4 passed |
| AC5 | 세션 복원 중 `/members/me`가 500이면 토큰은 sessionStorage에 남고 `loading===true`·`user===null`이 유지되며 refresh는 호출되지 않는다. 2초 뒤 재시도한 `/members/me`가 200이면 `user`가 채워지고 `loading===false`가 된다 | D7 | `요구` | T1 | `신규테스트` `src/lib/auth.test.tsx` › `복원 중 500 이 나도 토큰을 지우지 않고 다시 복원한다` | `npx vitest run src/lib/auth.test.tsx -t "복원 중 500"` | exit 0, 1 passed |
| AC6 | refresh 뒤 재요청도 401이면 refresh를 다시 하지 않고(refresh 총 1회) 401 `ApiError`를 던진다 | D1 "한 번만" | `요구` | T1 | `신규테스트` `src/lib/api.test.ts` › `재요청도 401 이면 다시 refresh 하지 않는다` | `npx vitest run src/lib/api.test.ts -t "재요청도 401"` | exit 0, 1 passed |
| AC7 | refresh가 500이거나 네트워크 오류면 토큰을 지우지 않고 세션 만료 listener를 부르지 않으며, 그 오류(500 `ApiError` 또는 fetch 오류)를 던진다 | D5 | `추론` | T1 | `신규테스트` `src/lib/api.test.ts` › `refresh 가 일시 장애면 토큰을 유지한다` (500·네트워크 2건) | `npx vitest run src/lib/api.test.ts -t "refresh 가 일시 장애면"` | exit 0, 2 passed |
| AC8 | 401을 받은 요청이 보낸 토큰과 현재 토큰이 다르면 refresh 없이 현재 토큰으로 1회 재요청한다. *(변경 요청 승인: 단, 두 토큰의 `memberId`가 모두 읽히고 서로 다르면 재요청하지 않는다 — D12. 한쪽을 읽지 못하면 그대로 재요청한다)* | D4 | `추론` | T1 | `신규테스트` `src/lib/api.test.ts` › `이미 갱신된 토큰이 있으면 refresh 없이 재요청한다` | `npx vitest run src/lib/api.test.ts -t "이미 갱신된 토큰"` | exit 0, 1 passed |
| AC9 | refresh 진행 중 `setAccessToken(null)`(로그아웃)이 불리면, refresh가 200으로 끝나도 토큰은 `null`로 남고 원 요청은 401 `ApiError`로 끝난다 | D8 | `추론` | T1 | `신규테스트` `src/lib/api.test.ts` › `refresh 중 로그아웃되면 refresh 결과를 버린다` | `npx vitest run src/lib/api.test.ts -t "refresh 중 로그아웃되면"` | exit 0, 1 passed |
| AC14 | refresh가 진행 중일 때 `login()`을 부르면 `/members/login` 요청은 그 refresh 응답이 끝난 뒤에 나간다 | D10 | `리뷰` | T1 | `신규테스트` `src/lib/auth.test.tsx` › `로그인은 진행 중인 refresh 가 끝난 뒤 보낸다` | `npx vitest run src/lib/auth.test.tsx -t "로그인은 진행 중인 refresh"` | exit 0, 1 passed |
| AC15 | `navigator.locks`가 있으면 refresh 요청은 `premium-spread.auth-refresh` 락을 잡은 콜백 안에서 나가고, 락이 풀리기 전에는 refresh fetch가 시작되지 않는다 | D11 | `리뷰` | T1 | `신규테스트` `src/lib/api.test.ts` › `Web Locks 가 있으면 탭 간 락 안에서 refresh 한다` | `npx vitest run src/lib/api.test.ts -t "Web Locks 가 있으면"` | exit 0, 1 passed |
| AC16 | 복원 재시도가 대기 중일 때 `AuthProvider` 언마운트·`login()`·`logout()` 중 하나가 일어나면 대기 타이머가 취소되어, 백오프 시간이 지나도 `/members/me`가 다시 호출되지 않는다 | D7, 계약 승인 조건 | `리뷰` | T1 | `신규테스트` `src/lib/auth.test.tsx` › `복원 재시도 타이머는 %s 때 정리된다` (3건) | `npx vitest run src/lib/auth.test.tsx -t "복원 재시도 타이머는"` | exit 0, 3 passed |
| AC10 | web lint가 통과한다 | 이슈 완료 기준 | `요구` | T1 | `기존` `npm run lint` | `npm run lint` | exit 0 |
| AC11 | web 테스트 전체가 통과한다 | 이슈 완료 기준 | `요구` | T1 | `기존` `npm test` | `npm test` | exit 0 |
| AC12 | web 빌드가 통과한다 | 이슈 완료 기준 | `요구` | T1 | `기존` `npm run build` | `npm run build` | exit 0 |
| AC13 | 짧은 access 수명(20초)으로 로그인한 브라우저에서 만료 뒤 포지션 카드 폴링이 `401 → POST /auth/refresh 200 → 재요청 200` 순서로 이어지고, 카드가 "갱신 실패" 없이 새 값을 그리며 헤더가 로그인 상태로 남는다 | 이슈 완료 기준 | `요구` | T3 | `신규스크립트` 범위 밖 — 기록된 관찰: mock api 요청 로그 + 브라우저 스크린샷 (`docs/work/issue-211-web-token-refresh-retry/evidence/`) | 실행 절차는 증거 로그에 기록 | 로그에 순서가 보이고 스크린샷에 갱신 값·로그인 헤더 |

**기준 개수**: 16개

**분할하지 않는 이유**: 이슈 하나(#211)가 정한 다섯 단위 테스트·세 명령·화면 확인이 9개이고, 나머지 7개(AC6~AC9, AC14~AC16)는 같은 흐름(`apiClient`의 재시도·refresh 분기)의 경계이고 AC14·AC15는 codex 스펙 리뷰가 찾은 세션 유실 경로다. AC16은 계약 승인 조건(타이머 누수 없음)이다. 두 파일·한 흐름이라 나누면 같은 코드를 두 PR이 고친다.

**티어 강등 사유**

- AC13 → T3: 상시 api(8080)는 재시작할 수 없고 web의 `/api` rewrite는 `localhost:8080`으로 고정이다(`next.config.ts`, 맡지 않은 파일). 별도 api 인스턴스는 포지션 카드에 필요한 owner 계정·batch가 쓰는 live 데이터까지 갖춰야 한다. 그래서 web 개발 서버(3211)를 자기 컨테이너에서 띄우고, 같은 컨테이너의 `localhost:8080`에 로그인·refresh 회전·`/members/me`·`/account-pnl/*`를 흉내 내는 mock api(access 20초)를 둬서 브라우저(Playwright headless chromium)로 관찰한다. 서버 refresh 회전 자체는 백엔드 기존 E2E가 검증한다.

## 회귀 방어선

| # | 지켜야 할 동작 | 검증 명령 |
|---|---|---|
| R1 | 처음 진입 시 access 없이 refresh cookie만 있으면 복원이 `/members/me` 401 → refresh → `/members/me`로 사용자를 채운다 | `npx vitest run src/lib/auth.test.tsx -t "복원 중 401 이면 refresh 로 세션을 되살린다"` |
| R2 | 기존 web 테스트(375건)가 통과한다 | `npm test` (AC11과 같은 실행) |

## 증거 로그

> 구현 중 append only.

### T1 api.test.ts (AC1·AC2·AC3 api·AC4·AC6·AC7·AC8·AC9·AC15)

```
[RED] 2026-12-16 9a4d1b57 (테스트만 추가, api.ts 미변경)
$ npx vitest run src/lib/api.test.ts
× 401 을 받으면 refresh 뒤 새 토큰으로 원 요청을 한 번 다시 보낸다 — promise rejected "Error: 로그인이 필요합니다. { status: 401 }" instead of resolving
× 동시에 401 이 3건 나도 refresh 는 1회만 한다 — expected +0 to be 1
× refresh 가 401 이면 토큰을 지우고 세션 만료를 알린다 — api.onSessionExpired is not a function
✓ %s 요청의 401 은 재시도하지 않는다 ×4 — 현재도 재시도가 없어 통과(회귀 방어 성격, RED 면제)
× 재요청도 401 이면 다시 refresh 하지 않는다 — expected +0 to be 1
× refresh 가 일시 장애면 토큰을 유지한다 (500)·(네트워크 오류) — onSessionExpired is not a function
× 이미 갱신된 토큰이 있으면 refresh 없이 재요청한다 — promise rejected 401 instead of resolving
× refresh 중 로그아웃되면 refresh 결과를 버린다 — expected +0 to be 1
× Web Locks 가 있으면 탭 간 락 안에서 refresh 한다 — expected [] to deeply equal [ 'premium-spread.auth-refresh' ]
Tests 9 failed | 4 passed (13)

[GREEN] 2026-12-16 (api.ts 구현 후)
$ npx vitest run src/lib/api.test.ts
✓ src/lib/api.test.ts (13 tests)
Tests 13 passed (13)
```

## 사람 확인 (T4)

| # | 확인 사항 | 확인자 | 날짜 | 앵커 |
|---|---|---|---|---|

## 변경 요청

| 대상 | 변경 전 | 변경 후 | 사유 | 승인 |
|---|---|---|---|---|
| AC1·AC8 | AC1 "받은 새 토큰을 Authorization에 넣어 원 요청을 다시 보내 그 응답 본문을 반환한다", AC8 "보낸 토큰과 현재 토큰이 다르면 refresh 없이 현재 토큰으로 1회 재요청한다" — 회원이 바뀐 경우를 따로 정하지 않음 | 두 기준 끝에 "단, 보낸(또는 refresh 전) 토큰과 새 토큰의 `memberId`가 모두 읽히고 서로 다르면 재요청하지 않고 401 `ApiError`를 던지며 세션 변경을 알린다(D12)"를 붙인다. 같은 회원 경로의 단언과 테스트는 그대로다 | 다른 탭이 다른 계정으로 로그인하면 공유 refresh cookie가 바뀌어, 문구대로 재요청하면 A로 보이는 화면이 B로 요청(쓰기 포함)을 보낸다. 이 변경이 새로 연 경로다(Claude 리뷰 R1, codex 2라운드 C3). 신규 테스트 api 2건·auth 3건 | 승인 2026-12-16 코디네이터(msg_17d7a7c8e7f1). 조건: memberId 는 비교에만 쓰고 서명 검증·권한 판단에 쓰지 않는다 / 한쪽 memberId 를 읽지 못하면 재요청하는 동작을 테스트로 고정 / 한계를 PR 본문에 적는다 → 테스트 `refresh 로 받은 토큰의 회원을 읽지 못하면 회원 비교 없이 재요청한다`, `보낸 토큰의 회원을 읽지 못하면 이미 바뀐 토큰으로 회원 비교 없이 재요청한다` |

## 최종 판정

DoD Gate 2: 아래 "판정" 절(파일 끝)에 기록

### T2 auth.test.tsx (R1·AC3 auth·AC5·AC14·AC16)

```
[RED] 2026-12-16 7c3ad60a (테스트만 추가, auth.tsx 미변경)
$ npx vitest run src/lib/auth.test.tsx
✓ 복원 중 401 이면 refresh 로 세션을 되살린다 — 기존 동작(R1, 회귀 방어라 RED 면제)
× 로그인 상태에서 refresh 가 401 이면 로그아웃 상태가 된다 — expected { Object (id, email, ...) } to be null
× 복원 중 500 이 나도 토큰을 지우지 않고 다시 복원한다 — expected false to be true (loading)
× 로그인은 진행 중인 refresh 가 끝난 뒤 보낸다 — expected 1 to be +0 (login 이 refresh 전에 나감)
× 복원 재시도 타이머는 언마운트·로그인·로그아웃 때 정리된다 ×3 — expected +0 to be 1 (재시도 타이머 없음)
Tests 6 failed | 1 passed (7)

[GREEN] 2026-12-16 (auth.tsx 구현 후)
$ npx vitest run src/lib/auth.test.tsx src/lib/api.test.ts
✓ src/lib/api.test.ts (13 tests)
✓ src/lib/auth.test.tsx (7 tests)
Tests 20 passed (20)
```

### 리뷰 수정 (C1·C2·R1~R3·R5, 1라운드 — 96b00de1)

```
[RED→GREEN] 리뷰 회귀 테스트 9건 추가(api 6·auth 3) 뒤 구현
$ npx vitest run src/lib/auth.test.tsx src/lib/api.test.ts
Tests 29 passed (29)
[변형 확인] runRefresh 거절 분기의 epoch 검사 삭제 → `refresh 중 로그인되면 refresh 거절을 버린다` 실패,
            login 실패 시 복원 재시작 삭제 → `복원 백오프 중 로그인이 실패하면 복원을 다시 시도한다` 실패
            (Tests 2 failed | 27 passed). 원복 후 29 passed
```

### 리뷰 수정 (C3, codex 집중 2라운드)

```
[RED] 테스트 먼저 추가
$ npx vitest run src/lib/api.test.ts
× 계정이 바뀐 뒤 늦게 온 이전 회원 요청의 401 은 새 회원 토큰으로 재요청하지 않는다
  — TypeError: Body is unusable (B 토큰 재요청이 나가 이미 읽힌 응답을 다시 받음)
Tests 1 failed | 19 passed (20)
$ npx vitest run src/lib/auth.test.tsx
× 계정 변경을 확인하는 동안 이전 사용자를 보이지 않고, 확인이 500 이면 다시 시도한다 — expected { Object (id, email, ...) } to be null
× 복원 중 계정이 바뀌면 로그아웃하지 않고 새 회원으로 복원한다 — expected null to be 'h.eyJtZW1iZXJJZCI6Mn0.s'
Tests 2 failed | 10 passed (12)

[GREEN]
$ npx vitest run src/lib/auth.test.tsx src/lib/api.test.ts
Tests 32 passed (32)
[변형 확인] onSessionChanged 의 진행 중 복원 재사용 끊기(sessionRestoreInFlight = null) 삭제
            → `복원 중 계정이 바뀌면 로그아웃하지 않고 새 회원으로 복원한다` 실패(1 failed | 11 passed). 원복 후 통과
```

### 빌드에서 잡은 타입 오류

```
$ npm run build  (리뷰 1라운드 수정 뒤)
src/lib/auth.tsx(105,32): error TS2322: Type '() => boolean' is not assignable to type '() => false'.
→ restoreControl useRef 에 타입 인자 명시. vitest 는 타입을 검사하지 않아 단위 테스트로는 보이지 않았다
```

### 최종 전체 실행 (모든 구현·리뷰 수정 뒤 1회, Node 24 컨테이너)

```
$ npm run lint   → exit 0
$ npm test       → exit 0, Test Files 48 passed (48), Tests 407 passed (407)   (기존 375 + 신규 32)
  변경 요청 승인 조건 테스트 2건 추가 뒤 재실행: lint exit 0 · Tests 409 passed (409) (기존 375 + 신규 34) · build exit 0
$ npm run build  → exit 0, Compiled successfully
```

### AC13 화면 확인 (최종 코드, Playwright headless chromium → http://localhost:3211)

```
환경: 자체 컨테이너(node:24) 안에서 mock api(:8080, access 수명 15초, refresh 회전·이전 세대 401·재사용 시 세션 삭제를 서버 계약대로)
      + next dev -p 3211. 상시 api·web·DB·Redis 는 건드리지 않음. 산출물 evidence/ (스크린샷 7장·요청 로그 4개·result.json)
PASS 폴링 401 → refresh 1회 → 같은 요청 200 재시도, 로그인 유지
     [GET /account-pnl/live 401, POST /auth/refresh 200, GET /account-pnl/live 200]  — 02-after-expiry-poll-retried.png
PASS 복원 500 두 번: 로딩 표시·토큰 유지, 2s·4s 백오프 뒤 회복 [me 500, 500(+2.0s), 200(+4.0s)]  — 03·04
PASS 두 탭 동시 만료: refresh 2회 모두 200(직렬화, 동시 패자 401 없음), 두 탭 로그인 유지  — 05·06
PASS refresh 401 이면 로그인 안내로 바뀌고 토큰 삭제 [GET /members/me 401, POST /auth/refresh 401]  — 07
exit 0
```
- AC13 문구의 "20초"와 달리 mock access 수명은 15초로 돌렸다. 단언(순서·화면)은 수명과 무관하다.
- C3 수정까지 반영한 최종 코드로 다시 돌렸다(복원 me 500·500·200 간격 +2.1s·+4.0s, 두 탭 refresh 200·200). 수정 전 실행도 같은 결과였다.

## 판정

| AC | 결과 | 근거 |
|---|---|---|
| AC1·AC2·AC3·AC4·AC6·AC7·AC8·AC9·AC15 | PASS | api.test.ts 해당 이름 테스트 통과(최종 34/34) |
| AC3(auth)·AC5·AC14·AC16 | PASS | auth.test.tsx 해당 이름 테스트 통과 |
| AC10·AC11·AC12 | PASS | lint 0 · 409/409 · build 0 |
| AC13 (T3) | PASS(관찰) | evidence/ 스크린샷·요청 로그 |
| R1·R2 | PASS | `복원 중 401 이면 refresh 로 세션을 되살린다` 통과, 기존 375건 포함 전체 통과 |

판정: **PASS** — AC1·AC8 변경 요청(D12 예외)은 승인됐다(변경 요청 절).

### 변경 요청 승인 조건 (memberId 를 못 읽는 경우)

```
$ npx vitest run src/lib/api.test.ts src/lib/auth.test.tsx
✓ refresh 로 받은 토큰의 회원을 읽지 못하면 회원 비교 없이 재요청한다
✓ 보낸 토큰의 회원을 읽지 못하면 이미 바뀐 토큰으로 회원 비교 없이 재요청한다
Tests 34 passed (34)
[변형 확인] isOtherMember 를 `left !== right`(못 읽으면 다르다고 봄)로 바꾸면 두 테스트 실패(2 failed | 20 passed). 원복 후 통과
```
