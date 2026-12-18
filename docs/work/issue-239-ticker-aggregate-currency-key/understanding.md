# 개발자 이해문서 — fix: ticker 분·시·일 집계 unique key에 currency를 포함한다

- PR: (생성 전) · Closes #239
- 브랜치: fix/issue-239-ticker-aggregate-currency-key ← dev
- 작성: 2026-12-18 · 문맥: warm

## 1. TL;DR
- `ticker_minute`·`ticker_hour`·`ticker_day`의 unique key에 `currency`를 넣었다(V35).
- 집계 upsert는 중복 시 `currency`를 더 이상 덮어쓰지 않는다.
- 캐시 miss 조회는 거래소 지역에 맞는 currency(KRW 또는 USD)의 row만 읽는다.

## 2. 왜
- V6에서 만든 unique key는 `(exchange, symbol, {unit}_at)`였다. V9가 `currency` 열을 추가했지만 key에는 넣지 않았다.
- 그래서 같은 거래소·심볼·시각에 currency가 다른 집계가 들어오면 `ON DUPLICATE KEY UPDATE`가 기존 row를 고른다. 거기에 `currency = VALUES(currency)`까지 있어 다른 통화 row를 통째로 덮어썼다.
- 조회(`TickerAggregationQueryRepository.findLatestMinute`)도 currency를 조건에 넣지 않아, 요청과 다른 통화의 row를 돌려줄 수 있었다.
- 아키텍처 규칙("요청 pair와 row pair가 다르면 miss로 처리하고 다른 pair 데이터로 보정하지 않는다")과 어긋난다.
- 제약: Flyway는 append-only라 V6·V9는 고치지 않는다. batch 통합 테스트는 Flyway가 아니라 `batch-schema.sql` fixture를 쓰므로 그 파일도 맞춰야 한다.

## 3. 무엇을 바꿨나

| 파일 | 변경 |
|---|---|
| `infrastructure/common/.../db/migration/V35__add_currency_to_ticker_aggregation_unique_keys.sql` | 테이블마다 ALTER 하나에서 새 key `uk_ticker_{unit}_exchange_symbol_currency_{unit}`를 ADD하고 옛 key를 DROP |
| `.../jdbc/ticker/TickerAggregationRepository.kt` | 세 upsert에서 `currency = VALUES(currency)` 제거 |
| `.../jdbc/ticker/TickerAggregationQueryRepository.kt` | `findLatestMinute(exchange, symbol, currency)`. currency 필수, `AND currency = ?` |
| `.../jpa/ticker/JpaTickerRepositoryAdapter.kt` | 캐시 miss 뒤 거래소 enum과 currency를 먼저 정하고, 집계·ticker 조회에 같은 currency를 씀. 알 수 없는 거래소는 집계 조회 전에 null |
| `apps/batch/src/integrationTest/resources/batch-schema.sql` | fixture unique key를 V35와 맞춤 |
| 테스트 | V35 migration(빈 DB, V34→최신), writer, reader 통합 테스트 신규. adapter unit 테스트와 batch repository 테스트 보강 |
| 문서 | `docs/runbooks/redis-contract.md`의 "currency 없음" 서술 교체, `.ai/PROJECT_STATUS.md`에 V35 행 추가 |

## 4. 설계

```mermaid
flowchart TD
  A[findLatestSnapshotByExchangeAndSymbol] --> B{Redis 캐시 hit?}
  B -- yes --> R1[캐시 스냅샷 반환]
  B -- no --> C{Exchange enum 해석}
  C -- 실패 --> N[null 반환, 집계 조회 안 함]
  C -- 성공 --> D[currency = KOREA ? KRW : USD]
  D --> E[ticker_minute 에서 exchange+symbol+currency 최신 row]
  E -- 있음 --> R2[집계 스냅샷 반환]
  E -- 없음 --> F[ticker 테이블에서 같은 currency 최신 row]
  F --> R3[스냅샷 또는 null]
```

