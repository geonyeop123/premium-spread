# 개발자 이해문서 — feat: 인프라 정지 구간 김프 시세를 자동으로 백필한다

- PR/MR: https://github.com/geonyeop123/premium-spread/pull/244 — 이슈 [#195](https://github.com/geonyeop123/premium-spread/issues/195)
- 브랜치: feat/issue-195-premium-outage-backfill ← dev
- 작성: 2026-12-18 · 문맥: warm

## 1. TL;DR

- 인프라(MySQL·Redis·batch)가 멈췄던 구간의 김프 분봉을 빗썸·바이낸스 선물·Twelve Data 과거 시세로 다시 만들어 채우는 batch Job `PremiumBackfillJob`을 추가했다.
- 채운 분봉에서 시간봉·일봉·지난 날짜 박스 기준선까지 다시 계산한다. 실시간 분봉은 절대 덮지 않고(insert-if-absent), 채운 분봉은 `count=4`로 구분한다.
- 백필이 끝나기 전에 "전일 집계 없음"·"박스 없음" 같은 거짓 알림이 나가지 않도록 프로세스 안 게이트(`PremiumBackfillGate`)로 알림 일부를 미룬다.

## 2. 왜

- **배경:** 로컬 상시 운영 환경에서 인프라가 멈추면 그 구간의 `premium_minute`가 비고, 그 위에 쌓이는 시간봉·일봉·30일 박스 기준선과 차트가 함께 깨진다. 지금까지는 사람이 수동 도구로 원천 3개를 받아 SQL로 넣고 Redis를 손봤다(이슈 본문 "수동 절차에서 확인된 사실").
- **문제:** 수동 절차는 사람이 정지를 알아채야 시작되고, 그 사이 다른 Job이 먼저 돌아 "집계 없음"·"박스 없음" 알림을 거짓으로 보낸다(F8).
- **목표:** 수동 절차에서 확정된 계산 규칙(F1~F8)을 그대로 자동화한다. 트리거·외부 API 실패 처리·Job 순서는 계약 승인에서 D1-A·D2-A·D3-A로 정했다.
- **제약**
  - Redis key·TTL·payload 계약은 바꾸지 않는다.
  - Flyway migration은 쓰지 않는다(예약 V36 미사용).
  - `ticker_*` 집계는 #239 소유라 건드리지 않는다.
  - 기본 pair(BTC 빗썸/바이낸스)만 지원한다.

## 3. 무엇을 바꿨나

| 모듈 | 파일 | 역할 |
|---|---|---|
| domain | `premium/backfill/MinuteGaps.kt` | 앞뒤가 실제 분봉으로 막힌 결측만 공백으로 찾는다(D4) |
| domain | `premium/backfill/BackfillMinuteBars.kt` | 3원천 1분봉 → 4쌍 김프로 분봉(count=4) 계산, 빗썸 5분 이하 결측 평탄 채움(D5·D6) |
| domain | `premium/backfill/PremiumRollup.kt` | 하위 봉 → 시간봉·일봉 롤업(기존 `aggregateData`와 같은 공식) |
| domain | `PremiumSourceHistoryPort`, `PremiumBackfillWritePort` | 새 포트 2개 |
| infrastructure:common | `PremiumAggregationRepository.insertMinutesIfAbsent` | 평범한 `INSERT` + 중복 키 예외를 "넣지 않음"으로 본다. 행마다 commit하고 실제로 넣은 분만 돌려준다 |
| infrastructure:batch | `backfill/PremiumSourceHistoryAdapter.kt` | 빗썸 `to` 커서 역페이징, 바이낸스 1500개 페이징, Twelve Data 3일 분할, 재시도. 받다 끊기면 예외(all-or-nothing) |
| infrastructure:batch | `cache/PremiumBackfillWriteAdapter.kt` | DB insert-if-absent 위임 + 기존 `saveAggregation(MINUTES)`로 Redis 분봉 쓰기 |
| apps:batch | `application/job/premium/PremiumBackfillJob.kt` | 스캔·채움·정합 점검·게이트 열기 순서를 조합 |
| apps:batch | `PremiumBackfillGate.kt` | 기동 시 닫힘 → 성공 정리 시 열림, `gate-max-wait`(30분) 뒤 degraded로 열림 |
| apps:batch | `OwnerMarketSignalJob`, `PremiumBoxBaselineJob` | 게이트가 닫혀 있으면 일일 요약·`BOX_HOURLY`·`BOX_UNAVAILABLE`만 미룬다 |
| apps:batch | `PremiumBackfillScheduler`, `PremiumBackfillConfiguration`, `PremiumBackfillProperties`, `application.yml` | cron `40 * * * * *`, `premium-backfill.*` 설정, `JobId.PREMIUM_BACKFILL` |
| docs | `owner-market-alert.md` runbook, `ARCHITECTURE_DESIGN.md`, `PROJECT_STATUS.md` | 운영 절차·설정 표·데이터 흐름 |

