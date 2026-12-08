# 개발자 이해문서 — fix: 계정 알림 매수김프 분모를 현재 국내가로 (#192)

- PR/MR: (생성 전)
- 브랜치: fix/issue-192-entry-premium-denominator ← dev
- 작성: 2026-12-08 · 문맥: warm

## 1. TL;DR
계정 알림의 매수김프를 `(K0 − F0·E) ÷ K0` 에서 `(K0 − F0·E) ÷ K` 로 바꿨다(K0 진입 국내 평단, F0 진입 해외가, E 현재 환율, K 현재 국내 정리가).
현김프와 매수김프의 분모가 같아져 "차이 = 현김프 − 매수김프"가 gross 손익과 반대 부호를 내지 않는다.
바뀐 코드는 `domain` 의 `HedgeQuote` 와 호출부 두 곳이고, 알림 문구·단계 판정·이력 저장은 새 값을 그대로 받는다.

## 2. 왜
- 수량이 같은 헤지(빗썸 현물 q, 바이낸스 숏 q)의 gross 손익은 `q × [(K − F·E) − (K0 − F0·E)]`, 즉 원화 스프레드의 변화다.
- 현김프는 `(K − F·E) ÷ K`, 매수김프는 `(K0 − F0·E) ÷ K0` 로 분모가 달라서, BTC 가격이 크게 움직이면 두 %의 차이가 손익과 다른 부호를 냈다.
- 실측(2026-12-08, BTC 약 −35%): 시스템은 차이 +0.02%p(본전 위)로 보였지만 실제 손익은 약 −106,574원. 새 식으로는 매수김프 3.21%, 현김프 2.11%, 차이 −1.10%p.
- 목표: 차이의 부호만 보고 손익 방향을 읽을 수 있게 한다. 순손익(원)·순수익률은 두 거래소 체결가로 직접 계산하므로 원래 맞았고 바뀌지 않는다.

## 3. 무엇을 바꿨나

