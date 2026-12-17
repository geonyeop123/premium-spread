---
feature: 내 포지션 카드 펀딩 수익 게이지(수수료 대비 회수율)
slug: issue-235-funding-gauge
status: FROZEN
frozen_at: 2026-12-17 (승인: 사용자 — 코디네이터 회신 msg_42b7641b6f5b "이대로 승인". 수수료 합계 0 게이지 숨김, 펀딩 0 이하 "회수 없음" 한 마디, 새 토큰 --funding 금색 승인. 수용기준 4개)
verdict_commit: 8c57e848
source: https://github.com/geonyeop123/premium-spread/issues/235 · 이 디렉터리 design.md D1~D8
---

## 범위

**포함**

- `lib/account/positionView.ts` 의 `fundingGauge` 순수 함수, `components/position/FundingGauge.tsx`, `PositionCard.tsx` 의 `HoldingCard` 연결, `globals.css` 토큰 `--funding`, 새 테스트 2파일
- 보유 중 카드 3줄 막대 아래 블록: 펀딩 금액·USDT·회수율 게이지·캡션, 예외 상태(펀딩 미확보, 진입 수수료 미확보, 수수료 합계 0, 펀딩 0 이하, breakdown 없음)

**제외**

- 빗썸 / 바이낸스 / 비용 3줄 막대의 값·순서·스케일, `FlatCard`, `/stats` 화면, 백엔드·API·migration (이슈 제외 범위)
- owner 실계정 로그인 화면 확인(이슈 수용기준 마지막 항목) — worker 는 owner 로 로그인할 수 없다. 머지·재배포 뒤 코디네이터가 한다(task 지시). 이 계약의 기준에 넣지 않는다

## 기존 gate 조사

| 찾아본 것 | 있었나 | 쓸 수 있나 |
|---|---|---|
| architecture test | 있음 — root `architectureTest`(Kotlin 모듈만) | 아니오 — web 은 대상 밖 |
| lint 규칙 | 있음 — `apps/web/eslint.config.mjs`, `npm run lint` | 회귀 R1 |
| custom npm task | 있음 — `npm run test`(vitest jsdom), `npm run build`(next build, 타입 검사 포함) | test 는 신규 테스트 실행 수단, build 는 회귀 R3 |
| CI job | 있음 — `.github/workflows/quality-gate.yml` 웹 잡(Node 24): `npm ci`·lint·test·audit | 예 — 신규 vitest 가 CI 에서 돈다 |
| 기존 색 검사 | 있음 — `src/lib/noHexColors.test.ts`, `src/lib/noPaletteColors.test.ts` | 회귀 R2 에 포함. 새 컴포넌트에도 자동 적용 |
| vitest `-t` 필터 | 있음 | 아니오 — 맞는 테스트가 없어도 exit 0(작성 시점 실측). 그래서 새 테스트를 새 파일로 분리한다(design D8) |

## 수용기준

검증 명령은 저장소 루트에서 Node 24 를 PATH 앞에 두고 실행한다(이 머신은 `~/.cache/node24/node-v24.24.0-linux-x64/bin`. Node 20 에서는 vitest worker 가 뜨지 않는다).
수수료 고정값: 빗썸 진입 10,852 + 바이낸스 진입 13,386 + 빗썸 정리 10,852 + 바이낸스 정리 13,351 = **48,441원**(liveFixtures 값).

