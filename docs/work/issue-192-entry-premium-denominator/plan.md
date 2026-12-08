# 계정 알림 매수김프 분모 — 구현 계획

- 설계: `design.md` · 계약: `dod.md` (FROZEN 2026-12-08)
- 모든 변경은 `domain` 모듈(`io.premiumspread.domain.accountpnl`)과 runbook 1개다.

## T1. 매수김프 공용 함수와 호출부 교체 (AC1·AC2·AC3·AC4, R1)

**파일**
- `domain/src/main/kotlin/io/premiumspread/domain/accountpnl/HedgeQuote.kt`
- `domain/src/main/kotlin/io/premiumspread/domain/accountpnl/AccountPnlBreakdown.kt` (:113, private `premiumPercent` 래퍼는 남기거나 지워도 됨)
- `domain/src/main/kotlin/io/premiumspread/domain/accountpnl/PositionObservation.kt` (:77)
- 테스트: `HedgeQuoteTest`, `AccountPnlBreakdownTest`, `PositionObservationTest`, `ReferenceStepPolicyTest`, 기대값이 바뀌는 `AccountPnlAlertContentTest`

**공개 시그니처**
- `HedgeQuote.entryPremiumPercent(entryKorea: BigDecimal, entryForeign: BigDecimal, fx: BigDecimal, currentKorea: BigDecimal): BigDecimal`
  - `(entryKorea − entryForeign × fx) ÷ currentKorea × 100`, `MathContext.DECIMAL128` 나눗셈, scale 2 HALF_UP (기존 `premiumPercent` 와 같은 정밀도 경로)
  - `entryKorea.signum() == 0` 이면 `ArithmeticException` (design D3 — `holdingOrNull`·`flat` 의 기존 catch 가 null 로 바꾼다)
- 호출부: HOLDING `entryPremiumPercent(korea.averageBuyPrice, foreign.entryPrice, fx, koreaExit)`, FLAT `entryPremiumPercent(reference.koreaAveragePrice, reference.foreignEntryPrice, fx, koreaExit)`

**테스트 (새로 쓰거나 바꾸는 것과 단언)**
- `HedgeQuoteTest`
  - `매수김프는 현재 국내가가 진입 평단과 같으면 premiumPercent 와 같다` — 여러 입력에서 `entryPremiumPercent(K0,F0,E,K0) == premiumPercent(K0,F0,E)` (AC2)
  - `매수김프 분모는 현재 국내가다` — 실측 K0/F0/E/K → 3.21 (AC1 보조)
  - `진입 평단이 0 이면 ArithmeticException` (D3)
  - 기존 `breakdown 과 같은 식` 테스트의 entry 단언을 `entryPremiumPercent(..., pnl.koreaExitPrice)` 로 갱신
- `AccountPnlBreakdownTest`
  - `실측 12-08 입력이면 매수김프 3_21 현김프 2_11 차이 -1_10` — 수량 0.15/−0.15, bid 64,333,000 · ask 47,594.1 단일 레벨, fx 1323.2 (AC1)
  - `수량이 같은 헤지에서 차이와 gross 손익은 반대 부호를 내지 않는다` — `java.util.Random(고정 seed)` 1,000건. K0·K ∈ [3e7, 2e8], F0·F ∈ [2e4, 1.5e5], E ∈ [1100, 1600], q ∈ [0.001, 2] 정도. 단언: gross>0 ⇒ gap≥0, gross<0 ⇒ gap≤0. 별도로 `K − F·E == K0 − F0·E` 가 되도록 만든 입력 몇 건에서 gap == 0 (AC3)
  - 기존 AC4 입력 기대값 갱신: 매수김프 0.53 → 0.50, 차이 1.25 → 1.28 (`음수 김프` 케이스는 0.53/−4.32 그대로)
- `PositionObservationTest`
  - `flat 매수김프` 단언을 `entryPremiumPercent(1e8, 70000, fx, o.koreaExitPrice)` 로 갱신
  - 평단 0 null 테스트 2건은 그대로 통과해야 한다 (R1)
- `ReferenceStepPolicyTest`
  - `실측 12-08 FLAT 관측이면 매수김프 3_21 차이 -1_10 이고 level 0 에서 DOWN -2 단계 알림` — `PositionObservation.flat(ReferenceLegs(0.15, 99467733, 0.15, 73610), MarketQuote([64,333,000×충분], [47,594.1×충분], 1323.2), at)` → `ReferenceStepPolicy.decide(ReferenceStepState(reference, FLAT, 0), ReferenceGap(FLAT, reference, obs), 0.5)` 의 alert direction DOWN, level −2 (AC4)
- `AccountPnlAlertContentTest`: breakdown 을 계산해 쓰면 문구 기대값 0.53/+1.25 → 0.50/+1.28 갱신. 고정값을 쓰면 손대지 않는다

**검증 명령**
- 반복: `./gradlew :domain:test --tests 'io.premiumspread.domain.accountpnl.*' --offline`
- 커밋 전: `./gradlew :domain:test --offline`

## T2. runbook 정의 변경 기록 (AC5)

**파일**: `docs/runbooks/account-pnl-alert.md`
- `포지션 이력` → `한계` 목록에 한 줄: 2026-12-08 배포(#192)부터 `entry_premium_percent` 분모가 진입 평단 → 현재 국내 정리가. 그 전 행은 옛 정의이며 재계산하지 않음
- `기준 포지션 대비 단계` → 판정 값 줄에 매수김프 정의(현재 국내가 분모, #192)와 배포 직후 단계 알림 1회 가능성
- `알림 메시지 예` 의 `매수김프 0.53% · 차이 +1.25%p` → `0.50% · +1.28%p`

**검증 명령**: `grep -n "#192" docs/runbooks/account-pnl-alert.md`, `bash docs/check-documentation.sh`
