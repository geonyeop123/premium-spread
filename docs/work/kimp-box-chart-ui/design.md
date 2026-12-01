# 김프 박스권 차트 화면과 웹 디자인 개편 — 설계

- 상태: 설계 확정(2026-12-02 사용자 승인). parent #171, child #172~#175. 구현은 이 문서를 기준으로 child 이슈에서 한다.
- 기준 커밋: dev `765ce0d` (#162 머지 직후). 구현 착수 시 아래 "현행 실측 사실"이 달라졌으면 해당 결정을 다시 본다.
- 관련: 박스 기준선 #159(`premium_box_baseline`, V32), 박스 위치 계산 #162(`PremiumBoxPosition`), 박스 전략 정본 `docs/work/kimp-box-alarm/design.md`(브랜치 `docs/kimp-box-range-analysis`).

## 1. 목표

1. 웹에서 30일 김프 박스(P30 진입선·P50 중앙·P80 정리선·30일 최고·최저)를 김프 추이 위에 겹쳐 본다.
2. 웹 전체(대시보드·로그인·회원가입·포지션 목록·상세)를 운영 도구답게 다시 디자인한다 — 다크 기본의 트레이딩 터미널형.

## 2. 사용자 결정 (브레인스토밍)

| # | 질문 | 결정 | 기각한 선택지 |
|---|---|---|---|
| U1 | 박스 화면 공개 범위 | **공개**. 기존 `GET /api/v1/premiums/**` 공개 정책에 포함 | 로그인 회원만(가입이 열려 있어 실효 없음), owner 허가 목록(인증·404 처리 비용) |
| U2 | 차트 기본 보기 | **1시간봉 30일 + 1분봉 전환**. 날짜별 박스선을 계단형으로 겹친다 | 오늘 1분봉만(박스 변화 안 보임), 30일 1분봉 전체(24h 한도·부하) |
| U3 | 디자인 방향 | **트레이딩 터미널형** — 다크 기본·라이트 전환, 촘촘한 지표 타일, tabular 숫자, 차트 중심 | 핀테크 리포트형(라이트·여백) |
| U4 | 개편 범위 | **전체 화면** — 테마 토큰·헤더가 공통이라 어차피 전부 바뀐다 | 대시보드·박스만(화면마다 말투가 섞임) |

## 3. 현행 실측 사실

| # | 사실 | 근거 |
|---|---|---|
| S1 | 웹은 Next.js 16.4.6·React 19.3·Tailwind v4·shadcn(new-york, neutral)·lightweight-charts ^5.3.0·lucide. 테스트는 vitest | `apps/web/package.json`, `apps/web/components.json` |
| S2 | 화면은 5개: `/`(PremiumDisplay+PremiumChart), `/login`, `/register`, `/trackings`, `/trackings/[id]`. 공통 부품은 `components/ui` 5개(button·card·input·label·tabs)와 `Header` | `apps/web/src/app/**/page.tsx`, `apps/web/src/components/` |
| S3 | 테마는 shadcn 기본 회색 토큰(`:root`·`.dark`)만 있고 다크 전환 수단이 없다. 폰트는 Geist·Geist Mono | `apps/web/src/app/globals.css:5,85`, `apps/web/src/app/layout.tsx` |
| S4 | 현 차트는 김프(우축)·환율(좌축) **이중 y축** 한 차트이고, 색을 hex 로 직접 적었다(`#2563eb`·`#f59e0b`) | `apps/web/src/components/PremiumChart.tsx:189,195,202` |
| S5 | 차트는 lightweight-charts 가 UTC 를 그리므로 `observedAt + 9h` 로 KST 를 흉내 낸다 | `PremiumChart.tsx:43,57` |
| S6 | 현재 김프 색은 양수 빨강·음수 파랑 | `apps/web/src/components/PremiumDisplay.tsx:57` |
| S7 | 집계 API `GET /api/v1/premiums/aggregation/{symbol}?interval&from&to` 의 구간 한도는 1m 24h·1h 30d·1d 365d. 쌍은 `MarketPair.default(symbol)` | `apps/api/.../application/premium/PremiumFacade.kt:72-87,143-148` |
| S8 | `GET /api/v1/premiums/**` 는 공개다. 공개 경로 목록 정본은 `PublicEndpointPolicy` 이고 단위 테스트가 있다 | `infrastructure/api/.../security/PublicEndpointPolicy.kt:18`, `PublicEndpointPolicyTest.kt` |
| S9 | 박스는 `premium_box_baseline` 에 (pair, box_date) 유일로 하루 한 행. box_date 는 KST(`Asia/Seoul`) 날짜다 | `V32__create_premium_box_baseline.sql:7,22`, `PremiumBoxBaselineJob.kt:120` |
| S10 | Domain 포트 `PremiumBoxStore` 는 `find(pair, date)` 와 `saveIfAbsent` 만 있다(구간 조회 없음). 구현 `JdbcPremiumBoxStore` 는 `CommonInfrastructureAutoConfiguration` 에 등록돼 api 에서도 bean 으로 쓸 수 있다 | `domain/.../ownermarket/PremiumBox.kt:95-103`, `CommonInfrastructureAutoConfiguration.kt:84` |
| S11 | 박스 안 위치 계산 `PremiumBoxPosition.of(box, rate)` 가 domain 에 있다(5개 점 선형 보간, 박스 밖은 AboveHigh·BelowLow) | `domain/.../ownermarket/PremiumBoxPosition.kt:23,26` |
| S12 | API 계약 샘플은 `http/api/premiums.http` 에 endpoint 별로 둔다 | `http/api/premiums.http:11-17` |
| S13 | CI 6번 잡이 `apps/web` 의 `npm ci`·lint·test 를 돌린다 | `.github/workflows/quality-gate.yml:193-199` |

## 4. 결정

### 4.1 API — 박스 조회

| ID | 결정 | 근거 |
|---|---|---|
| D1 | 새 endpoint `GET /api/v1/premiums/box/{symbol}?from=YYYY-MM-DD&to=YYYY-MM-DD` (KST box_date, `[from, to)` 반열림 — 저장소 range 규칙, 최대 60일). 응답은 날짜 오름차순 `PremiumResponse.Box` 목록: boxDate, windowFrom·windowTo(ISO), entry/mid/exit 각각 {percentile, value}, high, low, sampleCount, expectedCount, computedAt. 없는 날짜는 목록에서 빠지고(빈 값으로 채우지 않는다), 응답 최상위 `missingDates`(요청 구간 중 행이 없는 KST 날짜 오름차순)로 따로 알린다 — 응답 모양 `{boxes: [...], missingDates: [...]}` | U1·U2, S9. 경로가 `/premiums/**` 아래라 S8 공개 정책을 그대로 탄다 |
| D2 | 현재 위치용 `GET /api/v1/premiums/box/{symbol}/today` (항상 200). **오늘** = 주입 `Clock` 의 `clock.instant().atZone(Asia/Seoul).toLocalDate()` — 서버 기본 시간대·`LocalDate.now()` 금지(박스 Job 과 같은 기준, S9). 응답 `{boxDate, box?, current?, position?, distanceToEntry?, distanceToExit?}`: `box` 는 그날 행(없으면 null). `current = {rate, observedAt, fresh}` 는 최신 김프 스냅샷(없으면 null), `fresh = now − observedAt ≤ 10초`(#161 B9 와 같은 현재값 신선도). `position`(`PremiumBoxPosition`, kind WITHIN\|ABOVE_HIGH\|BELOW_LOW + percentile)과 두 거리(`%p`, P30·P80 − rate)는 **box 있음 ∧ current 있음 ∧ fresh** 일 때만 값, 아니면 null. 스냅샷 부재를 404 로 바꾸지 않는다(기존 `/current` 와 다른 점) | S11. 위치 계산을 웹에서 다시 짜면 알림·요약(#162)과 값이 갈린다. codex ISSUE-1·2 |
| D3 | Domain `PremiumBoxStore` 에 `findRange(pair, from: LocalDate, to: LocalDate): List<PremiumBox>` 를 더하고 `JdbcPremiumBoxStore` 가 유일키 범위 조회로 구현한다. 손상 행이 하나라도 있으면 부분 결과 대신 예외(아키텍처 규칙 "손상 row 가 하나라도 있으면 부분 결과를 반환하지 않는다") | S10, `.ai/rules/architecture.md` Persistence |
| D4 | 쌍은 `MarketPair.default(symbol)` — 집계 API 와 같다. Facade 는 api `PremiumFacade` 에 메서드를 더하고(Controller→Facade 단일 주입 유지) infrastructure 타입을 참조하지 않는다 | S7, 아키텍처 규칙 |
| D5 | 의미 오류(from>to, 60일 초과, 지원하지 않는 symbol)는 기존 `INVALID_PREMIUM_INPUT` **422**, 날짜 형식 오류·파라미터 누락은 Spring 바인딩의 **400 `INVALID_ARGUMENT`** — 집계 API 와 같다(#172 구현 중 정정: 처음 적은 "400" 은 현행 매핑 `GlobalExceptionHandler` 와 다른 오기였다) | S7 의 `translateInvalidInput` 패턴 |
| D6 | `http/api/premiums.http` 에 두 요청 샘플, `PublicEndpointPolicyTest` 에 두 경로 공개 단정을 더한다 | S8·S12 |

### 4.2 웹 — 디자인 기반

| ID | 결정 | 근거 |
|---|---|---|
| D7 | 테마: **다크 기본** + 라이트 전환(헤더 토글, `localStorage` 기억, 시스템 설정 미선택 시 다크). `.dark` 클래스를 `<html>` 에 둔다(이미 `@custom-variant dark` 있음). 첫 그림 깜빡임 방지 인라인 스크립트 | U3, S3 |
| D8 | 토큰 재정의: 배경·카드·테두리·텍스트를 터미널형 저채도 남색 계열(다크)·밝은 회색(라이트)으로, 두 모드 각각 정의(자동 반전 아님). 의미 색 토큰을 추가한다 — `--up`(빨강, 김프 상승·양수), `--down`(파랑, 하락·음수: 국내 관례 S6 유지), `--entry`(진입 구역), `--exit`(정리 구역), `--status-ok/warn/crit`. 컴포넌트에 hex 직기입 금지 | dataviz: 상태 색 예약, 텍스트는 텍스트 토큰 |
| D9 | 숫자는 Geist Mono + `font-variant-numeric: tabular-nums`. 김프는 소수 2자리 `%`, 차이는 `%p` 부호 표시, 원화는 천 단위 구분 | U3 |
| D10 | 레이아웃 골격: 상단 고정 헤더(로고·내비 대시보드/박스/포지션·테마 토글·로그인), 본문 최대폭 컨테이너, 카드 대신 얇은 테두리 패널. 지표 타일 공통 컴포넌트 `StatTile`(라벨·값·보조값·상태 점) | U3 미리보기 |
| D11 | 차트 공통: 이중 y축 금지 — 김프 차트와 환율 차트를 **위아래 두 패널로 분리**하고 시간축을 동기화한다. 동기화 대상은 **visible logical range** — 결손 시각(fxRate 없음)은 whitespace 점으로 두 패널 점 집합을 같게 둔다(초기·폴링·과거 구간 모두 같은 합치기 경로). 한쪽이 반대쪽 범위를 설정하는 동안 반대쪽 콜백은 무시(재진입 가드), 초기·인터벌 전환 시 두 패널 모두 같은 `[from,to]` 로 fit. 동기화는 차트 API 를 인자로 받는 작은 함수(`syncVisibleRange`, #173 CR1 에서 `syncTimeRange` 에서 개명)로 분리해 단위 테스트한다. 선 2px, 그리드는 테두리 토큰보다 옅게, 축 글자는 muted 토큰. 계열 색은 dataviz 검증 스크립트(`validate_palette.js`)를 두 모드 배경에서 통과한 값만 쓴다 | S4, dataviz 비협상 규칙 "One axis" |
| D12 | 모든 차트에 크로스헤어 + 툴팁(시각 KST, 김프, 해당 날짜 P30·P50·P80). 범례는 계열이 둘 이상일 때 항상 표시, 박스선은 선 끝 직접 라벨(`P30 0.99%`) | dataviz 상호작용·접근성 |

### 4.3 웹 — 박스 화면

| ID | 결정 | 근거 |
|---|---|---|
| D13 | 새 경로 `/box`(내비 "박스"). 대시보드 `/` 상단 지표 줄에도 박스 위치 타일 하나(링크로 `/box`) | U3 미리보기 |
| D14 | 지표 줄(D10 `StatTile` 4개): 현재 김프 · 박스 안 위치(`약 P38` / `30일 최고 위` / `30일 최저 아래`) · P30 까지 거리(`%p`) · P80 까지 거리. 값은 D2 응답. 오늘 박스 없음이면 "오늘 박스 없음(00:05 계산)" 한 타일로 대체 | D2, #162 C8 표기와 같게 |
| D15 | 메인 차트 기본 = 1시간봉 최근 30일(집계 1h, 한 번 조회 S7). 박스선 = D1 30일치를 **날짜별 계단선**(lightweight-charts `LineSeries` + `lineType: WithSteps`)으로 P30·P50·P80 세 줄, 각 box_date 00:00 KST 에 값이 바뀐다. 30일 최고·최저는 점선 두 줄(같은 방식). **결손 날짜**(D1 `missingDates`)에는 그 날 00:00 KST 시각에 **투명 색 값 점**(`color: 'transparent'`, 값은 다음 박스 날 값)을 넣어 그 날 구간만 그리지 않는다 — 전날 박스가 결손일까지 이어지지 않게(#174 CR2 정정: lightweight-charts 5.3 은 계열 안 whitespace 점에서 선을 끊지 않고 값 점끼리 잇는다. 처음 적은 "whitespace 점으로 끊는다"는 실측과 달랐다). 음영(D16)도 결손 날짜는 그리지 않는다 | U2 |
| D16 | 구역 음영: P30 아래(진입 구역)와 P80 위(정리 구역)를 날짜별 직사각형으로 옅게 칠한다 — lightweight-charts v5 series primitive(사용자 정의 그리기)로 구현. 색은 `--entry`·`--exit` 토큰 10~15% 불투명 | U2 "박스권 표시" |
| D17 | 1분봉 전환: 최근 24시간 1분봉(S7 한도 안) + 그 구간에 걸치는 box_date 2개의 박스선. 10초 폴링(현행 1m 주기 유지). 1일봉은 박스 화면에서 빼고 대시보드 차트에만 둔다(1일봉 위 일별 박스는 정보가 없다) | U2, S7 |
| D18 | 차트 아래 "오늘 박스" 표: P30·P50·P80·30일 최고·최저·표본(`42,684 / 43,200`)·입력 구간·계산 시각(KST). 차트 데이터의 표 보기(접근성)는 같은 표에 최근 7일 박스 행을 더하는 것으로 갈음 | dataviz "a table view exists" |
| D19 | 시간 처리: 현행 `+9h` 흉내(S5)를 공통 유틸 하나로 모으고 박스선도 같은 유틸을 쓴다. box_date → `YYYY-MM-DDT00:00+09:00` 의 epoch 에 같은 보정을 적용 | S5. 두 방식이 섞이면 계단 위치가 9시간 어긋난다 |
| D20 | 로딩·오류·빈 상태: 스켈레톤(차트 높이 고정), API 실패 시 패널 안 오류 문구 + 다음 폴링 재시도, 박스 0건이면 차트는 김프만 그리고 범례에 "박스 없음" | 현행 PremiumDisplay 의 "로딩 중/불러올 수 없음" 개선 |

### 4.4 웹 — 나머지 화면

| ID | 결정 | 근거 |
|---|---|---|
| D21 | 로그인·회원가입: 가운데 정렬 단일 패널, 새 input·button 토큰, 오류 문구 위치 통일. 동작(API 호출·리다이렉트)은 바꾸지 않는다 | U4 |
| D22 | 포지션 목록·상세: 표는 밀도 높은 행(행 높이 36px), 숫자 열 오른쪽 정렬 tabular, 손익 색은 `--up/--down` 토큰. 기존 `TrackingNotices.test.tsx`·`useTrackings.test.tsx` 계약은 유지 | U4 |

## 5. 기각한 대안

| 대안 | 기각 사유 |
|---|---|
| 박스선을 웹에서 분봉으로 직접 계산 | 정본은 저장 행(#159). 계산식이 둘이 되면 알림과 화면 값이 갈린다 |
| 김프·환율 이중 y축 유지 | dataviz 비협상 규칙. 두 척도를 한 축처럼 읽게 만든다 |
| 차트 라이브러리 교체(Recharts 등) | lightweight-charts 가 이미 있고 금융 시계열·크로스헤어·계단선·primitive 를 지원한다 |
| 박스 구역을 `BaselineSeries` 로 칠하기 | 기준값이 상수 하나라 날짜별로 바뀌는 P30·P80 을 표현할 수 없다 |
| 30일 1분봉 차트 | U2. 24h 한도로 30회 조회 또는 API 변경 필요 |

## 6. 외부 계약

없음. API·웹이 같은 저장소다. 새 공개 endpoint 2개는 D6 으로 정책 테스트에 고정한다.

## 7. 테스트 전략

- **API(D1~D6)**: Facade 단위 — 범위 검증(60일 경계 통과·61일 거부, from>to 거부), 없는 날짜는 `boxes` 에서 빠지고 `missingDates` 에 나옴. today — 고정 Clock 으로 KST 23:59(전날 박스)·00:00(그날 박스 조회, 행 없으면 box null)·00:05 경계, JVM 기본 시간대를 UTC 로 둔 테스트에서도 같은 날짜. box·current 조합 4가지(둘 다 있음/박스 없음/스냅샷 없음/둘 다 없음)와 신선도 경계(10초 정각 fresh, 10초+1ms stale → position·거리 null). `JdbcPremiumBoxStore.findRange` 통합 — 다른 MarketPair 행 미포함(음성 기준: 다른 쌍 행을 같은 날짜에 넣고 결과에 없음을 단정), 손상 행이면 예외. Controller contract — 응답 shape, today 의 box null 분기, 400. `PublicEndpointPolicyTest` 두 경로 공개.
- **웹 기반(D7~D12)**: vitest — 테마 토글이 `<html class>` 와 저장값을 바꾼다, 저장값 없으면 다크. 팔레트 — `validate_palette.js` 를 두 모드 배경으로 돌린 결과를 PR 본문에 붙인다(T3 기록).
- **박스 화면(D13~D20)**: vitest — 박스 목록 → 계단선 점 변환(box_date 경계 시각, KST 보정이 김프 점과 같은지, **결손 날짜에 whitespace 점이 들어가 전날 값이 이어지지 않음** — 판별력: 결손 없는 입력과 결과가 달라야 한다), `syncVisibleRange`(#173 CR1, 구 `syncTimeRange`) 가 재진입 없이 한 번만 반대쪽을 갱신하고 fxRate 결손 데이터에서도 whitespace 점으로 같은 논리 범위를 넘기는지(가짜 timeScale 객체), 위치 타일 문구 3분기(WITHIN·ABOVE_HIGH·BELOW_LOW)와 박스 없음. 차트 렌더는 jsdom 한계로 변환 함수까지만 단위 검증하고, 실제 그림은 로컬 화면 캡처를 PR 에 첨부(T4 사람 확인).
- **나머지 화면(D21~D22)**: 기존 테스트 통과 + 화면 캡처(다크·라이트).

## 8. 이슈 분해

| # | 이슈 | 선행 | 규모 |
|---|---|---|---|
| A #172 | [feat] 박스 조회 API — 구간·오늘 위치 (D1~D6) | 없음 | S~M (domain·infra·api, 태스크 5) |
| B #173 | [feat] 웹 디자인 기반 — 다크 기본 테마·토큰·헤더·공통 타일·차트 축 분리 (D7~D12) | 없음 | M (태스크 6) |
| C #174 | [feat] 웹 박스 화면 — 30일 박스 계단선·구역 음영·1분봉 전환·지표 타일 (D13~D20) | A, B | M (태스크 7) |
| D #175 | [feat] 웹 나머지 화면 디자인 적용 — 로그인·회원가입·포지션 (D21~D22) | B | S (태스크 4) |

- A 와 B 는 병렬, C 는 A·B 머지 뒤, D 는 B 머지 뒤(C 와 병렬 가능 — 겹치는 파일은 `Header`·`globals.css` 뿐이고 B 가 소유).
- 각 이슈 태스크 8개 이하라 더 쪼개지 않는다. parent 이슈 하나로 묶는다.

## 9. 미해결 · 후퇴 지점

- D16 구역 음영이 series primitive 로 성능·호환 문제가 나면 음영 없이 선 + 직접 라벨만 남긴다(박스 표시는 D15 로 충족). C 이슈 PR 에 사유를 적는다.
- D11 두 패널 시간축 동기화가 1분 폴링과 충돌(스크롤 튐)하면 환율을 차트 대신 지표 타일 + 작은 sparkline 으로 내린다.

## 10. 리뷰 이력

| 차수 | 지적 | 판정 | 반영 |
|---|---|---|---|
| codex 1차 ISSUE-1 (high) | today 의 '오늘' 계산 기준(Clock·KST) 미정 — UTC 서버에서 전날 박스 조회 | ACCEPT | D2 에 주입 Clock + Asia/Seoul 고정, 자정 경계·UTC JVM 테스트 |
| codex 1차 ISSUE-2 (high) | 박스 없음·스냅샷 없음·stale 조합의 응답 의미 미정 | ACCEPT | D2 응답을 nullable `current{rate,observedAt,fresh}` 로, position·거리는 셋 다 갖춰질 때만. 조합 4가지·신선도 경계 테스트 |
| codex 1차 ISSUE-3 (high) | 결손 날짜에서 계단선이 전날 박스를 연장 | ACCEPT | D1 `missingDates`, D15 whitespace 로 끊기, D16 음영 생략, 변환 테스트 |
| codex 1차 ISSUE-4 (medium) | 두 패널 logical range 동기화가 fxRate 결손에서 어긋남·재진입 | ACCEPT | D11 visible time range + 재진입 가드 + `syncTimeRange` 단위 테스트. 브라우저 E2E 인프라가 없어 pan/zoom 은 PR 화면 확인(T4)으로 둔다 |
| #173 CR1 (구현 실측) | visible time range 동기화는 마지막 봉 오른쪽 빈 공간·봉 사이 소수 위치를 표현하지 못해 김프 패널을 끌면 같은 시각이 두 패널에서 93px 어긋남(headless Chromium, lightweight-charts 5.3) | ACCEPT (조율 세션 재승인 2026-12-02) | D11 동기화 대상을 logical range 로. ISSUE-4 의 기각 사유(점 수 차이)는 whitespace 점으로 해소. `syncTimeRange` → `syncVisibleRange` |
| #174 CR2 (구현 실측) | 결손 날 whitespace 점이 계단선을 끊지 않는다 — lightweight-charts 5.3 `walkLine` 은 whitespace 를 뺀 값 점끼리 잇는다(캡처 확대로 결손 띠를 가로지르는 박스선 확인). 같은 이유로 D11·#173 CR1 의 "whitespace 가 선을 끊는다"는 전제 문구도 틀렸다(두 패널 시간축 맞춤 결론은 유효) | ACCEPT (조율 세션 재승인 2026-12-02) | D15 결손 날 점을 투명 색 값 점으로. 박스선 크로스헤어 마커 끔, 결손 날이 마지막이면 박스선 가격 축 라벨 끔 |
