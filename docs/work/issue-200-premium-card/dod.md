---
feature: 대시보드 김프 카드 — 현재 김프·박스 위치 막대·진입 대비
slug: issue-200-premium-card
status: FROZEN
frozen_at: 2026-12-15 (승인: 사용자 — 코디네이터 회신 msg_4a214c989313 "이대로 승인", Q1 ▼진입 = status-warn)
verdict_commit: e3041c49
source: https://github.com/geonyeop123/premium-spread/issues/200 · 이 디렉터리 design.md D1~D10
---

## 범위

**포함**

- `lib/dashboard/premiumCardApi.ts`, `lib/dashboard/premiumCard.ts`, `components/dashboard/PremiumCard.tsx` 와 테스트 2개 (새 파일만)
- 큰 숫자(현재 김프)·상태 점, 진입 대비 줄(`entryPremium` prop), 박스 위치 가로 막대(눈금·구역 색·▼현재·▼진입·양 끝 거리), 위치 배지, 시세 한 줄

**제외**

- 페이지 조립·옛 칸 삭제(#202), 진입 김프 데이터 연결(wave 3), `globals.css` 토큰 추가, API 변경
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

| # | 수용기준 (관찰 가능) | 근거 | 출처 | 티어 | 검증 수단 | 검증 명령 | 통과 조건 |
|---|---|---|---|---|---|---|---|
| AC1 | 박스 P30 1.7183 · P50 1.9723 · P80 2.9266 에서 `positionBadge` 가 낸다: 현재 1.58 + WITHIN 25 → "약 P25 · 진입 구간"(entry), 2.2 + WITHIN 60 → "약 P60 · 박스 안", 3.1 + WITHIN 85 → "약 P85 · 정리 구간"(exit), 현재 = 1.7183 과 = 2.9266 → "박스 안", 8.0 + ABOVE_HIGH → "30일 최고 위 · 정리 구간", 0.5 + BELOW_LOW → "30일 최저 아래 · 진입 구간", 박스 null → "오늘 박스 없음 · 00:05 계산", position null + current null → "시세 없음", position null + fresh false → "시세 지연" | 이슈 완료 기준 "위치 배지 문구", D3 | `요구` | T1 | `신규테스트` `src/lib/dashboard/premiumCard.test.ts` (describe "위치 배지") | `npm --prefix apps/web run test -- src/lib/dashboard/premiumCard.test.ts -t "위치 배지"` | exit 0, 9 케이스 이상 통과 |
| AC2 | `boxGauge` 가 P30 1 · P50 1.5 · P80 2 에서 현재 1.5 면 P30 18.75% · P50 50% · P80 81.25% · ▼현재 50% 를 내고, 현재 1.6/진입 1.3 이면 범위가 바뀌지 않는다. 현재 0.5 면 하한이 0.4 로 넓어진다. 현재 10 이면 상한이 3(= P80 + span)에서 멈추고 ▼현재가 100% 에 `clamped: true`. 진입 −5 면 ▼진입이 0% 에 `clamped: true`. P30 = P80 이면 span 0.1 로 그린다. 양 끝 거리 = P30 − 현재 · P80 − 현재(현재 1.58, P30 1.7183, P80 2.9266 → "+0.14%p" · "+1.35%p"). ▼현재·▼진입 위치 차가 12% 미만이면 왼쪽 라벨 `end`·오른쪽 라벨 `start`, 12% 이상이면 둘 다 `center` | 이슈 완료 기준 "막대 위치 계산 경계", D2·D4·D5 | `요구` | T1 | `신규테스트` `src/lib/dashboard/premiumCard.test.ts` (describe "막대 배치") | `npm --prefix apps/web run test -- src/lib/dashboard/premiumCard.test.ts -t "막대 배치"` | exit 0 |
| AC3 | `PremiumCardView` 에 `entryPremium=1.30`, 현재 1.58 을 주면 "진입 1.30% 대비" 와 "+0.28%p"(text-up) 가 보이고 막대에 "진입 1.30" 표식이 있다. 현재 1.10 이면 "-0.20%p"(text-down)가 보인다. prop 이 없으면 "대비" 문구와 "진입 " 표식이 둘 다 없다 | 이슈 완료 기준 "진입 prop 유무", D8 | `요구` | T1 | `신규테스트` `src/components/dashboard/PremiumCard.test.tsx` (describe "진입 대비") | `npm --prefix apps/web run test -- src/components/dashboard/PremiumCard.test.tsx -t "진입 대비"` | exit 0 |
| AC4 | `premiumStatus` 가 now − observedAt = 10초 → 실시간(ok), 10.001초 → 지연(warn), 데이터 있음 + error → 갱신 실패(crit), 데이터 없음 + error → 불러올 수 없음(crit), 데이터 없음 + 실패 아님 → null 을 낸다. `PremiumCardView` 는 그 문구를 숫자 줄 안에 상태 점(`bg-status-*`)과 함께 보이고, 갱신 실패여도 마지막 김프 숫자를 계속 보인다 | 이슈 완료 기준 "시세 지연·실패 상태", D7 | `요구` | T1 | `신규테스트` `src/lib/dashboard/premiumCard.test.ts`·`src/components/dashboard/PremiumCard.test.tsx` (describe "시세 상태") | `npm --prefix apps/web run test -- src/lib/dashboard src/components/dashboard -t "시세 상태"` | exit 0, 두 파일 모두 실행 |
| AC5 | `PremiumCardView` 렌더에서: 카드 제목("BTC 김프", "현재 김프")이 없다. 시세 한 줄이 "빗썸 60,297,000 · 바이낸스 44,429.15 USDT · 환율 1,339.64" 이다. 박스 null 이면 막대(`data-testid="box-gauge"`) 없이 "오늘 박스 없음 · 00:05 계산" 이 보인다. 박스를 못 받고 실패면 "박스를 불러오지 못함" 이 보인다. 박스가 있으면 P30·P50·P80 눈금 라벨, "진입선까지", "정리선까지", 위치 배지가 보인다 | 이슈 "정해진 것" 카드 제목 없음·시세 한 줄·박스 없음, D3·D9 | `요구` | T1 | `신규테스트` `src/components/dashboard/PremiumCard.test.tsx` (describe "카드 렌더") | `npm --prefix apps/web run test -- src/components/dashboard/PremiumCard.test.tsx -t "카드 렌더"` | exit 0 |
| AC6 | 컴포넌트를 임시 페이지에 붙여 3210 포트 dev 서버로 띄우고 headless Chrome 으로 보유 중·보유 없음·박스 없음 세 장을 캡처한다. 캡처에 큰 숫자·상태 점·막대(눈금·구역 색·▼표식·양 끝 거리)·배지·시세 한 줄이 보인다. 임시 페이지는 커밋하지 않는다 | 이슈 완료 기준 "임시로 띄워 화면 확인" | `요구` | T3 | 기록 — 캡처 파일(workspace 밖) + PR 본문의 확인 방식 문단 | 해당 없음(관찰 기록) | 캡처 3장과 관찰 내용이 증거 로그에 있음 |

**기준 개수**: 6개

**분할하지 않는 이유**: 해당 없음(8개 이하)

**티어 강등 사유**

- AC6 → T3: 화면 모양(겹침·색·여백) 확인이 목적이다. jsdom 렌더는 레이아웃을 계산하지 않아 T1 로 잴 수 없고, 이슈가 "임시로 띄워 확인(커밋하지 않음)"을 지정했다. 숫자·문구는 AC1~AC5 가 T1 으로 잰다.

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
$ npm --prefix apps/web run test -- src/lib/dashboard/premiumCard.test.ts -t "위치 배지"
No test files found, exiting with code 1   ← 테스트 파일이 아직 없다. RED 아님(기준선). RED 는 테스트 작성 뒤 남긴다
```

### AC1·AC2·AC4(함수) — 계산 함수

```
[RED] 2026-12-15 (스텁 premiumCard.ts — export 만 있고 빈 값 반환)
$ npm --prefix apps/web run test -- src/lib/dashboard/premiumCard.test.ts
× P30 미만이면 진입 구간 …
AssertionError: expected { text: '', zone: null } to deeply equal { Object (text, zone) }
Tests  19 failed | 1 passed (20)

[GREEN] 2026-12-15 4ff19e9f
$ npm --prefix apps/web run test -- src/lib/dashboard/premiumCard.test.ts
Test Files  1 passed (1) · Tests  20 passed (20)
```

### AC3·AC4(렌더)·AC5 — 컴포넌트

```
[RED] 2026-12-15 (스텁 PremiumCard.tsx — 빈 div)
$ npm --prefix apps/web run test -- src/components/dashboard/PremiumCard.test.tsx
TestingLibraryElementError: Unable to find an element by: [data-testid="entry-comparison"]
Tests  10 failed | 1 passed (11)

[GREEN] 2026-12-15 c74d4ba6
$ npm --prefix apps/web run test -- src/lib/dashboard src/components/dashboard
Test Files  2 passed (2) · Tests  32 passed (32)
```

### AC2 (변경 요청 승인 뒤 개정분)

```
[RED] 2026-12-15 (테스트 개정, 구현은 12% 규칙 그대로)
$ npm --prefix apps/web run test -- src/lib/dashboard/premiumCard.test.ts
× 두 표식 라벨이 막대 폭에서 겹치면 ▼진입 라벨을 한 줄 위로
× 끝에 붙은 두 표식도 겹치면 줄을 나눈다
× 막대 밖으로 나갈 라벨은 안쪽으로 뻗는다
× 눈금 라벨이 겹치면 이름만, 그래도 겹치면 P50 라벨을 뺀다
AssertionError: expected undefined to be +0
Tests  4 failed | 19 passed (23)

[GREEN] 2026-12-15 410ceb40
$ npm --prefix apps/web run test -- src/lib/dashboard src/components/dashboard
Tests  34 passed (34)
```

### AC6 — 화면 확인 (T3)

```
[T3 관찰] 2026-12-15
방식: 임시 app/premium-card-preview/page.tsx(커밋하지 않음, 확인 뒤 삭제)를 `next dev -p 3210` 으로 띄우고
      headless Chrome(~/.cache/ms-playwright/chromium-1234) 으로 폭 1200·420·360 캡처. 고정 데이터 4벌 + 실데이터 1벌(localhost:8080 읽기).
1차 캡처: /tmp/claude-1000/s/528654303214/scratchpad/preview-1200.png, preview-420.png
  관찰: 1200 은 시안대로. 420 에서 ▼현재·▼진입 라벨끼리, P30·P50 눈금 라벨끼리 겹침. 끝에 붙은 두 표식(④)이 같은 자리에 겹침 → 변경 요청(AC2)
최종 캡처(410ceb40 상태): /tmp/claude-1000/s/528654303214/scratchpad/final-1200.png, final-420.png, final-360.png
  관찰: 큰 숫자·진입 대비·배지·상태 점(실시간/지연/갱신 실패)·막대(구역 색·눈금·▼현재 보라·▼진입 노랑·양 끝 거리)·시세 한 줄이 보임.
        박스 없음 카드는 막대 대신 "오늘 박스 없음 · 00:05 계산". 세 폭 모두 라벨 겹침 없음(가까운 표식은 진입 라벨이 한 줄 위,
        좁은 폭 눈금은 이름만, 2/3 폭 360 에서 양 끝 거리 줄은 줄바꿈).
```

### 리뷰 반영 (codex 1 · Claude 5)

```
[RED] 2026-12-15 (테스트 추가, 구현 전)
$ npm --prefix apps/web run test -- src/lib/dashboard src/components/dashboard
× P30 = P80 이면 span 0.1 로 그린다            — expected [ 'P30', null, 'P80' ] to deeply equal [ null, null, 'P80' ]
× 현재 김프를 못 받았으면 박스 API 값이 있어도 대비 줄을 그리지 않는다 — expected <span…> to be null
× 다음 응답이 멈춰 있어도 시계가 흘러 10초 뒤 지연으로 바뀐다 — Expected 지연 / Received 실시간
Tests  3 failed | 36 passed (39)

[GREEN] 2026-12-15 4d0f9e7b
Tests  39 passed (39)
```

### 판정 실행 (2026-12-15 @ e3041c49)

```
$ npm --prefix apps/web run test -- src/lib/dashboard/premiumCard.test.ts -t "위치 배지"            → exit 0, Tests 9 passed (AC1)
$ npm --prefix apps/web run test -- src/lib/dashboard/premiumCard.test.ts -t "막대 배치"            → exit 0, Tests 10 passed (AC2)
$ npm --prefix apps/web run test -- src/components/dashboard/PremiumCard.test.tsx -t "진입 대비"    → exit 0, Tests 4 passed (AC3)
$ npm --prefix apps/web run test -- src/lib/dashboard src/components/dashboard -t "시세 상태"      → exit 0, Test Files 2 passed, Tests 8 passed (AC4)
$ npm --prefix apps/web run test -- src/components/dashboard/PremiumCard.test.tsx -t "카드 렌더"    → exit 0, Tests 6 passed (AC5)
$ npm --prefix apps/web run lint   → exit 0 (R1)
$ npm --prefix apps/web run test   → exit 0, Test Files 36 passed, Tests 291 passed (R2)
$ npm --prefix apps/web run build  → exit 0, Compiled successfully, TypeScript 통과 (R3)
$ git diff --name-status origin/dev...HEAD -- apps/web → A 5줄, M/D 없음 (R4)
환경: 기본 node 20 으로는 vitest 5 worker 가 뜨지 않아 npx 캐시의 Node 24.23.0 을 PATH 앞에 두고 실행했다.
```

## 사람 확인 (T4)

해당 없음.

## 변경 요청

| 대상 | 변경 전 | 변경 후 | 사유 | 승인 |
|---|---|---|---|---|
| AC2 라벨 배치 절 | "▼현재·▼진입 위치 차가 12% 미만이면 왼쪽 라벨 `end`·오른쪽 라벨 `start`, 12% 이상이면 둘 다 `center`" | 라벨 배치는 막대 폭(px, 측정값. 모르면 600)과 라벨 글자 수 추정 폭(ASCII 6.6px·그 밖 11px + 2px)으로 판정한다. (a) 표식 라벨은 가운데 정렬, 막대 밖으로 나가면 안쪽 정렬(`start`/`end`). (b) 두 표식 라벨이 4px 간격 없이 겹치면 ▼진입 라벨을 한 줄 위(`row: 1`)로 올린다. (c) 눈금 라벨이 이웃과 겹치면 셋 다 이름만("P30"), 그래도 겹치면 P50 라벨을 뺀다(눈금 선은 남김). 테스트: LEVELS(1·1.5·2)에서 현재 1.5·진입 1.3 → 폭 600 은 둘 다 `row 0`, 폭 300 은 진입 `row 1`. 현재 10 → `end`, 진입 −5 → `start`. 눈금 라벨 폭 600 "P30 1.00", 폭 120 "P30", 폭 60 P50 라벨 없음 | 화면 확인(AC6)에서 폭 420 캡처에 표식 라벨끼리·P30/P50 라벨끼리 겹침, 끝에 붙은 두 표식(④)이 같은 자리에 겹침. 퍼센트 기준(12%)은 막대 폭에 따라 픽셀 간격이 달라 겹침을 막지 못한다 | 2026-12-15 승인: 사용자 — 코디네이터 회신 msg_2b1dcb1da91f "이대로 승인" (a)(b)(c) |

## 최종 판정

```
DoD VERDICT: issue-200-premium-card @ e3041c49
  수용기준 표:     6개  (T1 5 · T2 0 · T3 1 · T4 0)
  T1/T2 자동:      5개 중 5개 PASS
  T3 기록 제출:    1개 중 1건
  T4 사람 확인:    0개
  변경 요청:       1건 (AC2 라벨 배치 — 사용자 승인)
  => VERIFIED
```

**사람 확인이 필요한 항목**

- 없음. AC6(T3) 캡처는 workspace 밖 `/tmp/claude-1000/s/528654303214/scratchpad/final-420.png` 등에 있고 관찰 내용은 증거 로그에 있다.
