# #239 plan

위임 없음 — 태스크 3개, 메인 세션이 순서대로 구현한다.

## T1 V35 migration (AC1)

- 만들 파일: `infrastructure/common/src/main/resources/db/migration/V35__add_currency_to_ticker_aggregation_unique_keys.sql`
- 테이블마다 한 문장: `ALTER TABLE ticker_{unit} ADD UNIQUE KEY uk_ticker_{unit}_exchange_symbol_currency_{unit} (exchange, symbol, currency, {unit}_at), DROP INDEX uk_exchange_symbol_{unit};`
- 테스트: `io.premiumspread.infrastructure.common.migration.V35TickerAggregateCurrencyKeyMigrationIntegrationTest`
  - `빈 DB 최신 적용` — 세 테이블 unique 인덱스(PRIMARY 제외)가 하나이고 열 순서가 `exchange,symbol,currency,{unit}_at`, 옛 이름 없음
  - `V34 → 최신` — V34에서 세 테이블에 row 하나씩 넣고 migrate, 값 그대로, 다른 currency INSERT 성공, 같은 currency INSERT는 `SQLIntegrityConstraintViolationException`
- 검증: `./gradlew :infrastructure:common:integrationTest --tests '*V35TickerAggregateCurrencyKeyMigrationIntegrationTest' --offline --no-daemon`, `:infrastructure:common:verifyMigrations`

## T2 writer·reader (AC2, AC3)

- 바꿀 파일: `TickerAggregationRepository.kt`(upsert에서 `currency = VALUES(currency)` 삭제), `TickerAggregationQueryRepository.kt`(`findLatestMinute(exchange: String, symbol: String, currency: String)`), `JpaTickerRepositoryAdapter.kt`(거래소 enum·currency 결정을 2단계 앞으로)
- 테스트:
  - `io.premiumspread.infrastructure.common.persistence.jdbc.ticker.TickerAggregationRepositoryIntegrationTest` — `LatestSchemaFixture` 위에서 USD·USDT 분·시·일 저장 → 테이블마다 2 row, USD 재저장 → USD만 갱신
  - `io.premiumspread.infrastructure.common.persistence.jdbc.ticker.TickerAggregationQueryRepositoryIntegrationTest` — 다른 currency의 더 최근 row를 무시, 요청 currency row 없으면 null
  - `JpaTickerRepositoryAdapterTest` 갱신 — bithumb→KRW, binance→USD 인자, unknown은 집계 조회 0회
- 검증: 위 클래스 필터 명령 + `./gradlew :infrastructure:common:test :apps:api:test --offline --no-daemon`

## T3 batch fixture (AC4)

- 바꿀 파일: `apps/batch/src/integrationTest/resources/batch-schema.sql`, `apps/batch/src/integrationTest/kotlin/io/premiumspread/repository/TickerAggregationRepositoryTest.kt`(다른 currency 케이스), `AggregationRowQueries`(ticker 행 수 세기 필요 시)
- 검증: `./gradlew :apps:batch:integrationTest --tests 'io.premiumspread.repository.TickerAggregationRepositoryTest' --offline --no-daemon`