## 4. 설계

한 번의 Job 실행 순서다. 어느 단계든 실패하면 `Failure`를 돌려주고 게이트는 닫힌 채로 남는다. 다음 실행이 DB 상태에서 남은 일을 다시 찾는다.

```mermaid
flowchart TD
  S[Scheduler 매분 40초] --> J{스캔할 차례인가<br/>게이트 열림 뒤엔 10분마다}
  J -- 아니오 --> X[Skipped]
  J -- 예 --> R[DB+Redis 분봉 7일 읽기]
  R --> RT{기동 뒤 실시간 분봉이 있나}
  RT -- 없음 --> W[Skipped awaiting-realtime-minute<br/>게이트 닫힘 유지]
  RT -- 있음 --> G[MinuteGaps.find<br/>처리한 구간 기억은 제외]
  G --> L[원천 3개 load<br/>스캔당 최대 3묶음]
  L -- 예외 --> F[이 묶음은 아무것도 안 씀<br/>Failure]
  L --> B[BackfillMinuteBars.build count=4]
  B --> I[premium_minute insert-if-absent]
  I --> C[넣은 분 중 25시간 이내 → Redis 분봉]
  C --> RC[정합 점검<br/>count=4 분봉이 든 시간봉·일봉·박스 재계산<br/>첫 스캔·직전 실패 뒤엔 Redis 분봉 재쓰기]
  RC --> O{남은 묶음·settle 대기 없음?}
  O -- 예 --> GO[게이트 열기]
  O -- 아니오 --> N[다음 실행에서 이어서]
```

```mermaid
sequenceDiagram
  participant BF as PremiumBackfillJob
  participant Gate as PremiumBackfillGate
  participant OM as OwnerMarketSignalJob
  participant BX as PremiumBoxBaselineJob
  Note over Gate: 기동 시 닫힘
  OM->>Gate: isOpen?
  Gate-->>OM: false → 일일요약·BOX_HOURLY 판정 보류(상태 불변)
  BX->>Gate: isOpen?
  Gate-->>BX: false → BOX_UNAVAILABLE 보류(박스 계산은 그대로)
  BF->>Gate: 성공 정리 → open()
  OM->>Gate: isOpen?
  Gate-->>OM: true → 기존대로 발송
  Note over Gate: 실패만 이어지면 기동 30분 뒤 degraded 로 열림
```

## 5. 주요 결정과 버린 대안

| 결정 | 이유 | 버린 대안 | trade-off |
|---|---|---|---|
| D1-A: 기동 직후 매분 + 정리 뒤 10분마다 스캔 | batch는 살아 있고 MySQL·Redis만 멈춘 경우도 잡는다 | B 기동 시 1회(재기동 없는 정지를 놓침), C 수동 HTTP 엔드포인트(batch에 web 계층·인증이 새로 생김) | 10분마다 7일치 분봉(약 1만 행)을 읽는다 |
| D2-A: 묶음 단위 all-or-nothing, 다음 스캔 재시도 | 원천 하나만 일부 받은 채 쓰면 공백 안에 구멍이 남는다 | B 받은 만큼 채움 | 원천 하나가 계속 실패하면 그 공백 전체가 늦게 채워진다 |
| D3-A: 프로세스 안 게이트 | 다른 Job 변경이 게이트 확인 한 줄이다 | B 스케줄러 전체 지연(실시간 분봉 Job까지 멈추면 공백 끝을 알 수 없음), C 게이트 없음 | 재기동 없는 인프라 복구 직후에는 다음 스캔(최대 10분)까지 알림이 먼저 나갈 수 있다 |
| `INSERT` + `DuplicateKeyException` (INSERT IGNORE 아님) | `INSERT IGNORE`는 값 오류까지 경고로 낮춘다 | `INSERT IGNORE`, 기존 `saveMinute`(덮어쓰기) | 행마다 왕복이 생긴다 |
| 시간봉·일봉은 덮어쓰기(upsert), 박스는 `saveIfAbsent` | 집계는 같은 공식으로 다시 계산하면 결과가 정해진다. 박스 행은 그날 실제로 쓰인 값이다 | 수동 SQL처럼 집계도 INSERT IGNORE | 원천 수집만 끊긴 시간은 백필 분을 포함해 다시 계산된다 |
| `rollup-settle`(2분) 지난 구간만 재계산 | 정규 집계 Job이 그 구간을 다시 쓰지 않는 시점 뒤에 써야 백필이 마지막 쓰기가 된다 | 즉시 재계산 | 끝난 직후 구간은 다음 실행에서 채워진다 |
| 정합 점검을 DB의 `count=4` 표식에서 다시 찾음 | 프로세스 메모리에 기대지 않으므로 중간 실패·재기동 뒤에도 이어서 고친다. 새 테이블이 필요 없다 | 진행 상태 테이블(migration 필요) | 실시간 분봉이 우연히 count=4이면 후보가 되지만, count 합이 맞으면 다시 쓰지 않는다 |
| Redis 계약 유지(D7) | `modules:redis`·runbook 계약 변경을 피한다 | payload에 분 시각을 넣어 member를 유일하게 | 아래 7절 ZSet 합쳐짐 한계가 남는다 |

