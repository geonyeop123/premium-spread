# #159 30일 김프 박스 기준선 매일 계산·저장 + 계산 불가 알림 (2-A) — 설계

- 이슈: #159 (parent #156, 선행 #157)
- 트랙: L — domain · infrastructure:common · apps:batch 3개 모듈
- 상위 설계 정본: `docs/kimp-box-range-analysis` 브랜치 `docs/work/kimp-box-alarm/design.md` 의 D7·D17 (2026-12-01 사용자 승인). 이 문서는 그 결정을 현행 코드에 붙이는 구현 결정만 적는다.

## 1. 착수 시 재확인한 사실 (상위 설계 S9·S10·S17)

| # | 사실 | 근거 | 상위 설계와 |
|---|---|---|---|
| S9 | `premium_minute` 에 close·fx_rate 가 있고 MarketPair 3열 + minute_at 유일키. 읽기 포트 `PremiumAggregationReadPort.read(pair, window, unit)` 는 `[from,to)` 오름차순 | `AggregationPorts.kt:48`, `PremiumAggregationQueryRepository.kt:42-50`, `V13` | 같음 |
| S10 | 근거 충분성 `MarketEvidence.sufficient(actual, expected)` = actual·5 ≥ expected·4 (비율 0.8 고정) | `MarketObservation.kt:57-60` | 같음 |
| S17 | dev 의 마지막 Flyway = V28. V30(#158)·V31(#160) 예약, 이 작업은 **V32** | `db/migration/`, 병렬 실행 정보 | 번호만 바뀜 |
| S21 | owner outbox `account_pnl_mail` 는 `(event_key, channel)` 유일이고 같은 키 삽입은 무시된다 | `V19__add_owner_alert_channel.sql:10`, `OwnerAlertOutbox.kt:47-55` | 신규 확인 |
| S22 | `OwnerAlertOutbox.enqueue(signals = 빈 목록, rows)` 로 신호 상태 없이 행만 넣을 수 있다 | `JdbcOwnerAlertOutbox.kt:46-60` | 신규 확인 |
| S23 | `alert_kind` 에 DB CHECK 가 없다(VARCHAR(32)) — 새 종류는 enum 행 추가만 필요 | `V21`·`V22` | 신규 확인 |
| S24 | batch 통합 테스트는 Flyway 가 아니라 `apps/batch/src/integrationTest/resources/batch-schema.sql` 로 스키마를 만든다 | `batch-schema.sql:130` | 신규 확인 |

## 2. 결정

| ID | 결정 | 근거 |
|---|---|---|
| B1 | **도메인 모델** `PremiumBox`(domain `ownermarket` 패키지): pair, boxDate(KST LocalDate D), windowFrom·windowTo(Instant, [D−30일 00:00, D 00:00) KST), entry·mid·exit(백분위 p 와 값 짝 — 기본 P30·P50·P80), high·low(30일 close 최고·최저), sampleCount, expectedCount, computedAt. 불변식: from<to, entry.p<mid.p<exit.p, low≤entry≤mid≤exit≤high, sampleCount≥1 | D7 저장 값 |
| B2 | **백분위** `PremiumBoxCalculator.percentile(sorted, p)` 순수 함수 = numpy `linear`: h=(n−1)·p, 아래 값 + (위−아래)·(h−⌊h⌋). BigDecimal 로 계산하고 결과는 scale 6 HALF_UP. 입력 close 는 scale 4 라 6자리로 numpy float64 값과 1e-6 이내로 대조할 수 있다 | 이슈 "numpy linear 와 같은 정의" |
| B3 | **계산 판정** `PremiumBoxCalculator.compute(pair, day, minutes, settings, now): BoxOutcome` 순수 함수. 결과는 `Computed(box)` · `LastMinuteMissing` · `InsufficientEvidence(actual, expected)` 셋. 순서: (1) 마지막 분(D 00:00 − 1분) 행이 없으면 LastMinuteMissing (2) 표본 < ⌈기대 × min-evidence⌉ 이면 InsufficientEvidence (3) 아니면 Computed. 기대 = window-days × 1440 | D7 선행조건·근거 규칙 |
| B4 | **근거 비율** min-evidence 는 설정값(기본 0.8, 0<x≤1)이라 `MarketEvidence.sufficient`(0.8 고정)를 쓰지 않고 박스 계산기 안에서 `actual ≥ ceil(expected × ratio)` 로 판정한다. 0.8 에서는 기존 규칙과 같은 값이다 | D17 min-evidence 설정 키 |
| B5 | **저장 포트** `PremiumBoxStore`(domain): `find(pair, boxDate): PremiumBox?`, `saveIfAbsent(box): Boolean`. 구현 `JdbcPremiumBoxStore`(infrastructure:common) — `INSERT IGNORE` 대신 유일키 위반만 잡아 false 를 돌려준다(다른 오류를 삼키지 않는다). 기존 행은 절대 갱신하지 않는다 | D7 멱등 "그날 행이 저장되면 다시 계산하지 않는다". 다중 인스턴스 동시 저장도 유일키가 하나만 남긴다 |
| B6 | **테이블** V32 `premium_box_baseline`: korea_exchange·foreign_exchange·symbol·box_date 유일, window_from·window_to DATETIME(UTC, 기존 premium 테이블과 같은 Timestamp 규약), entry/mid/exit 의 percentile DECIMAL(4,3)·value DECIMAL(12,6) 짝(B11 보충), high/low DECIMAL(10,4), sample_count·expected_count INT, computed_at DATETIME(6), created_at. CHECK: window_from < window_to, 0 < entry_percentile < mid_percentile < exit_percentile < 1, low ≤ entry_value ≤ mid_value ≤ exit_value ≤ high, sample_count ≥ 1, sample_count ≤ expected_count. 같은 정의를 `batch-schema.sql` 에도 추가한다(S24) | append-only, MarketPair 보존 규칙 |
| B7 | **Job** `PremiumBoxBaselineJob`(apps:batch `application/job/ownermarket`), JobId `PREMIUM_BOX_BASELINE`, 기존 `JobExecutor`(lock·timeout)로 감싼다. 한 회차: now 의 KST 날짜 D, now < D compute-at 이면 Skipped → `find(pair, D)` 있으면 Skipped → 선행조건 확인용으로 `[to−1분, to)` 1행만 읽고 없으면 미저장 → 있으면 30일 구간 전체를 읽어 B3 판정 → Computed 면 saveIfAbsent → 실패 결과이고 now ≥ D compute-deadline 이면 BOX_UNAVAILABLE enqueue | D7 실행 시각·재시도·마감 |
| B8 | **Scheduler** `PremiumBoxBaselineScheduler`: cron `batch.scheduling.premium-box.cron` 기본 `30 * * * * *`(매분 30초 — 분 집계 `0 * * * * *` 와 겹치지 않는다). 시각 게이트(compute-at·deadline)는 Job 이 고정 Clock 으로 판단한다 — 테스트가 cron 이 아니라 Clock 으로 자정 경합을 재현할 수 있게 | D7 "1분 뒤 재시도" |
| B9 | **BOX_UNAVAILABLE 1건 보장**: eventKey `box-unavailable.{pairKey}.{yyyy-MM-dd}` 로 outbox 에 넣는다. 마감 뒤 회차마다 같은 키를 넣어도 (event_key, channel) 유일로 무시된다(S21). 신호 상태 행은 쓰지 않는다(S22) | 수용 기준 "1건" |
| B10 | **알림 종류** `OwnerAlertKind.BOX_UNAVAILABLE(email=false, OPS·SOUND)` 행 추가만 한다. 본문 `PremiumBoxAlertContent.unavailable(...)`: 날짜, 사유(23:59 분봉 없음 / 표본 n·기대 m·비율), 입력 구간. 라우팅은 기존 `OwnerAlertRouting.resolve` + `OwnerAlertRows.expand`. **메일 미발송 보장은 #157(D1: Discord 불가 시 메일 대체는 명시적 email=true override 일 때만) 머지 뒤에만 성립한다** — 현행 dev 의 `resolve` 는 Discord 가 없으면 default email=false 도 메일로 돌린다(`OwnerAlertRouting.kt:84`). #157 은 약한 의존으로 정리됐다(조율 세션 지시, 2026-12-01) — 기다리지 않고 행을 `email=false` 로 직접 추가하고, 이 작업은 기본 경로만 단정한다. Discord 불가 시 메일 미발송은 #157 이 소유·검증한다. #157 이 먼저 머지되면 PR 전에 rebase 하고 `OwnerAlertRouting.kt` 충돌은 BOX_UNAVAILABLE 행 추가만 남겨 해소한다 | D12, 1-A 와의 충돌 규칙(새 행만 추가) |
| B11 | **설정** `owner-alert.market.box.*` → `OwnerMarketBoxProperties`(apps:batch config): enabled(기본 true), window-days 30, entry-percentile 0.30, mid-percentile 0.50, exit-percentile 0.80, min-evidence 0.8, compute-at 00:05, compute-deadline 01:00. 검증: 0<entry<mid<exit<1, window-days ≥ 1, 0<min-evidence≤1, compute-at < compute-deadline — 아니면 기동 실패. 도메인에는 `PremiumBoxSettings` 값 객체로 넘긴다. 저장 컬럼은 B11 보충 | D17 |
| B12 | **활성 조건**: owner 시장 알림이 켜졌고(`OwnerMarketAlertEnabledCondition` 과 같은 채널 준비 조건) `box.enabled=true` 일 때만 Job·Scheduler bean 을 만든다. 2-B 가 같은 조건에서 박스를 읽는다 | 박스의 소비자는 시장 신호 Job 뿐 |
| B14 | **동시 저장**: 다중 인스턴스는 `JobExecutor` 분산 lock 으로 한 회차만 돌지만, lock 만료·수동 실행 경합에 대비해 `saveIfAbsent` 는 유일키 위반을 false 로 돌려주고 Job 은 false 를 "이미 저장됨"(Success)으로 본다. BOX_UNAVAILABLE 은 (event_key, channel) 유일로 중복이 무시된다 | codex 스펙 리뷰 #3 |
| B13 | 계산 실패 시 관측 예외는 기존 시장 Job 과 같이 클래스 이름만 로그에 남기고 Failure 로 돌려준다(연속 실패는 기존 JOB_CONSECUTIVE_FAILURES 가 알린다) | 기존 관측 예외 규약 |

### B11 보충 — 저장 컬럼 이름

상위 설계는 "P30·P50·P80" 이라 쓰지만 설정 키는 entry/mid/exit-percentile 이다. 컬럼을 `p30` 처럼 숫자로 고정하면 설정을 0.25 로 바꾼 날 컬럼 이름이 거짓이 된다. 그래서 `entry_percentile DECIMAL(4,3)`·`entry_value DECIMAL(12,6)` 짝으로 저장한다(mid·exit 동일). 2-B 는 값만 읽으면 된다.

## 3. 계약 승인에서 확정한 결정

| # | 질문 | 결정 (2026-12-01 사용자) |
|---|---|---|
| Q1 | 마감(01:00) 뒤에도 그날 행이 없으면 계속 재시도하는가 | **그날 끝까지 매분 재시도한다.** 선행조건 1행 조회를 먼저 해 23:59 분봉이 없는 동안 비용은 1행 조회뿐이다. 늦게 분봉이 생기면 그날 박스가 저장돼 2-B 판정이 재개된다. 표본 부족이면 매분 30일 조회가 반복되는 대가를 받아들인다. BOX_UNAVAILABLE 은 그래도 1건(B9) |

## 4. 범위 밖

- 박스 신호 판정·보류(2-B), 극단·요약(2-C), leverage 등 나머지 설정 키
- 운영 `premium_minute` 30일 연속성 확인(상위 설계 §7)
- 기존 OwnerAlertKind 행 수정(1-A=#157 소유)

## 5. 선행 의존과 충돌

- `OwnerAlertKind`·`OwnerAlertRouting` 파일은 #157 이 기존 행을 고친다. #157 은 약한 의존이다 — 이 작업은 BOX_UNAVAILABLE 행(email=false)을 먼저 추가하고, #157 이 먼저 머지되면 PR 전에 dev 로 rebase 해 행 추가만 남긴다. Discord 불가 시 메일 대체 규칙은 #157 소유다.
- `batch-schema.sql`·`docs/runbooks/owner-market-alert.md` 는 #158·#160·#157 과 겹친다. 머지 순서(#158 → #160 → #157 → #159)상 이 작업이 마지막이라 rebase 때 정리한다.

## 6. 테스트 전략

- domain unit: 백분위 numpy 대조(고정 표본, n=1·짝수·홀수, p=0/1 경계), 79%/80% 경계, 23:59 결측, 불변식 위반 거부, 입력 구간 계산(DST 없는 KST 고정, 월 경계).
- apps:batch unit(fake 포트): 시각 게이트(00:04 Skipped, 00:05 시도), 행 존재 시 Skipped·저장 호출 0, 마감 전 실패는 알림 0, 마감 뒤 실패는 알림 행 생성.
- infrastructure:common integration(MySQL): saveIfAbsent 두 번째 false + 행 불변, CHECK 위반 거부, MarketPair 다른 쌍은 find 에서 miss.
- apps:batch integration(공용 context): 자정 경합 재현 — 23:59 분봉 없이 00:05 실행 → 행 0, 분봉 삽입 후 00:06 실행 → 행 1·입력 구간 [D−30일 00:00, D 00:00), 같은 날 재실행 → 행 불변(computed_at 동일), 01:00 이후 실패 2회 → outbox BOX_UNAVAILABLE 1건(채널별 1행).

## 7. 리뷰 이력

| 차수 | 지적 | 판정 | 반영 |
|---|---|---|---|
| codex 스펙 1차 #1 (high) | Discord 부재 시 현행 라우팅은 email=false 종류도 메일로 대체한다 | ACCEPT — `OwnerAlertRouting.kt:84` 확인. 단 #157 이 이 규칙을 바꾸는 선행 이슈 | B10 에 메일 미발송 보장은 #157 소유임을 명시, AC6 은 기본 경로만 단정. 라우팅이 enum·resolve 한 곳 소유라 단위 테스트로 충분(Spring context 테스트는 추가하지 않음) |
| codex 스펙 1차 #2 (medium) | percentile 순서 불변식이 DB CHECK 에 없다 | ACCEPT | B6 CHECK 에 percentile 순서·범위, sample≤expected 추가, AC7 에 거부 단정 추가 |
| codex 스펙 1차 #3 (medium) | 동시 저장이 순차 호출로만 검증된다 | ACCEPT | B14 추가, AC7 에 두 스레드 동시 saveIfAbsent → true 1·false 1·행 1 단정 |
| codex 집중 1차 #1 (medium→R2 high) | Discord 불가 시 BOX_UNAVAILABLE 이 메일로 대체된다 | 구현 시점 보류(#157 소유 공통 규칙) → #157 dev 머지 후 rebase 로 해소 | `OwnerAlertRoutingTest` 에 emailOnly 채널 → 메일 없음, email=true override → 메일 단정 추가 |
| codex 집중 1차 #2 (medium) | 박스 zone 이 aggregation.zone 을 따라 KST 에서 벗어날 수 있다 | ACCEPT | Job zone 을 Asia/Seoul 고정, UTC 설정 회귀 테스트 |
| Claude 최종 리뷰 (Important) | 그날 행이 있는 회차 Skipped 가 연속 실패 기록을 지우지 않는다 | ACCEPT | already-computed → Success |