| # | 수용기준 (관찰 가능) | 근거 | 출처 | 티어 | 검증 수단 | 검증 명령 | 통과 조건 |
|---|---|---|---|---|---|---|---|
| AC1 | `fundingGauge` 가 수수료 합계 48,441원일 때: 펀딩 7,660원·5.61 USDT → 금액 `+7,660원`(tone up)·USDT `+5.61 USDT`·채움 15.81·캡션 `수수료 48,441원 중 15.8% 회수` / `수수료 전액 회수까지 40,781원`. 펀딩 60,000원 → 채움 100·왼쪽 `수수료 48,441원 중 123.9% 회수`·오른쪽 `수수료 전액 회수`. 펀딩 = 48,441원 → 왼쪽 `… 중 100.0% 회수`·오른쪽 `수수료 전액 회수`. 펀딩 0 → 금액 `0원`(neutral)·채움 0·캡션 왼쪽 `회수 없음`·오른쪽 없음. 펀딩 −1,200원 → 금액 `-1,200원`(down)·채움 0·`회수 없음`. `fundingUnrecovered` true 또는 `fundingKrw` null → 금액 `미확보`(neutral)·USDT 없음·게이지 없음. 빗썸 또는 바이낸스 진입 수수료 미확보(값 null) → 금액·USDT 는 보이고 게이지 없음. 수수료 합계 0 → 금액은 보이고 게이지 없음 | 이슈 요구사항 표(게이지·캡션)·예외 상태, 수용기준 "순수 함수 단위 테스트", design D2~D4 | `요구` (수수료 합계 0 의 "게이지 없음" 처리만 `추론` — 이슈는 케이스 이름만 적었다) | T1 | `신규테스트` `src/lib/account/fundingGauge.test.ts` | `npm --prefix apps/web run test -- src/lib/account/fundingGauge.test.ts` | exit 0 |
| AC2 | `PositionCardView` 보유 중 렌더(liveFixtures 에서 펀딩만 바꾼 픽스처): 펀딩 7,660원·5.61 USDT 이면 testid `funding-gauge` 블록에 `펀딩 수익`·`+7,660원`(text-up)·`+5.61 USDT`·`수수료 48,441원 중 15.8% 회수`·`수수료 전액 회수까지 40,781원` 이 보이고 채움 요소 style width 가 `15.81%`, 블록이 3줄 막대(`leg-bars`) 뒤에 온다. 펀딩 미확보이면 블록에 `미확보` 가 보이고 채움 요소와 캡션이 없다. breakdown null 이면 `funding-gauge` 블록이 없다. 펀딩 7,660원 픽스처에서도 3줄 막대 값은 `+10,425원`·`+75,738원`·`-48,441원` 그대로이고 그 합이 순손익(37,722)과 같다 | 이슈 수용기준 "컴포넌트 테스트: 정상, 펀딩 미확보, breakdown 없음" · "3줄 막대 아래" · "3줄 막대 값과 합계 불변" | `요구` | T1 | `신규테스트` `src/components/position/FundingGauge.test.tsx` | `npm --prefix apps/web run test -- src/components/position/FundingGauge.test.tsx` | exit 0 |
| AC3 | 기존 카드 테스트 파일 `PositionCard.test.tsx` 가 이 브랜치에서 한 줄도 바뀌지 않는다(그대로 통과는 R2 가 잰다) | 이슈 수용기준 "기존 `PositionCard.test.tsx` 가 그대로 통과" | `요구` | T1 | `기존` git | `git diff --exit-code origin/dev -- apps/web/src/components/position/PositionCard.test.tsx` | exit 0 |
| AC4 | 임시 fixture 페이지(커밋하지 않음)를 3235 포트 dev 서버로 띄워 headless Chrome 으로 보유 중 카드 3장(정상 15.8%, 100% 초과, 펀딩 미확보)을 라이트로 캡처한다. 캡처에 3줄 막대 아래 점선 뒤 블록이 겹치지 않게 보이고, 정상·초과 캡처에는 게이지 채움과 캡션 한 줄, 미확보 캡처에는 `미확보` 와 게이지 없음이 보인다 | 이슈 수용기준 "실제 화면 확인" 중 worker 가 할 수 있는 부분, task 지시(정상·100% 초과·미확보 캡처) | `요구` | T3 | 기록 — 캡처 파일(workspace 밖) + 증거 로그 + PR 본문 | 해당 없음(관찰 기록) | 캡처 3장 경로와 관찰 내용이 증거 로그에 있음 |

**기준 개수**: 4개

**분할하지 않는 이유**: 해당 없음(8개 이하)

**티어 강등 사유**

- AC4 → T3: 화면 모양(겹침·색·여백) 확인이 목적이다. jsdom 렌더는 레이아웃을 계산하지 않아 T1 로 잴 수 없다. 숫자·문구·상태는 AC1·AC2 가 T1 으로 잰다.

## 검사 산출물

해당 없음.

## 회귀 방어선

| # | 지켜야 할 동작 | 검증 명령 |
|---|---|---|
| R1 | web lint 통과 | `npm --prefix apps/web run lint` |
| R2 | web 전체 테스트 통과(기존 `PositionCard.test.tsx` 19개, hex·팔레트 색 검사 포함) | `npm --prefix apps/web run test` |
| R3 | web 빌드(타입 검사) 통과 | `npm --prefix apps/web run build` |

## 증거 로그

> 구현 중 append only. 지우거나 고쳐 쓰지 말 것.

### 작성 시점 실행 (2026-12-17, 구현 전, HEAD 8d45cf86)