## 6. 동작 확인 방법

DoD 수용기준 8개(전부 T1)가 각 테스트 클래스에 대응한다(`dod.md`).

```bash
# 도메인 순수 계산 (AC1~AC3)
./gradlew :domain:test --tests 'io.premiumspread.domain.premium.backfill.*' --offline
# 원천 adapter, MockWebServer (AC4)
./gradlew :infrastructure:batch:test --tests io.premiumspread.infrastructure.batch.backfill.PremiumSourceHistoryAdapterTest --offline
# insert-if-absent, MySQL Testcontainers (AC5)
./gradlew :infrastructure:common:integrationTest --tests io.premiumspread.infrastructure.common.persistence.jdbc.premium.PremiumMinuteInsertIfAbsentIntegrationTest --offline
# Job 규칙·게이트 (AC6·AC7)
./gradlew :apps:batch:test --tests '*PremiumBackfillJobTest' --tests '*BackfillGateAlertTest' --offline
# 2일 공백 end-to-end, MySQL·Redis·MockWebServer (AC8)
./gradlew :apps:batch:integrationTest --tests io.premiumspread.application.job.PremiumBackfillJobIntegrationTest --offline
```

- AC8은 2026-05-09T13:30Z~05-11T13:30Z 공백을 한 번에 채운다. count=4 분봉 2880행, Redis 분봉 869개(25시간 이내), 시간봉 49행, 일봉 3일, 05-09·05-11 박스 생성과 기존 05-10 박스 보존을 단언한다.
- 운영에서는 batch 로그의 `premium-backfill` Job 결과와 `SELECT COUNT(*) FROM premium_minute WHERE count = 4`로 채운 분을 확인한다. 설정 표는 `docs/runbooks/owner-market-alert.md#인프라-정지-구간-김프-백필`에 있다.

## 7. 후속·리스크·함정

- **같은 값 분봉의 Redis ZSet 합쳐짐 (보류, 후속 이슈 후보)**
  - 원인: Redis 분봉 ZSet은 member가 payload 문자열이다. 그래서 연속된 분의 값이 정확히 같으면 member 하나로 합쳐진다.
  - 영향 범위
    - 실시간 경로에도 있던 기존 한계다.
    - 빗썸 평탄 채움, 바이낸스 OHLC, 환율이 모두 같을 때만 생긴다.
    - 끝난 시간봉은 DB 분봉 합으로 다시 맞춰진다.
  - 고치려면 Redis payload 계약을 바꿔야 해서 D7 범위 밖이다.
- **Twelve Data `code=429` 본문은 재시도하지 않는다 (보류).** 기존 `ExchangeRateClient`와 같은 동작이다. 그 묶음은 실패로 남고 다음 스캔에서 다시 받는다. 게이트는 30분 뒤 degraded로 열린다.
- **원천 응답이 중간에 끊긴 경우:** 빗썸 빈 페이지나 진행하지 않는 페이지, 바이낸스의 진행하지 않는 페이지는 예외로 본다(리뷰에서 고침). 바이낸스 빈 페이지는 "그 뒤로 데이터 없음"(D2의 결측)이라 정상으로 끝낸다.
- **insert가 묶음 중간에 실패한 경우:** 이미 commit된 분봉이 있을 수 있다. 그래서 다시 읽고, 다음 스캔에서 Redis 분봉을 다시 쓴다(리뷰에서 고침).
- **실시간 writer와의 경합:** 실시간 Job은 실행 시점의 직전 분만 쓴다. 공백 분은 뒤쪽 분봉이 이미 있는 분이라 겹치지 않는다. 겹쳐도 insert-if-absent라 실시간 값이 남는다.
- **함정**
  - 7일보다 긴 정지와 이력이 없는 새 환경은 공백으로 보지 않는다. 구간 시작 쪽이 막혀 있지 않기 때문이다.
  - 빗썸 연속 결측이 6분 이상이면 점검으로 보고 채우지 않는다.
  - 채울 수 없는 공백은 재기동할 때마다 한 번 더 원천을 받는다. 처리한 구간 기억이 프로세스 메모리에만 있기 때문이다.
- **범위 밖:**
  - 화면에서 count=4 봉 구분
  - 기본 외 MarketPair
  - 운영자 수동 엔드포인트
