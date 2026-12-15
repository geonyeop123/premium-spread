---
feature: 내 포지션 카드와 거래통계 화면(현재·기록 탭)
slug: issue-201-position-stats
status: FROZEN
frozen_at: 2026-12-15 (승인: 사용자 — 코디네이터 회신 msg_5341a785043b "이대로 승인(카드도 60초 갱신)", 수용기준 8개 승인. 백그라운드 탭 갱신 중지는 기존 관례 없음 → 넣지 않음)
verdict_commit: a90a534d
source: https://github.com/geonyeop123/premium-spread/issues/201 · 이 디렉터리 design.md D1~D10
---

## 범위

**포함**

- `lib/account/accountLiveApi.ts`·`lib/account/positionView.ts`, `components/position/*`, `components/stats/*`, `app/stats/layout.tsx`·`page.tsx`·`history/page.tsx` 와 테스트 (새 파일만)
- 내 포지션 카드: 보유 중(순손익·%·관측 시각·거래통계 링크·보유 기간·강제청산 진행률·헤지·3줄 막대), 보유 없음(누적 확정·시드 대비·마지막 정리 날짜·마지막 정리 3줄 막대), 비 owner·비로그인(카드 없음), 지연·불러오기 실패
- 거래통계 › 현재: 상태 줄, 순손익 추이, 호가창 정리 기준 김프, 양쪽 포지션, 비용 반영, 바이낸스 위험, 변경 이력 · 잔고, 보유 없음, 비로그인·비 owner(404 화면)·불러오기 실패
- 거래통계 탭(현재·기록), 기록 탭 = `PnlScreen`

**제외**