```
$ npm --prefix apps/web run test -- src/lib/account/fundingGauge.test.ts
No test files found, exiting with code 1   ← 테스트 파일이 아직 없다. RED 아님(기준선). RED 는 테스트 작성 뒤 남긴다
$ npm --prefix apps/web run test -- src/components/position/FundingGauge.test.tsx
No test files found, exiting with code 1   ← 같음
$ git diff --exit-code origin/dev -- apps/web/src/components/position/PositionCard.test.tsx
(출력 없음) exit 0   ← 회귀성 기준이라 RED 면제, 기준선
$ npm --prefix apps/web run test -- src/components/position/PositionCard.test.tsx
 Tests  19 passed (19)
$ npm --prefix apps/web run test   (R2 기준선)
 Test Files  52 passed (52)
      Tests  438 passed (438)
$ npx vitest run src/lib/account/positionView.test.ts -t "펀딩 게이지"   (맞는 테스트 없음)
exit 0   ← -t 필터를 검증 명령으로 쓰지 않는 근거
```

### AC1 — `fundingGauge` 순수 함수 (T1)

```
[RED] 2026-12-17 (스텁 fundingGauge — 빈 text·gauge null 반환)
$ npm --prefix apps/web run test -- src/lib/account/fundingGauge.test.ts
     × 정상: 수수료 합계 대비 회수율을 채움·캡션으로 보인다
     × 100% 초과: 채움은 100 으로 자르고 % 는 실제 값, 오른쪽은 "수수료 전액 회수"
     × 정확히 100%: 펀딩 = 수수료 합계면 "수수료 전액 회수"
     × 99.96% 처럼 100.0% 로 보여도 원 단위로 남았으면 남은 금액을 보인다
     × 펀딩 0: 금액 "0원"(neutral), 채움 0, 캡션 "회수 없음" 한 마디
     × 펀딩 음수(낸 펀딩이 더 많음): 금액은 그대로(down), 채움 0, "회수 없음"
     × 펀딩 미확보: 플래그가 서거나 값이 null 이면 "미확보", USDT·게이지 없음
     × 진입 수수료 미확보: 금액·USDT 는 보이고 게이지는 없다(합계를 추정하지 않는다)
     × 수수료 합계 0: 비율을 정할 수 없어 금액만 보이고 게이지는 없다
      Tests  9 failed (9)        ← 전부 AssertionError(expected … to deeply equal …)

[GREEN] 2026-12-17
$ npm --prefix apps/web run test -- src/lib/account/fundingGauge.test.ts
      Tests  9 passed (9)
```

### AC2·AC3 — 카드 펀딩 블록 렌더, 기존 테스트 무변경 (T1)

```
[RED] 2026-12-17 (fundingGauge 구현 뒤, FundingGauge 컴포넌트·카드 연결 전)
$ npm --prefix apps/web run test -- src/components/position/FundingGauge.test.tsx
     × 정상: 3줄 막대 아래에 펀딩 금액·USDT·회수율 게이지·캡션을 보이고 막대 값과 합은 그대로다
     × 펀딩 미확보: 금액 자리에 "미확보", 게이지·캡션·USDT 가 없다
     ✓ breakdown 이 없는 관측이면 펀딩 블록을 그리지 않는다   ← 부재 단언이라 구현 전에도 통과(RED 없음). 블록이 생긴 뒤에도 통과하는 것이 이 테스트의 의미
TestingLibraryElementError: Unable to find an element by: [data-testid="funding-gauge"]
      Tests  2 failed | 1 passed (3)

[GREEN] 2026-12-17
$ npm --prefix apps/web run test -- src/components/position/FundingGauge.test.tsx
      Tests  3 passed (3)
$ git diff --exit-code origin/dev -- apps/web/src/components/position/PositionCard.test.tsx
(출력 없음) exit 0
$ npm --prefix apps/web run test -- src/components/position src/lib/account src/lib/noHexColors.test.ts src/lib/noPaletteColors.test.ts src/components/dashboard src/components/stats
 Test Files  10 passed (10)
      Tests  97 passed (97)
```

### AC4 — 화면 캡처 (T3)