## 5. 주요 결정과 버린 대안
- **D1. key 교체를 ADD+DROP 한 ALTER로 처리한다.** DROP을 먼저 하면 그 사이 중복 INSERT가 들어갈 틈이 생긴다. 기존 row는 옛 key에서 유일했고 새 key는 그 상위 집합이라, 적용이 실패할 데이터 조합은 없다. 데이터 변환은 하지 않는다.
- **D2. V9의 `idx_ticker_{unit}_lookup (exchange, symbol, currency, {unit}_at DESC)`는 남긴다.** 새 unique key와 겹치지만 정렬 방향이 다르다. 정리는 사용자 승인으로 보류했다.
- **D3. writer는 currency를 갱신하지 않는다.** currency가 key가 됐으니 갱신할 이유가 없고, 남겨 두면 V35 이전 스키마에서 덮어쓰기가 다시 생긴다.
- **D4. reader는 region 규칙으로 currency를 고른다.** 기존 ticker 테이블 fallback에 있던 규칙(KOREA→KRW, 그 외 USD)을 그대로 앞당겨 두 단계가 같은 currency를 쓴다. 모르는 거래소를 집계 조회 전에 null로 돌리는 것은 관찰 가능한 차이가 없다. writer는 `Exchange` enum 이름만 저장하므로 그런 row가 생길 수 없다. Redis 최신 ticker key(`ticker:{exchange}:{symbol}`)의 currency 부재는 Redis 계약 변경이라 범위 밖으로 뒀다.
- **D6. USDT→USD 매핑(`MarketData.kt`)은 바꾸지 않는다.** 그래서 Binance에서 USDT와 USD quote를 함께 수집해도 둘 다 "USD"로 저장되어 분리되지 않는다. 이 PR은 currency 코드가 다른 row의 공존만 보장한다.

## 6. 동작 확인 방법
```bash
./gradlew :infrastructure:common:integrationTest --tests '*V35TickerAggregateCurrencyKeyMigrationIntegrationTest' --tests '*TickerAggregationRepositoryIntegrationTest' --tests '*TickerAggregationQueryRepositoryIntegrationTest'
./gradlew :apps:api:test --tests '*JpaTickerRepositoryAdapterTest'
./gradlew :apps:batch:integrationTest --tests 'io.premiumspread.repository.TickerAggregationRepositoryTest'
./gradlew :infrastructure:common:verifyMigrations
```
- V35 테스트는 V34까지 migrate한 DB에 row를 넣고 최신까지 올린다. 기존 row 보존, 같은 시각 USDT row INSERT 성공, 같은 USD row INSERT 시 unique 위반을 단언한다.
- 이 PR의 currency 분리 테스트는 `"USDT"` 문자열로 DB key 계약을 검증한다. 현재 운영 writer는 USDT를 USD로 바꿔 저장하므로 운영 경로를 재현한 테스트는 아니다.
- 구현 전 RED와 구현 후 GREEN 로그는 `dod.md` 증거 로그에 있다.

## 7. 후속·리스크·함정
- **배포 순서:** API(Flyway)를 먼저 띄운다. 옛 batch가 V35 스키마에 써도 `currency = VALUES(currency)`가 같은 값을 다시 쓸 뿐이라 안전하다.
- **V35 부분 적용:** MySQL DDL은 문장 단위로 커밋된다. 중간 테이블에서 실패하면 앞 테이블만 바뀐다. 복구 절차는 V35 SQL 주석에 있다. 바뀐 테이블을 옛 key로 되돌리고 `flyway repair` 후 재실행한다.
- **범위 밖 관찰:** Binance 최신 ticker 캐시 hash에는 `currency = "USDT"`가 들어간다(`BinanceWebSocketClient`). 그래서 같은 조회가 캐시 hit이면 `"USDT"`, miss이면 `"USD"`를 돌려준다. #239 이전부터 있던 동작이고 Redis key·payload 계약을 바꿔야 하므로 별도 이슈로 다룬다.
- **보류:** V9 lookup 인덱스 정리(D2).
- **병렬 작업:** #195가 V36을 쓴다. 이 PR(V35)이 먼저 머지되는 순서다.
