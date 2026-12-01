# 개발자 이해문서 — feat: 30일 박스 밖 극단 알림과 일일 요약 박스 정보 (#162)

- PR/MR: https://github.com/geonyeop123/premium-spread/pull/170 · 이슈 #162 (상위 #156, 2-C)
- 브랜치: `feat/issue-162-box-extreme-summary` ← `dev`
- 작성: 2026-12-02 · 문맥: warm

## 1. TL;DR
- 김프가 그날 30일 박스의 최고를 넘거나 최저 아래로 내려가면 새 종류 `PREMIUM_BOX_EXTREME`(Discord market·무음·메일 없음)로 방향별 하루 1회 알린다.
- 09시 일일 요약에 오늘 박스 P30·P80·폭, 현재 김프의 박스 내 위치(근사 백분위), 보유 중이면 보유 기간을 더한다.
- migration 없이 기존 `owner_market_alert_state` 행 2개(`box-extreme-high`·`-low`)로 쿨다운을 저장한다.

## 2. 왜
- 1-A(#157)에서 1시간·24시간 신고저(`PREMIUM_NEW_EXTREME`)를 기본으로 껐다. 연 1,005회·170회로 너무 잦았기 때문이다. 대신 박스 전략에 의미 있는 극단, 즉 30일 박스 밖으로 나가는 순간만 연 37회 수준으로 조용히 알린다(상위 설계 `docs/work/kimp-box-alarm/design.md` D13, 브랜치 `docs/kimp-box-range-analysis`).
- 매일 아침 요약에서 오늘 박스와 현재 위치를 보면 진입·정리 판단 재료가 한 화면에 모인다(D16). 보유 일수는 60일 보유 기한(#163)과 같은 정본(에피소드 `opened_at`)을 쓴다.
- 제약: 새 종류는 `OwnerAlertKind` 에 행 추가만 한다(기존 행 수정은 1-A 소유). Flyway 예약 번호 V34 는 쓰지 않았다.

## 3. 무엇을 바꿨나

| 영역 | 파일 | 내용 |
|---|---|---|
| 종류·key·설정 | `domain/.../owneralert/OwnerAlertRouting.kt`, `ownermarket/MarketAlertModel.kt`, `BoxSignalSettings.kt` | `PREMIUM_BOX_EXTREME`(MARKET·SILENT), `MarketKeys.boxExtreme`, `extremeCooldown`(기본 1d, > 0) |
| 극단 정책 | `domain/.../ownermarket/BoxExtremePolicy.kt` (신규) | close > high / close < low, 방향별 `lastNotifiedAt` 쿨다운 |
| 박스 내 위치 | `domain/.../ownermarket/PremiumBoxPosition.kt` (신규) | 5점 선형 보간 근사 백분위, 박스 밖 `AboveHigh`/`BelowLow` |
| notice·본문 | `MarketNotice.kt`, `BoxSignalAlertContent.kt`, `OwnerMarketAlertContent.kt`, `DailySummaryPolicy.kt` | `MarketNotice.BoxExtreme`, 요약 notice 에 `box`·`currentRate`·`openedAt`(기본 null) |
| Job 배선 | `apps/batch/.../OwnerMarketSignalJob.kt`, `config/OwnerMarketAlertConfiguration.kt`, `OwnerMarketBoxProperties.kt`, `application.yml` | 박스 읽기 1회 공유, 극단 판정, 요약 입력 확장, `AccountOpenEpisodeReadPort` 선택 주입 |
| 문서 | `docs/runbooks/owner-market-alert.md`, `docs/work/alert-message-template/message-spec.md` | 극단 절·요약 박스 줄, env 2종 |

## 4. 설계

```mermaid
flowchart TD
  R[30초 회차] --> B["박스 읽기 1회<br/>attempt(box)"]
  B -->|성공| S[박스 신호 #161]
  B -->|성공| X[극단 판정<br/>BoxExtremePolicy]
  B -->|성공·null| Y[요약 입력<br/>09시 이후]
  B -->|예외| H1[박스 신호·극단 보류]
  B -->|예외| H2[그 회차 요약 보류<br/>다음 회차 재시도]
  E["에피소드 읽기<br/>attempt(episode)"] --> Y
  X -->|"close > high 또는 < low<br/>· 쿨다운 경과"| O[(state + outbox<br/>한 트랜잭션)]
  Y --> O
```

극단 판정은 포지션 관측(`account_pnl_latest`)을 보지 않는다. 박스 신호는 포지션을 모르면 보류하지만 극단은 시장 정보라 그대로 판정한다.

## 5. 주요 결정과 버린 대안

| 결정 | 이유 | 버린 대안 |
|---|---|---|
| 기준은 그날 저장된 박스 high·low 고정(C3) | 같은 날은 1일 쿨다운이라 그날 갱신값을 반영해도 결과가 같다. 다음 날 박스(00:05 저장)가 전날 극단을 포함한다 | 분봉을 다시 읽어 그날 최고·최저 반영 — 30초마다 하루치를 더 읽고 저장 행 정본 원칙과 어긋난다 |
| 쿨다운 = 경과 시간(`Duration`, 기본 1d) | 상위 설계 D17 이 Duration 설정 키로 정했다. 자정 직후 연속 알림(23:50·00:06)도 막는다 | 박스 날짜당 1회 — 다음 날 직전 알림 시각 이전에도 알릴 수 있지만 자정 경계에서 연속 알림 |
| 위치 = 5점 선형 보간 근사 백분위, "약" 표기(C8) | 박스 행에는 분포 전체가 아니라 low·P30·P50·P80·high 만 있다 | P30~P80 사이 비율 — D16 이 "백분위"라 명시. 분포 재조회 — 비용 |
| 보유 일수 = 경과 시간 일 단위 내림(C9) | 60일 보유 기한(#163)과 같은 기준 | 달력 날짜 차이 |
| 박스·에피소드 읽기 예외면 요약 보류(C10) | 기존 요약 입력(전일 집계·환율·실계정)과 같은 규칙. 값이 "없음"은 보내고 "예외"만 미룬다 | 예외를 "박스 없음"으로 표시 — 일시 장애를 데이터 부재로 오인시킨다 |

## 6. 동작 확인 방법

```bash
./gradlew :domain:test --tests 'io.premiumspread.domain.ownermarket.BoxExtremePolicyTest' \
  --tests 'io.premiumspread.domain.ownermarket.PremiumBoxPositionTest' \
  --tests 'io.premiumspread.domain.ownermarket.OwnerMarketAlertContentTest' --offline
./gradlew :apps:batch:test --tests 'io.premiumspread.application.job.ownermarket.OwnerMarketSignalJobTest' \
  --tests 'io.premiumspread.config.OwnerMarketBoxPropertiesTest' --offline
./gradlew :apps:batch:integrationTest --tests 'io.premiumspread.application.job.OwnerMarketBoxExtremeIntegrationTest' --offline
./gradlew test architectureTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon
```

- `BoxExtremePolicyTest`: 1일차 10:00 1건 → 같은 날 더 높아도 0건 → 다음 날 09:59 0건 → 10:00 1건, 경계 같음 0건, 방향 독립.
- `OwnerMarketBoxExtremeIntegrationTest`: 실제 MySQL 에서 포지션 관측 없이도 채널당 1행, 같은 분봉 재실행에 늘지 않음, 그날 박스 없으면 0행.
- 판별력: AC2·AC5·쿨다운 배선은 변이(포지션 의존 추가, 요약 보류 조건 제거, 쿨다운 30초 고정)로 실패를 확인했다(`dod.md` 증거 로그).

## 7. 후속·리스크·함정
- **요약이 박스 읽기에 결합됐다.** 박스 행 읽기가 계속 예외면 그날 요약도 나가지 않는다(runbook 보류 조건 표에 명시). 박스 행이 *없음*은 "박스 없음"으로 나간다.
- **쿨다운을 1분 미만으로 두면** 같은 분봉에서 두 번 판정되고 eventKey(분봉 시각)가 같아 outbox 중복으로 무시된다. 알림 없이 쿨다운만 다시 시작될 수 있다. 기본 1d 에서는 해당 없고, 하한 검증은 동결 계약 밖이라 넣지 않았다.
- 요약에 `보유 기간` 줄이 붙으면 메일 정렬 폭이 바뀐다(`순수익률  ` → `순수익률   `). 메일 본문 문자열을 단정하는 테스트는 이 점을 고려해야 한다.
- `application.yml` 은 dev 에 CRLF·LF 가 섞여 있다. 편집 도구가 줄바꿈을 정규화하지 않게 주의한다(이 PR 은 추가 줄만 넣었다).
- 다중 쌍(XRP 등)은 범위 밖이다 — 박스·극단 모두 기본 pair 하나다.