```
2026-12-17, HEAD ce15ce71 + 임시 페이지 apps/web/src/app/tmp-funding-gauge/page.tsx(커밋하지 않음, 캡처 뒤 삭제)
$ npx next dev -p 3235   (Node 24.24.0, apps/web)
$ chrome-headless-shell (ms-playwright chromium_headless_shell-1234) --screenshot …/tmp-funding-gauge[?light]
페이지는 liveFixtures 보유 중 응답에서 펀딩만 바꾼 PositionCardView 3개(정상 7,660원·5.61 USDT / 100% 초과 60,000원·45.08 USDT / 펀딩 미확보)를 그린다.
API 를 부르지 않는다(헤더의 로그인 상태 조회만 상시 api 읽기).

캡처 (workspace 밖):
  /home/yeop/.orca/chat-scratch/716d39be53806346617e9ffb415c3be0/issue-235/funding-gauge-light.png      (520px, 라이트)
  /home/yeop/.orca/chat-scratch/716d39be53806346617e9ffb415c3be0/issue-235/funding-gauge-dark.png       (520px, 다크 — 앱 기본 테마)
  /home/yeop/.orca/chat-scratch/716d39be53806346617e9ffb415c3be0/issue-235/funding-gauge-narrow-360.png (360px, 라이트)

관찰:
- 세 카드 모두 3줄 막대(빗썸 +10,425 / 바이낸스 +75,738 / 비용 -48,441) 아래 점선 뒤에 펀딩 블록이 겹치지 않고 보인다. 막대 길이·색은 펀딩 값과 무관하게 세 카드에서 같다.
- 정상: "펀딩 수익 +7,660원"(빨강) · 오른쪽 "+5.61 USDT", 금색 채움 약 16%, 캡션 한 줄 "수수료 48,441원 중 15.8% 회수 | 수수료 전액 회수까지 40,781원".
- 100% 초과: "+60,000원" · "+45.08 USDT", 채움 끝까지, 캡션 "수수료 48,441원 중 123.9% 회수 | 수수료 전액 회수".
- 미확보: "펀딩 수익 미확보" 한 줄, 게이지·캡션·USDT 없음.
- 게이지 금색은 라이트·다크 모두 손익 빨강·파랑, 헤지 정상 초록과 구분된다.
- 360px 폭에서는 캡션 두 부분이 한 줄에 다 들어가지 않아 두 줄로 줄바꿈된다(넘침·겹침 없음). 520px 이상에서는 한 줄.
- next dev 가 apps/web/AGENTS.md 에 upgrade 블록을 써 넣어 `git checkout -- apps/web/AGENTS.md` 로 되돌렸다(범위 밖).
```

### 리뷰 반영 — 테스트 보강 (AC1·AC2)

```
2026-12-17, 새 컨텍스트 Claude 리뷰(결함 0, 권장 2) 반영. codex 표준 리뷰는 지적 없음.
추가 테스트:
  fundingGauge.test.ts  '진입 수수료 미확보 플래그만 서고 값이 남아 있어도 그 값으로 합계를 만들지 않는다'
  fundingGauge.test.ts  '펀딩 원화는 있고 USDT 원값이 없으면 USDT 만 빠진다'
  FundingGauge.test.tsx '펀딩 0 이면 게이지는 비어 있고 캡션은 "회수 없음" 한 마디다'
변이 확인: positionView.ts 에서 진입 수수료 플래그 검사를 임시로 지우고
$ npx vitest run src/lib/account/fundingGauge.test.ts
     × 진입 수수료 미확보 플래그만 서고 값이 남아 있어도 그 값으로 합계를 만들지 않는다
      Tests  1 failed | 10 passed (11)
원복 후
$ npx vitest run src/lib/account/fundingGauge.test.ts src/components/position
      Tests  34 passed (34)
globals.css 대비 주석을 실측(게이지 바탕 --muted 대비 3.0)으로 고쳤다. 금색이 --status-warn 과 비슷하다는 권장은
사용자가 승인한 색이라 보류한다(PR 본문에 남김).
```

### 최종 실행 (HEAD 8c57e848, Node 24.24.0, 저장소 루트)

```
$ npm --prefix apps/web run test -- src/lib/account/fundingGauge.test.ts          → Tests 11 passed (11), exit 0   (AC1)
$ npm --prefix apps/web run test -- src/components/position/FundingGauge.test.tsx → Tests 4 passed (4), exit 0     (AC2)
$ git diff --exit-code origin/dev -- apps/web/src/components/position/PositionCard.test.tsx → 출력 없음, exit 0 (AC3)
$ npm --prefix apps/web run lint   → exit 0                                         (R1)
$ npm --prefix apps/web run test   → Test Files 54 passed (54), Tests 453 passed (453), exit 0  (R2, 기준선 52/438 + 신규 2파일 15개)
$ npm --prefix apps/web run build  → exit 0, 라우트 전부 정적 생성                  (R3)
build 뒤 git status 깨끗함(apps/web/AGENTS.md 변경 없음).
```

## 판정

```
DoD VERIFIED: issue-235-funding-gauge @ 8c57e848
  수용기준 표:     4개  (T1 3 · T2 0 · T3 1 · T4 0)
  T1/T2 자동:      3개 중 3개 PASS
  T3 기록 제출:    1개 중 1건
  T4 사람 확인:    0개
  변경 요청:       0건
  => VERIFIED
```

owner 실계정 화면 확인은 이 계약의 기준이 아니다 — 머지·재배포 뒤 코디네이터가 한다.