| 파일 | 변경 |
|---|---|
| `domain/.../accountpnl/HedgeQuote.kt` | `entryPremiumPercent(entryKorea, entryForeign, fx, currentKorea)` 추가. 진입 평단 0 이면 `ArithmeticException` |
| `domain/.../accountpnl/AccountPnlBreakdown.kt` | HOLDING 매수김프를 새 함수로(K = 계정 수량 bid VWAP) |
| `domain/.../accountpnl/PositionObservation.kt` | FLAT 매수김프를 새 함수로(K = 기준 수량 bid VWAP) |
| 테스트 5개 | 실측 입력, K=K0 동치, 고정 seed 1,000건 부호 성질, 스프레드 변화 0 → 차이 0, FLAT 실측 + ReferenceStep DOWN −2, K≠K0 환율 민감도. 기대값 갱신(0.53→0.50, +1.25→+1.28, golden 문구 2건) |
| `docs/runbooks/account-pnl-alert.md` | 정의 변경 날짜(#192), `entry_premium_percent` 혼재 안내, 환율 민감도 설명 교정, 메일 예시 값 |
| `.ai/PROJECT_STATUS.md` | #192 한 줄 |

## 4. 설계

```mermaid
flowchart LR
  subgraph HedgeQuote
    P["premiumPercent(K, F, E)<br/>(K − F·E) ÷ K"]
    EP["entryPremiumPercent(K0, F0, E, K)<br/>(K0 − F0·E) ÷ K<br/>K0 = 0 → ArithmeticException"]
  end
  B["AccountPnlBreakdown.of<br/>(HOLDING)"] --> P
  B --> EP
  F["PositionObservation.flat<br/>(FLAT)"] --> P
  F --> EP
  B --> H["PositionObservation.holding<br/>(breakdown 값 복사)"]
  H --> G["차이 = 현김프 − 매수김프"]
  F --> G
  G --> A["계정 알림 문구 · ReferenceStepPolicy · account_pnl_observation"]
```

두 김프가 같은 분모 K를 쓰므로 `차이 = [(K − K0) − E·(F − F0)] ÷ K` 이고, 분자가 곧 수량 1당 gross 손익이다.
각 %를 소수 둘째 자리 HALF_UP 으로 반올림해도 단조라서 반대 부호는 불가능하고, 아주 작은 손익만 0.00 이 된다.

## 5. 주요 결정과 버린 대안
- **기존 `premiumPercent` 를 고치지 않고 별도 함수를 둔다.** `premiumPercent(K0, F0, E)` 를 그대로 남기면 다음 호출부가 다시 K0 분모로 쓸 수 있어 이름으로 구분했다. 공용 꼬리(빼기·나누기·×100·반올림) 헬퍼로 합치는 것은 두 함수가 짧아 하지 않았다.
- **평단 0 → 계산 불가(null) 계약을 명시적으로 지킨다.** 기존에는 분모 K0=0 의 0 나눗셈이 우연히 이 계약을 지켰다. 분모가 K로 바뀌면 평단 0이 거대한 음수 매수김프 → 가짜 UP 단계 알림이 되므로, 같은 예외 타입을 직접 던져 `holdingOrNull`·`flat` 의 기존 catch 를 그대로 쓴다.
- **"부호 완전 일치" 대신 "반대 부호 없음"으로 검증한다.** 반올림 때문에 손익이 아주 작은 양수여도 차이는 0.00 일 수 있다. 이슈의 "0 경계 포함 부호 일치"를 이 의미로 정확히 썼다.
- **과거 이력 행은 재계산하지 않고, ReferenceStep 상태도 초기화하지 않는다.** 배포 직후 첫 회차에 단계 알림이 1회 나갈 수 있지만 새 차이가 실제 손익 방향이므로 올바른 알림으로 본다(계약 승인 때 확정).
- **알림 라벨 "매수김프"는 유지한다.** 새 값이 비교 기준 사이트(PremiumTrading)의 "매수김프"와 같은 값이다.

## 6. 동작 확인 방법

```bash
./gradlew :domain:test --tests io.premiumspread.domain.accountpnl.AccountPnlBreakdownTest --offline   # AC1 실측, AC3 부호 성질
./gradlew :domain:test --tests io.premiumspread.domain.accountpnl.HedgeQuoteTest --offline            # AC2 K=K0 동치, 평단 0 예외
./gradlew :domain:test --tests io.premiumspread.domain.accountpnl.ReferenceStepPolicyTest --offline   # AC4 FLAT 실측 → DOWN −2
./gradlew :domain:test --tests io.premiumspread.domain.accountpnl.PositionObservationTest --offline   # 환율 민감도, 평단 0 → null
```

- 구현 전 RED: 옛 식으로는 실측 매수김프 2.08(기대 3.21), 무작위 성질에서 gross>0 인데 차이 −14.80.
- 전체 스위트(`test architectureTest verifyMigrations` + common·api·batch `integrationTest`) 1회 통과. 판정은 `dod.md` 최종 판정 절.
- 배포 후 확인: 다음 정시 보고의 "현김프 · 매수김프 · 차이"에서 차이 부호가 순손익(원) 부호와 같은지 본다.

## 7. 후속·리스크·함정
- **환율 민감도가 바뀌었다.** 옛 식은 차이가 환율에 비례해 "차이 0 이면 환율이 움직여도 0"이었다. 새 식에서는 환율 민감도가 해외 leg 손익 `(F0 − F)` 에 비례한다. 해외가가 진입가에서 많이 벗어나 있으면 가격이 그대로여도 환율만으로 단계 경계를 넘는다. 실측 입력에서는 환율 1323.2 → 1400 에 차이가 −1.10 → +2.00 으로 움직인다. gross 손익이 실제로 그렇게 움직이므로 의도된 동작이다(runbook 반영).
- **`account_pnl_observation.entry_premium_percent` 에 두 정의가 섞인다.** 2026-12-08 배포 전 행은 분모 K0 다. 두 구간을 직접 비교하지 않는다.
- **배포 직후 단계 알림 1회 가능.** 저장된 level 은 옛 차이 기준이다.
- 범위 밖(점검만): 박스·시장 김프는 해외가×환율 분모라 계정 김프와 약 0.05%p 단위가 어긋난다. `Tracking.premiumRateDelta` 는 진입 시점 값과의 차이라 부호 불일치가 `TrackingTest` 에 이미 계약으로 적혀 있다.
- `docs/work/alert-message-template/message-spec.md` 의 예시 값(0.53%/+1.25%p)은 지난 작업의 동결 산출물이라 그대로 두었다. 예시 숫자로만 쓰인다.
- ktlint 는 로컬 부트스트랩이 CI 전용이라 PR CI(quality-gate 5단계)가 최종 확인한다. 변경 main 파일에 130자 초과 줄은 없다.
