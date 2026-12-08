# 계정 알림 매수김프 분모를 현재 국내가로 — 설계

- 이슈: https://github.com/geonyeop123/premium-spread/issues/192
- 트랙: M (domain 1모듈, main 3 · test 4~5 · runbook 1)

## 의도

수량이 같은 헤지의 gross 손익은 `q × [(K − F·E) − (K0 − F0·E)]`, 즉 원화 스프레드의 변화다.
지금은 현김프 분모가 현재 국내 정리가 K이고 매수김프 분모가 진입 국내 평단 K0라서, 진입 뒤 BTC 가격이 크게 움직이면
"차이 > 0 이면 이익"이 깨진다(실측 12-08: 시스템 +0.02%p, 실제 손익 약 −106,574원).
두 김프의 분모를 K로 맞춰 차이의 부호가 gross 손익 부호를 거스르지 않게 한다.

## 결정

| # | 결정 | 근거 |
|---|---|---|
| D1 | `HedgeQuote` 에 `entryPremiumPercent(entryKorea, entryForeign, fx, currentKorea)` 를 추가한다. 식은 `(entryKorea − entryForeign × fx) ÷ currentKorea × 100`, scale 2 HALF_UP. 기존 `premiumPercent` 는 현김프용으로 그대로 둔다 | 두 김프가 같은 E·같은 K를 쓰게 하는 한 곳. `premiumPercent(K0,F0,E)` 를 그대로 두면 다음 호출부가 또 K0 분모로 쓸 수 있으므로 이름으로 구분한다 |
| D2 | 호출부 두 곳 교체: `AccountPnlBreakdown.of` (HOLDING, currentKorea = koreaExit), `PositionObservation.flat` (FLAT, currentKorea = 기준 수량 bid VWAP) | 이슈 스코프. `PositionObservation.holding` 은 breakdown 값을 복사하므로 자동으로 따른다 |
| D3 | `entryKorea` 가 0 이면 `ArithmeticException` 을 던진다 | 지금 "평단 0 → 계산 불가 → 관측 0행(null)" 계약은 분모 K0=0 의 0 나눗셈에 기대고 있다. 분모가 K로 바뀌면 이 계약이 조용히 사라지고 평단 0이 거대한 음수 매수김프 → 가짜 UP 단계 알림으로 번진다. 같은 예외 타입을 유지해 `holdingOrNull`·`flat` 의 기존 catch 가 그대로 동작하게 한다 |
| D4 | 소비처(알림 문구 `AccountPnlAlertContent`·`ReferenceStepContent`, `ReferenceStepPolicy`, `JdbcAccountPositionHistoryStore`)는 코드를 바꾸지 않는다 | 모두 `entryPremiumPercent`/`premiumGapPercentPoint` 값을 그대로 받는다. 테스트 기대값만 새 정의로 갱신한다 |
| D5 | 부호 성질은 "반대 부호가 나오지 않는다"로 정의한다: 스프레드 변화 > 0 ⇒ 차이 ≥ 0, < 0 ⇒ ≤ 0, = 0 ⇒ = 0 | 두 김프를 각각 소수 둘째 자리로 반올림한 뒤 빼므로 아주 작은 손익은 차이 0.00 이 된다. HALF_UP 은 단조라 반대 부호는 불가능하다. 이슈의 "sign 일치(0 경계 포함)"를 반올림을 감안해 정확히 쓴 것이다 |
| D6 | 과거 `account_pnl_observation.entry_premium_percent` 행은 재계산하지 않고, 정의가 바뀐 날짜(배포일)와 이슈 번호를 runbook `포지션 이력` 절과 `기준 포지션 대비 단계` 절에 한 줄씩 남긴다. runbook 의 알림 예시 값도 새 정의로 갱신한다 | 이슈 제외 범위 + AC "정의가 바뀐 시점을 알 수 있다" |
| D7 | 알림 라벨 "매수김프"는 유지한다(계약 승인에서 확정) | 새 정의는 비교 기준인 PremiumTrading 의 "매수김프"와 같은 값이다. 라벨을 바꾸면 사용자가 익숙한 비교가 오히려 어긋난다 |

## 영향과 위험

- **ReferenceStep 연속성**: 저장된 `level` 은 옛 차이 기준이다. 배포 직후 첫 회차에서 새 차이가 단계 경계를 넘으면
  단계 알림이 1회 나간다(예: 실측 상태면 +0.02 → −1.10, DOWN −2단계). 새 값이 실제 손익과 같은 방향이므로 이 1회 알림은 올바른 알림으로 보고 상태를 초기화하지 않는다. runbook 에 적는다.
- **이력 컬럼 혼재**: 배포 시점 전후로 `entry_premium_percent` 의 분모가 다르다(D6).
- 박스·시장 김프(해외가 분모)와 계정 김프(국내가 분모)의 단위 차이, `Tracking.premiumRateDelta` 는 범위 밖이다.
  `premiumRateDelta` 의 부호 불일치는 `TrackingTest` 에 이미 계약으로 명시돼 있다.