- 대시보드에 카드 붙이기·헤더 메뉴·옛 화면 정리(#202), API 변경, `globals.css` 토큰 추가
- 이슈 "건드리지 않을 파일" 절의 파일 전부

## 기존 gate 조사

| 찾아본 것 | 있었나 | 쓸 수 있나 |
|---|---|---|
| architecture test | 있음 — root `architectureTest`(Kotlin 모듈만) | 아니오 — web 은 대상 밖 |
| lint 규칙 | 있음 — `apps/web/eslint.config.mjs`, `npm run lint` | 회귀 R1 |
| custom npm task | 있음 — `npm run test`(vitest jsdom), `npm run build`(next build, 타입 검사 포함) | test 는 신규 테스트 실행 수단, build 는 회귀 R3 |
| CI job | 있음 — `.github/workflows/quality-gate.yml` 웹 잡: `npm ci`·lint·test·audit | 예 — 신규 vitest 가 CI 에서 돈다 |
| 기존 색 검사 | 있음 — `src/lib/noHexColors.test.ts`, `src/lib/noPaletteColors.test.ts` | 회귀 R2 에 포함. 새 파일에도 자동 적용 |

## 수용기준

검증 명령은 저장소 루트에서 Node 24 를 PATH 앞에 두고 실행한다(Node 20 에서는 vitest 5 worker 가 뜨지 않는다).

| # | 수용기준 (관찰 가능) | 근거 | 출처 | 티어 | 검증 수단 | 검증 명령 | 통과 조건 |
|---|---|---|---|---|---|---|---|
| AC1 | `legBars` 가 [빗썸 10425, 바이낸스 75738, 비용 −48441] 에서 폭 13.76%·100%·63.96%(소수 2자리 반올림), 색 up·up·down, 금액 "+10,425원"·"+75,738원"·"-48,441원" 을 낸다. 셋 다 0 이면 폭 0%·색 neutral·"0원". 값이 null 이면 그 줄은 폭 0%·"—" 다 | 이슈 "막대 길이 = 금액 크기, 색 = 부호", D4 | `요구` | T1 | `신규테스트` `src/lib/account/positionView.test.ts` (describe "거래소별 막대") | `npm --prefix apps/web run test -- src/lib/account/positionView.test.ts -t "거래소별 막대"` | exit 0 |
| AC2 | `liveStatus` 가 데이터+성공+stale false → 실시간(ok), stale true → 지연(warn), 데이터+실패 → 갱신 실패(crit), 데이터 없음+실패 → 불러오기 실패, 데이터 없음+실패 아님 → null. `holdingDuration` 이 59초 → "1분 미만", 65분 → "1시간 5분", 3일 4시간 30분 → "3일 4시간". `hedgeText` HEDGED/UNHEDGED/BROKEN → 정상/미헤지/깨짐, 이벤트 OPENED/INCREASED/REDUCED/ADJUSTED/CLOSED → 진입/늘림/줄임/조정/정리, 마진 ISOLATED/CROSSED → 격리/교차. KST 표기 `2026-12-15T01:12:30Z` → "10:12:30"·"12/15 10:12" | D3·D4·D6·D9 | `추론` | T1 | `신규테스트` `src/lib/account/positionView.test.ts` (describe "상태와 문구") | `npm --prefix apps/web run test -- src/lib/account/positionView.test.ts -t "상태와 문구"` | exit 0 |
| AC3 | `PositionCardView` 보유 중 렌더(시안 값: 순손익 37,722원 · 0.14% · 빗썸 10,425 · 바이낸스 75,738 · 비용 −48,441): "+37,722원"(text-up)·"+0.14%"·관측 시각 "02:17:48"·"거래통계 ›"·"보유 1시간 5분"·"강제청산 0.0%"·"헤지 정상" 이 보이고, 카드 링크 href 가 `/stats`, 카드 제목("내 포지션")이 없다. **테스트 "카드 숫자 합: 빗썸+바이낸스+비용 = 순손익"** 이 렌더된 세 막대 금액 텍스트를 숫자로 읽어 더한 값이 렌더된 순손익 숫자와 같음을 단언한다. observation null → "관측 대기"·막대 없음, breakdown null → "거래소별 손익 없음", risk null → "강제청산 —" | 이슈 "정해진 것" 내 포지션 카드 보유 중, 완료 기준 "카드 숫자 합", D4 | `요구` | T1 | `신규테스트` `src/components/position/PositionCard.test.tsx` (describe "보유 중") | `npm --prefix apps/web run test -- src/components/position/PositionCard.test.tsx -t "보유 중"` | exit 0 |
| AC4 | `PositionCardView` 보유 없음 렌더: "보유 없음"·"누적 확정 +605,793원"·"+1.71%"·"마지막 정리 11/14"·캡션 "마지막 정리 확정 손익"·막대 3줄(빗썸 −512,300·바이낸스 +963,820·비용 −58,137)이 보이고 링크 href 가 `/stats`. 막대 세 값의 합 = 마지막 정리 확정 손익(393,383). 장부가 MANUAL 이면 막대 대신 "마지막 정리 손익 수동", summary 없음이면 "누적 확정" 문구 없음, returnPercent null 이면 % 없음, lastClosed null 이면 "정리 기록 없음" | 이슈 "정해진 것" 보유 없음, D5 | `요구` | T1 | `신규테스트` `src/components/position/PositionCard.test.tsx` (describe "보유 없음") | `npm --prefix apps/web run test -- src/components/position/PositionCard.test.tsx -t "보유 없음"` | exit 0 |
| AC5 | `PositionCard`(컨테이너, API mock): 비로그인 → 렌더 결과 비어 있고 API 호출 0회. `/live` 404 → 렌더 결과 비어 있음(비 owner). 응답 stale true → "지연". owner 로 알려진 상태에서 첫 조회 실패(500) → "내 포지션을 불러오지 못함". 성공 뒤 다음 조회 실패 → "갱신 실패" + 마지막 순손익 유지. 보유 없음 응답이면 `/account-pnl/summary` 를 부르고 보유 중이면 부르지 않는다. 조회 주기 60초 | 이슈 완료 기준 "비 owner/지연/불러오기 실패 상태", README "owner 아니면 카드 자체가 없다", D1·D2·D3 | `요구` | T1 | `신규테스트` `src/components/position/PositionCard.test.tsx` (describe "카드 상태") | `npm --prefix apps/web run test -- src/components/position/PositionCard.test.tsx -t "카드 상태"` | exit 0 |
| AC6 | `StatsCurrent`(API mock): 비로그인 → 로그인 안내·API 0회. `/live` 404 → "볼 수 없는 화면입니다"만, 금액(`원`으로 끝나는 텍스트)·표 없음. 첫 조회 실패 → "불러올 수 없습니다". 보유 중 → 패널 제목 "순손익 추이"·"양쪽 포지션"·"비용 반영"·"바이낸스 위험"·"변경 이력 · 잔고", "호가창 정리 기준 김프 진입 1.30% → 현재 1.62% (+0.32%p)", 빗썸 행 수량 0.441·손익 +10,425원, 비용 "진입 수수료"(−10,852 / −13,386), 미확보면 "미확보", "3배 · 격리", "진행률 0.0% (다음 알림 50%)", 이벤트 "늘림"·"진입", 잔고 "빗썸 122,986원". risk null → "바이낸스 위험 정보 없음". stale → "지연". 다음 조회 실패 → "갱신 실패". 보유 없음 → "보유 없음"·마지막 정리 확정 손익 "+393,383원"·"지금 다시 들어가면" 김프 차이. 보유 중일 때만 `/live/series` 를 부르고 60초 주기 | 이슈 "정해진 것" 거래통계 › 현재, owner 아니면 404, 완료 기준 상태 단위 테스트, D2·D3·D6·D7 | `요구` | T1 | `신규테스트` `src/components/stats/StatsCurrent.test.tsx` | `npm --prefix apps/web run test -- src/components/stats/StatsCurrent.test.tsx` | exit 0 |
| AC7 | `StatsTabs`: owner 면 탭 "현재"(href `/stats`)·"기록"(href `/stats/history`)이 보이고 경로 `/stats` 에서 현재가, `/stats/history` 에서 기록이 `aria-selected=true`. owner 가 아니면(denied·unknown) 탭이 없다. `app/stats/history/page.tsx` 는 `PnlScreen` 을 렌더한다 | 이슈 "기록: PnlScreen 그대로", 탭 `components/ui/tabs.tsx`, D8 | `요구` | T1 | `신규테스트` `src/components/stats/StatsTabs.test.tsx` | `npm --prefix apps/web run test -- src/components/stats/StatsTabs.test.tsx` | exit 0 |
| AC8 | 임시 fixture 페이지(커밋하지 않음)를 3213 포트 dev 서버로 띄워 headless Chrome 으로 카드 보유 중·카드 보유 없음·현재 탭 보유 중·현재 탭 보유 없음 4장을, 상시 api(8080)를 읽는 비로그인 `/stats` 1장을 캡처한다. 캡처에 카드 첫 줄·한 줄·3줄 막대, 현재 탭 패널 다섯 개가 겹치지 않고 보인다 | 이슈 완료 기준 "실제 화면 확인" 중 worker 가 할 수 있는 부분 | `요구` | T3 | 기록 — 캡처 파일(workspace 밖 scratchpad) + 아래 증거 로그 + PR 본문 | 해당 없음(관찰 기록) | 캡처 5장 경로와 관찰 내용이 증거 로그에 있음 |

**기준 개수**: 8개

**분할하지 않는 이유**: 해당 없음(8개 이하)

**티어 강등 사유**

- AC8 → T3: 화면 모양(겹침·색·여백) 확인이 목적이다. jsdom 렌더는 레이아웃을 계산하지 않아 T1 로 잴 수 없다. 숫자·문구·상태는 AC1~AC7 이 T1 으로 잰다.
  owner 실계정 로그인 확인(이슈 완료 기준)은 worker 가 할 수 없어 머지·재배포 뒤 코디네이터가 한다(task 지시) — 이 계약의 기준에 넣지 않는다.

## 검사 산출물

해당 없음.

## 회귀 방어선

| # | 지켜야 할 동작 | 검증 명령 |
|---|---|---|
| R1 | web lint 통과 | `npm --prefix apps/web run lint` |
| R2 | web 전체 테스트 통과(hex·팔레트 색 검사 포함) | `npm --prefix apps/web run test` |
| R3 | web 빌드(타입 검사) 통과 | `npm --prefix apps/web run build` |
| R4 | 건드리지 않을 파일 무변경 — `apps/web` 아래 변경이 전부 새 파일(A) | `git diff --name-status origin/dev...HEAD -- apps/web` (출력이 전부 `A`) |

## 증거 로그

> 구현 중 append only. 지우거나 고쳐 쓰지 말 것.

### 작성 시점 실행 (2026-12-15, 구현 전)

```
$ npm --prefix apps/web run test -- src/lib/account/positionView.test.ts   (AC1~AC7 의 테스트 파일 넷 모두 같은 결과)
No test files found, exiting with code 1   ← 테스트 파일이 아직 없다. RED 아님(기준선). RED 는 테스트 작성 뒤 남긴다

$ npm --prefix apps/web run test   (R2 기준선)
 Test Files  42 passed (42)
      Tests  326 passed (326)
```

### AC1·AC2 — 순수 표시 함수 (T1)

```
[RED] 2026-12-15 (스텁 positionView.ts — export 만 있고 빈 값 반환)
$ npm --prefix apps/web run test -- src/lib/account/positionView.test.ts
     × 막대 길이는 셋 중 최대 크기 대비 비율, 색은 부호다
     × 셋 다 0 이면 폭 0%, 색 neutral, "0원"
     × 값이 null 인 줄은 폭 0%, "—" 이고 나머지 비율 계산에서 빠진다
     × liveStatus: 데이터·실패·지연 조합
     × holdingDuration: 분 미만·시간 분·일 시간
     × 헤지·이벤트·마진 문구
     × KST 시각 표기는 시스템 시간대와 무관하다
     × 수량·USDT 가격·비용·진행률·버킷 표기
      Tests  8 failed (8)        ← 전부 Expected/Received assertion 실패

[GREEN] 2026-12-15
$ npm --prefix apps/web run test -- src/lib/account/positionView.test.ts
      Tests  8 passed (8)
```

### AC3·AC4·AC5 — 내 포지션 카드 (T2)

```
[RED] 2026-12-15 (스텁 PositionCard.tsx — 빈 div 만 렌더)
$ npm --prefix apps/web run test -- src/components/position/PositionCard.test.tsx
     × 순손익·%·관측 시각·거래통계 링크·보유 기간·강제청산·헤지를 보이고 제목이 없다
     × 카드 숫자 합: 빗썸+바이낸스+비용 = 순손익
     × 관측이 없으면(헤지 전) "관측 대기" 이고 막대가 없다
     × 분해가 없으면(V34 이전 관측) 막대 대신 "거래소별 손익 없음"
     × 위험 정보가 없으면(수동 모드) 강제청산 "—"
     × 순손익이 음수면 text-down
     × 누적 확정·시드 대비·마지막 정리 날짜와 마지막 정리 막대를 보인다
     × 마지막 정리 막대 세 값의 합 = 마지막 정리 확정 손익
     × 장부가 수동이면 막대 대신 "마지막 정리 손익 수동"
     × summary 가 없으면 누적 문구가 없고, 시드 미설정이면 % 가 없다
     × 정리 기록이 없으면 "정리 기록 없음" 이고 막대가 없다
     × 비로그인이면 아무것도 그리지 않고 API 를 부르지 않는다
     × owner 가 아니면(404) 아무것도 그리지 않는다
     × 관측이 지연이면 "지연" 을 보인다
     × owner 로 알려진 상태에서 첫 조회가 실패하면 "내 포지션을 불러오지 못함"
     × owner 인지 모르는 상태에서 첫 조회가 실패하면 그리지 않는다
     × 성공 뒤 다음 조회가 실패하면 "갱신 실패" 와 마지막 순손익을 보인다 — 주기 60초
     × 보유 없음이면 summary 를 부르고, 보유 중이면 부르지 않는다
      Tests  18 failed (18)

[GREEN] 2026-12-15
$ npm --prefix apps/web run test -- src/components/position/PositionCard.test.tsx
      Tests  18 passed (18)
```

### AC6 — 거래통계 › 현재 (T3)

```
[RED] 2026-12-15 (스텁 StatsCurrent.tsx — 빈 div 만 렌더)
$ npm --prefix apps/web run test -- src/components/stats/StatsCurrent.test.tsx
     × 비로그인이면 로그인 안내만 보이고 API 를 부르지 않는다
     × owner 가 아니면(404) "볼 수 없는 화면입니다" 만 보이고 금액·표가 없다
     × 첫 조회가 실패하면 "불러올 수 없습니다"
     × 패널 다섯 개와 정리 기준 김프를 보인다
     × 추이는 series 점으로 그리고 점 수와 간격을 보인다
     × 양쪽 포지션 표
     × 비용 반영: gross·수수료(−)·펀딩·순손익, 미확보
     × 진입 수수료·펀딩을 못 구했으면 "미확보"
     × 바이낸스 위험
     × 위험 정보가 없으면(수동 모드) "바이낸스 위험 정보 없음"
     × 변경 이력은 최신순, 잔고 한 줄
     × 관측이 지연이면 "지연"
     × 관측이 아직 없으면(헤지 전) 안내와 변경 이력만
     × 분해가 없으면(이전 관측) 양쪽 포지션·비용 반영 대신 안내
     × series 만 실패하면 차트 자리에 "추이를 불러오지 못함"
     × 60초마다 /live 와 /live/series 를 다시 읽고, 실패하면 "갱신 실패" 와 마지막 값을 보인다
     × "보유 없음" 과 마지막 정리 요약, 다시 들어갈 때 김프 차이, 잔고를 보이고 series 를 부르지 않는다
     × 정리 기록이 없으면 "정리 기록 없음"
     × 확정 전이면 금액이 "—"
      Tests  19 failed (19)

[GREEN] 2026-12-15
$ npm --prefix apps/web run test -- src/components/stats/StatsCurrent.test.tsx
      Tests  19 passed (19)

(추이 점 변환 netPnlPoints·signedAmount 를 positionView 에 추가 — describe "추이 점과 금액" RED: "netPnlPoints is not a function" 2 failed | 8 passed → GREEN 10 passed)
```

### AC7 — 탭과 경로 (T4)

```
[RED] 2026-12-15 (스텁 StatsTabs — 빈 div, 페이지 둘 — null)
$ npm --prefix apps/web run test -- src/components/stats/StatsTabs.test.tsx
     × owner 면 현재·기록 탭이 각 경로로 연결되고 /stats 에서 현재가 선택돼 있다
     × /stats/history 에서는 기록이 선택돼 있다
     × owner 가 아니면(denied) 탭이 없다
     × owner 가 아니면(unknown) 탭이 없다
     × /stats/history 는 PnlScreen 을, /stats 는 현재 탭을 렌더한다
      Tests  5 failed (5)

[GREEN] 2026-12-15
$ npm --prefix apps/web run test -- src/components/stats/StatsTabs.test.tsx
      Tests  5 passed (5)
```

### AC8 — 화면 확인 (T3 관찰 기록)

```
[T3 관찰] 2026-12-15 — web dev 3213(next dev, 임시 fixture 페이지 apps/web/src/app/preview-201/*, 커밋하지 않고 삭제함)
          headless Chromium(~/.cache/ms-playwright/chromium-1234, --headless=new). fixture = src/lib/account/liveFixtures.ts(시안 값)

1차 캡처 → 좁은 카드 폭(768px 대시보드에서 카드 약 240px)에서 "+37,722원"·"빗썸"·"거래통계 ›" 가 토큰 중간에서 줄바꿈됨.
  수정: 카드 숫자·막대 이름/금액·오른쪽 상태 묶음·한 줄 요약의 각 묶음에 whitespace-nowrap, 양쪽 포지션 표 overflow-x-auto,
        보유 없음 잔고 패널의 "잔고 ·" 중복 접두 제거, fixture 추이 마지막 점 = 관측 순손익.

최종 캡처:
  /tmp/claude-1000/s/828640730301/scratchpad/shots/final-card-1280.png   카드 6벌(보유 중·보유 없음·지연·갱신 실패+분해 없음·수동 장부·불러오기 실패), 김프 카드 자리 옆 1/3 폭
  /tmp/claude-1000/s/828640730301/scratchpad/shots/final-card-768.png    같은 6벌, md 폭(카드 약 240px)
  /tmp/claude-1000/s/828640730301/scratchpad/shots/final-card-420.png    같은 6벌, 모바일 1열
  /tmp/claude-1000/s/828640730301/scratchpad/shots/final-stats-hold-1280.png  현재 탭 보유 중(탭·상태 줄·순손익 추이·양쪽 포지션·비용 반영·바이낸스 위험·변경 이력 · 잔고)
  /tmp/claude-1000/s/828640730301/scratchpad/shots/final-stats-hold-420.png   같은 화면 모바일
  /tmp/claude-1000/s/828640730301/scratchpad/shots/final-stats-flat-1280.png  현재 탭 보유 없음(보유 없음·다시 들어갈 때 김프 차이·마지막 정리·잔고)
  /tmp/claude-1000/s/828640730301/scratchpad/shots/final-nologin-stats-1280.png  비로그인 /stats — 상시 api(8080) 로 rewrite, "거래통계를 보려면 로그인이 필요합니다", 탭 없음
                                     (같은 rewrite 로 GET /api/v1/account-pnl/live → 401 확인, 읽기만)

관찰:
- 카드 보유 중: 첫 줄 "+37,722원 +0.14%" 오른쪽 "● 02:17:48 · 거래통계 ›", 한 줄 "보유 1시간 5분 · 강제청산 0.0% · 헤지 정상",
  막대 3줄 빗썸 +10,425(짧은 빨강)·바이낸스 +75,738(가득 빨강)·비용 -48,441(중간 파랑). 10,425 + 75,738 − 48,441 = 37,722.
- 카드 보유 없음: "보유 없음 … 거래통계 ›", "누적 확정 +605,793원 +1.71% · 마지막 정리 11/14", 캡션 "마지막 정리 확정 손익", 막대 3줄.
- 지연·갱신 실패는 점 색(노랑·빨강) + 문구가 오른쪽 묶음 앞에 붙고, 좁은 폭에서는 묶음째 다음 줄로 내려가 오른쪽 정렬을 유지한다.
- 1280·768·420 모두 겹침 없음. 현재 탭 패널 다섯 개 겹침 없음, 모바일은 1열.
```

### 리뷰 반영 (codex 표준 0건 + Claude 새 컨텍스트 8건 → 8건 수정, 2026-12-15)

```
수정: 404 확정 뒤 폴링 컴포넌트 언마운트(카드·현재 탭, useAccountLive) · 언마운트 뒤 늦은 응답의 owner 판정 보고 차단 ·
      강제청산 진행률 음수(숏 이익) → 0.0% · series episodeId 대조 · 추이 갱신 실패 표시 · "마지막 단계 지남" 문구 ·
      증거금 USDT 금액 소수 2자리 · signedUsdt -0.00 방지 · episodeId 변경 테스트 추가
$ npm --prefix apps/web run test -- src/components/position src/components/stats src/lib/account
 Test Files  4 passed (4)
      Tests  57 passed (57)
```

### 최종 전체 실행 (a90a534d)

```
$ npm --prefix apps/web run lint            → exit 0                          (R1)
$ npm --prefix apps/web run test            → Test Files 46 passed (46) · Tests 383 passed (383)   (R2, AC1~AC7 포함)
$ npm --prefix apps/web run build           → exit 0, Route /stats · /stats/history  (R3)
  (첫 build 는 dev 서버가 남긴 .next/dev 타입 캐시가 지운 미리보기 페이지를 참조해 TS2307 로 실패 — gitignore 된 .next/dev 를 지우고 재실행. 코드 변경 없음)
$ git diff --name-status origin/dev...HEAD -- apps/web  → 17개 전부 A        (R4)
```

## 판정

```
DoD VERDICT: issue-201-position-stats @ a90a534d
  수용기준 표:     8개  (T1 7 · T2 0 · T3 1 · T4 0)
  T1/T2 자동:      7개 중 7개 PASS
  T3 기록 제출:    1개 중 1건
  T4 사람 확인:    0개
  변경 요청:       0건
  => VERIFIED
```

owner 실계정 로그인 화면 확인(이슈 완료 기준)은 이 계약 밖이다 — 머지·재배포 뒤 코디네이터가 한다(task 지시).
