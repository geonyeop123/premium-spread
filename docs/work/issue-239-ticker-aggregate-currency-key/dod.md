---
feature: ticker 분·시·일 집계 unique key에 currency 포함
slug: issue-239-ticker-aggregate-currency-key
status: FROZEN
frozen_at: 2026-12-18 (사용자 '이대로 승인' — 코디네이터 msg_21df47aada93. V9 중복 lookup 인덱스 정리는 보류)
verdict_commit:
source: https://github.com/geonyeop123/premium-spread/issues/239
---

## 범위

**포함**

- `V35` append-only migration: `ticker_minute`·`ticker_hour`·`ticker_day` unique key를 `(exchange, symbol, currency, {unit}_at)`으로 교체(design D1)
- `TickerAggregationRepository` upsert에서 currency 갱신 제거(D3)
- `TickerAggregationQueryRepository.findLatestMinute`에 currency 조건, `JpaTickerRepositoryAdapter`가 거래소 region 규칙으로 currency를 넘김(D4)
- `apps/batch/src/integrationTest/resources/batch-schema.sql` unique key 동기화(D5)

**제외** *(명시적으로 하지 않는 것 — scope creep 차단선)*

- V1~V34 수정, premium_* 집계·백필 파일(#195 소유)
- V9 `idx_ticker_{unit}_lookup` 중복 인덱스 정리(D2)
- `MarketData.kt`의 USDT→USD 접기 변경(D6), Redis 최신 ticker key `ticker:{exchange}:{symbol}`의 currency 추가
- 운영 DB에 대한 수동 조작(배포 시 api Flyway가 V35를 적용한다)

## 기존 gate 조사

| 찾아본 것 | 있었나 | 쓸 수 있나 |
|---|---|---|
| architecture test | 있음 — root `architectureTest` | 회귀 방어선(R1). unique key 자체는 재지 않는다 |
| lint 규칙 | 있음 — ktlint·detekt(`quality-gate.yml`) | 회귀 방어선(R1) |
| custom gradle task | 있음 — `:infrastructure:common:verifyMigrations`(버전 유일성·파괴 SQL 금지), `:infrastructure:common:integrationTest`(Flyway 실제 MySQL, `migration/V*MigrationIntegrationTest` 관례), `:apps:batch:integrationTest`(`batch-schema.sql` fixture) | verifyMigrations는 R2. migration·writer·reader 동작은 기존 테스트가 재지 않아 새 테스트를 만든다 |
| CI job | 있음 — `.github/workflows/quality-gate.yml` | PR에서 같은 gate가 다시 돈다 |

## 수용기준

| # | 수용기준 (관찰 가능) | 근거 | 출처 | 티어 | 검증 수단 | 검증 명령 | 통과 조건 |
|---|---|---|---|---|---|---|---|
| AC1 | (a) 빈 DB에 최신을 적용하면 세 테이블의 unique 인덱스가 각각 정확히 하나이고 열이 `exchange, symbol, currency, {minute_at\|hour_at\|day_at}` 순서이며 `uk_exchange_symbol_{unit}`이 없다. (b) V34 상태에서 세 테이블에 row를 넣고 최신을 적용하면 migrate가 성공하고 그 row들의 값이 바뀌지 않으며, 이어서 같은 `(exchange, symbol, 시각)`에 다른 currency row INSERT는 성공하고 같은 currency row INSERT는 duplicate key로 실패한다 | 이슈 "할 일" 1·3 | `요구` | T1 | `신규테스트` `io.premiumspread.infrastructure.common.migration.V35TickerAggregateCurrencyKeyMigrationIntegrationTest` | `./gradlew :infrastructure:common:integrationTest --tests '*V35TickerAggregateCurrencyKeyMigrationIntegrationTest' --offline --no-daemon` | exit 0 |
| AC2 | Flyway 최신 스키마에서 `TickerAggregationRepository`로 같은 거래소·심볼·시각에 currency `USD`·`USDT` 두 집계를 분·시·일 각각 저장하면 테이블마다 row 2개가 각자의 값으로 남고, 이어서 `USD`를 새 값으로 다시 저장하면 row는 2개 그대로이며 `USD` row만 새 값, `USDT` row는 이전 값이다 | 이슈 "할 일" 2(writer) | `요구` | T1 | `신규테스트` `io.premiumspread.infrastructure.common.persistence.jdbc.ticker.TickerAggregationRepositoryIntegrationTest` | `./gradlew :infrastructure:common:integrationTest --tests '*TickerAggregationRepositoryIntegrationTest' --offline --no-daemon` | exit 0 |
| AC3 | (a) Flyway 최신 스키마에서 `TickerAggregationQueryRepository.findLatestMinute(exchange, symbol, currency)`는 같은 거래소·심볼에 다른 currency의 더 최근 minute row가 있어도 요청 currency의 최신 row만 돌려주고, 그 currency row가 없으면 null이다. (b) `JpaTickerRepositoryAdapter.findLatestSnapshotByExchangeAndSymbol`은 캐시 miss 때 `bithumb`이면 `KRW`, `binance`면 `USD`로 집계를 조회하고, 모르는 거래소면 집계 조회 없이 null이다 | 이슈 "할 일" 2(reader), MarketPair identity 규칙 "다른 pair 데이터로 보정하지 않는다" | `요구` | T1 | `신규테스트` `io.premiumspread.infrastructure.common.persistence.jdbc.ticker.TickerAggregationQueryRepositoryIntegrationTest` + `기존` `io.premiumspread.infrastructure.ticker.JpaTickerRepositoryAdapterTest`(갱신) | `./gradlew :infrastructure:common:integrationTest --tests '*TickerAggregationQueryRepositoryIntegrationTest' --offline --no-daemon` 그리고 `./gradlew :apps:api:test --tests '*JpaTickerRepositoryAdapterTest' --offline --no-daemon` | 둘 다 exit 0 |
| AC4 | batch 통합 테스트 fixture(`batch-schema.sql`)에서도 AC2의 다른-currency 저장이 테이블마다 row 2개로 남는다 | design D5 — fixture가 옛 key면 batch 테스트가 결함을 숨긴다 | `추론` | T1 | `기존` `io.premiumspread.repository.TickerAggregationRepositoryTest`(케이스 추가) | `./gradlew :apps:batch:integrationTest --tests 'io.premiumspread.repository.TickerAggregationRepositoryTest' --offline --no-daemon` | exit 0 |

**기준 개수**: 4개

**티어 강등 사유**: 없음

## 회귀 방어선

| # | 지켜야 할 동작 | 검증 명령 |
|---|---|---|
| R1 | 전체 unit·architecture·integration 통과 | `./gradlew test architectureTest :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest :apps:api:integrationTest :apps:batch:integrationTest :infrastructure:api:integrationTest --parallel --continue --offline --no-daemon` |
| R2 | V35가 버전 유일성·파괴 SQL 금지 검사를 통과 | `./gradlew :infrastructure:common:verifyMigrations --offline --no-daemon` |

## 증거 로그

> 구현 중 append only. 지우거나 고쳐 쓰지 말 것.

### RED — 2026-12-18 (테스트만 추가, 구현 전. reader는 컴파일용으로 `currency: String? = null` 무시 인자만 둔 상태)

```
$ ./gradlew :infrastructure:common:integrationTest --tests '*V35TickerAggregateCurrencyKeyMigrationIntegrationTest' --tests '*TickerAggregationRepositoryIntegrationTest' --tests '*TickerAggregationQueryRepositoryIntegrationTest' :apps:api:test --tests '*JpaTickerRepositoryAdapterTest' :apps:batch:integrationTest --tests 'io.premiumspread.repository.TickerAggregationRepositoryTest' --continue --no-daemon
(--offline은 build-logic이 spring-boot-gradle-plugin 3.5.16 캐시 부재로 실패해 빼고 실행)

AC1 V35…빈 DB: Expecting actual ["exchange,symbol,minute_at"] to contain exactly ["exchange,symbol,currency,minute_at"]
AC1 V35…V34→최신: SQLIntegrityConstraintViolationException: Duplicate entry 'BINANCE-BTC-2026-12-18 03:00:00' for key 'ticker_minute.uk_exchange_symbol_minute' (USDT INSERT)
AC2 분·시·일 3건: Expecting actual ["USDT:200.00"] to contain exactly ["USD:100.00", "USDT:200.00"]
AC3a 최신 row: expected "USD" but was "USDT" / 없음: expected null but was TickerAggregationSnapshot(currency=USDT …)
AC3b JpaTickerRepositoryAdapterTest 6건: MockKException no answer found for findLatestMinute(bithumb, btc, null) 등 — 어댑터가 currency를 넘기지 않음
AC4 batch fixture: Expecting actual ["USDT:89300.00"] to contain exactly ["USD:89277.00", "USDT:89300.00"]
결과: api 7 중 6 실패, common 7 중 7 실패, batch 13 중 1 실패 — BUILD FAILED
```

### GREEN — 2026-12-18 (V35 + writer/reader/adapter + batch fixture 구현 후)

```
$ (RED와 같은 명령) + :infrastructure:common:verifyMigrations
api JpaTickerRepositoryAdapterTest 7/7 PASS · batch TickerAggregationRepositoryTest 13/13 PASS · verifyMigrations PASS
common 7건은 Testcontainers "Could not connect to Ryuk at localhost:59912"(SharedMySqlContainer 초기화, 동시 세션 Docker 경합)로 테스트 본문 진입 전 실패 → common만 재실행:

$ ./gradlew :infrastructure:common:integrationTest --tests '*V35TickerAggregateCurrencyKeyMigrationIntegrationTest' --tests '*TickerAggregationRepositoryIntegrationTest' --tests '*TickerAggregationQueryRepositoryIntegrationTest' --no-daemon
V35TickerAggregateCurrencyKeyMigrationIntegrationTest 2/2 · TickerAggregationRepositoryIntegrationTest 3/3 · TickerAggregationQueryRepositoryIntegrationTest 2/2 — BUILD SUCCESSFUL (exit 0)

$ ./gradlew :infrastructure:common:test :infrastructure:batch:test :infrastructure:api:test :apps:api:test :apps:batch:test --continue --no-daemon
BUILD SUCCESSFUL (exit 0)
```

### 리뷰 반영 후 — 2026-12-18

```
codex 표준 리뷰(--scope branch --base dev): 지적 0건
Claude 새 컨텍스트 리뷰: Critical 0 · Major 0 · Minor 4 → 수정 2(런북 문구 범위, V35 부분 적용 복구 주석) · 커밋 1(문서) · 보류 1(USDT 문자열 테스트 — DB key 계약 테스트로 유효)
V35 주석 수정 후: ./gradlew :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest --tests '*V35TickerAggregateCurrencyKeyMigrationIntegrationTest' --no-daemon → BUILD SUCCESSFUL (exit 0)
```

### R1 전체 스위트 — 2026-12-18 @ efff3c75 (이후 커밋 a51c89db 는 docs/work 문서만 추가)

```
$ ./gradlew test architectureTest :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest :apps:api:integrationTest :apps:batch:integrationTest :infrastructure:api:integrationTest --parallel --continue --no-daemon
BUILD SUCCESSFUL in 2m 27s · 79 actionable tasks: 50 executed, 29 up-to-date (test·integrationTest·architectureTest·verifyMigrations task 는 전부 executed)
test-results XML 합계: tests 2707 · failures+errors 0 · skipped 0
```

※ 계약서 명령의 `--offline` 은 이 worktree 에서 build-logic 이 spring-boot-gradle-plugin 3.5.16 캐시 부재로 실패해 빼고 실행했다. 대상 task·테스트는 같다.

## 변경 요청

| 대상 | 변경 전 | 변경 후 | 사유 | 승인 |
|---|---|---|---|---|

## 최종 판정

```
DoD VERDICT: issue-239-ticker-aggregate-currency-key @ a51c89db
  수용기준 표:     4개  (T1 4 · T2 0 · T3 0 · T4 0)
  T1/T2 자동:      4개 중 4개 PASS
  T3 기록 제출:    0개 중 0건
  T4 사람 확인:    0개 중 0건 완료, 0건 대기
  변경 요청:       0건
  => VERIFIED
```
