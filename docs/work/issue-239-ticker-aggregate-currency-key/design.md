# #239 ticker 분·시·일 집계 unique key에 currency 포함 — design

source: https://github.com/geonyeop123/premium-spread/issues/239
트랙: **M** — 근거: append-only migration 1개(기존 데이터 변환 없음) + writer·reader 1모듈(`infrastructure:common`) 수정, batch 테스트 fixture 동기화. 동시성·금액·외부 계약 변경 없음.

## 현재 상태 (근거)

| 위치 | 상태 |
|---|---|
| `V6__create_ticker_and_exchange_rate_tables.sql` | `ticker_minute`·`ticker_hour`·`ticker_day` unique key가 `(exchange, symbol, minute_at\|hour_at\|day_at)` |
| `V9__add_indexes_and_currency_column.sql` | `currency VARCHAR(10) NOT NULL` 추가, 조회 인덱스 `idx_ticker_{unit}_lookup (exchange, symbol, currency, {unit}_at DESC)` 추가. unique key는 그대로 |
| `TickerAggregationRepository.saveMinute/Hour/Day` | `INSERT … ON DUPLICATE KEY UPDATE …, currency = VALUES(currency)` — 같은 거래소·심볼·시각에 다른 통화가 오면 앞 통화 row를 덮어쓰고 currency까지 바꾼다 |
| `TickerAggregationQueryRepository.findLatestMinute(exchange, symbol)` | currency 조건 없이 최신 row 1개. 유일 호출처는 `JpaTickerRepositoryAdapter.findLatestSnapshotByExchangeAndSymbol` 2단계(캐시 miss 뒤) |
| `JpaTickerRepositoryAdapter` 3단계(ticker 테이블) | 이미 `region == KOREA ? KRW : USD`로 currency를 정해 조회한다 |
| `apps/batch/src/integrationTest/resources/batch-schema.sql` | batch 통합 테스트는 Flyway 대신 이 fixture로 스키마를 만든다. 같은 옛 unique key |

## 결정

- **D1 migration (V35).** 테이블마다 `ALTER TABLE … ADD UNIQUE KEY uk_ticker_{unit}_exchange_symbol_currency_{unit} (exchange, symbol, currency, {unit}_at), DROP INDEX uk_exchange_symbol_{unit}` 한 문장. 기존 row는 옛 key `(exchange, symbol, t)`에서 유일하므로 그 상위 집합인 새 key에서도 유일하다 — 데이터 변환·삭제가 없고 적용이 실패할 수 있는 row 조합이 없다. ADD와 DROP을 한 ALTER에 넣어 중간에 unique 보장이 빠지는 구간이 없다.
- **D2 V9 조회 인덱스는 그대로 둔다.** `idx_ticker_{unit}_lookup`은 새 unique key와 열 구성이 같아(정렬 방향만 DESC) 중복이지만, 지우는 것은 identity 결함과 별개의 정리다. 보류로 기록한다.
- **D3 writer.** 세 upsert의 `ON DUPLICATE KEY UPDATE`에서 `currency = VALUES(currency)`를 지운다. currency는 이제 identity라 갱신 대상이 아니다. 시그니처는 그대로(`TickerAggregation.currency`를 이미 받는다).
- **D4 reader.** `TickerAggregationQueryRepository.findLatestMinute(exchange, symbol, currency)`로 바꾸고 `WHERE … AND currency = ?`를 더한다. `JpaTickerRepositoryAdapter`는 거래소 enum 해석과 currency 결정(`KOREA → KRW`, 그 밖 → `USD`, 3단계와 같은 규칙)을 2단계 앞으로 올려 두 단계가 같은 currency를 쓴다. 모르는 거래소면 2단계도 타지 않고 null — writer는 `Exchange` enum 이름만 쓰므로 그런 row가 생길 수 없어 관찰 가능한 동작 차이는 없다.
- **D5 batch fixture.** `batch-schema.sql`의 세 테이블 unique key를 V35와 같게 바꾼다. batch 통합 테스트가 fixture로 도는 동안 writer 결함을 다시 숨기지 않게 한다.
- **D6 USD/USDT.** `MarketData.kt:41`이 `USDT → USD`로 접어 지금은 거래소·심볼당 통화가 하나다. 이번 변경은 그 접기를 바꾸지 않는다. 나중에 USDT를 분리하면 새 key가 두 row를 그대로 받는다.

## 범위 밖

- Redis 최신 ticker key `ticker:{exchange}:{symbol}`(`TickerCacheReader.get`)의 currency 부재 — Redis 계약 변경이라 runbook 동시 변경이 필요하다. 이슈는 DB 집계 테이블만 다룬다.
- premium_* 집계·백필(#195 소유), V1~V34 수정, `idx_ticker_*_lookup` 정리(D2).
