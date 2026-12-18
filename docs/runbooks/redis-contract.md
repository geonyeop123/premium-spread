# Redis key, TTL, payload 계약

## 소유권과 공통 원칙

- key/TTL 함수의 코드 SSOT는 `modules/redis`의 `RedisKeyGenerator`, `RedisTtl`, time-unit enum이다.
- business Hash payload version은 `infrastructure:common`의 `schema_version=2`다.
- key segment는 lowercase canonical form을 사용한다.
- score는 epoch milliseconds다. 시간 범위는 `[from,to)`다.
- payload identity가 요청 key와 다르거나 필수 필드가 없거나 숫자/시각 파싱에 실패하면 `corrupt`다.
- corrupt time-series row가 하나라도 있으면 부분 결과를 반환하지 않는다.
- Redis 장애는 bounded `cache.read.total{cache,outcome=error}`를 남기고 가능한 조회만 DB로 fallback한다.
- 한 번의 읽기는 `cache.read.total`에 outcome 하나만 남긴다(`hit`·`legacy_hit`·`corrupt`·`miss`·`error` 중 하나).
  v2 key miss 뒤 legacy key를 읽으면 legacy에서 찾았을 때 `legacy_hit`(파싱 실패면 `corrupt`)만, legacy도 없거나
  legacy를 읽지 않는 pair면 `miss`만 남긴다.
- 시계열 ZSet 쓰기(같은 score 제거 → `ZADD` → `PEXPIRE` → retention 이전 member 제거)는 Lua 스크립트 하나로
  원자적으로 실행한다. 같은 key·score에 동시에 써도 그 score에는 마지막 member 하나만 남는다.

## Latest Hash

| Key | TTL | Payload |
|---|---:|---|
| `ticker:{exchange}:{symbol}` | 5초 | `schema_version`, `exchange`, `symbol`, `currency`, `price`, `volume`, `timestamp` |
| `fx:{base}:{quote}` | 40분 | `schema_version`, `base`, `quote`, `rate`, `timestamp`, `source` |
| `premium:{korea}:{foreign}:{symbol}` | 15초 | 아래 premium v2 payload |

premium current 키 TTL(15초)은 현재값 신선도(`MarketEvidence.CURRENT_MAX_AGE`, 10초, `observed_at` 기준)보다 5초 이상 길어야 한다 — `PremiumCacheTtlContractTest` 가 강제한다.

`fx:{base}:{quote}` TTL 은 FX 수집 허용 공백(`FxIngestionFreshness.MAX_INGESTION_GAP`, 30분) + 5분 이상이어야 한다 — `FxCacheTtlContractTest` 가 강제한다.

`timestamp`, `observed_at`, `fx_observed_at`은 epoch milliseconds다. ticker의 빈 `volume`은 `null`로
복원한다. FX/ticker reader는 cutover 호환을 위해 unversioned payload를 읽지만 새 writer는 항상 version 2를 쓴다.

Premium v2 필수 payload:

```text
schema_version=2
symbol, rate
korea_price, foreign_price, foreign_price_krw
fx_rate, observed_at
korea_exchange, foreign_exchange
fx_source, fx_observed_at
```

Premium v2는 모든 pair/FX metadata가 있어야 한다. 일부만 있는 payload나 요청 MarketPair와 다른 payload는
miss/corrupt로 처리하고 현재 시각이나 기본 pair를 합성하지 않는다.

## Time-series ZSet

| Key | TTL | Member | Score |
|---|---:|---|---|
| `ticker:seconds:{exchange}:{symbol}:{quote}` | 5분 | `{epochMs}:{price}` | sampled epoch ms |
| `ticker:minutes:{exchange}:{symbol}:{quote}` | 25시간 | `high:low:open:close:avg:count` | bucket epoch ms |
| `ticker:hours:{exchange}:{symbol}:{quote}` | 31일 | `high:low:open:close:avg:count` | bucket epoch ms |
| `premium:{korea}:{foreign}:{symbol}:seconds` | 5분 | `{epochMs}:rate:koreaPrice:foreignPrice:fxRate` | observed epoch ms |
| `premium:{korea}:{foreign}:{symbol}:minutes` | 25시간 | `high:low:open:close:avg:count:fxRate` | bucket epoch ms |
| `premium:{korea}:{foreign}:{symbol}:hours` | 31일 | 같은 형식 | bucket epoch ms |
| `premium:{korea}:{foreign}:{symbol}:days` | 366일 | 같은 형식 | bucket epoch ms |

Ticker 시계열 key의 `{quote}`는 시세 통화 코드 소문자다(예: `ticker:minutes:bithumb:btc:krw`,
`ticker:minutes:binance:btc:usd`). 같은 거래소·심볼이라도 quote가 다르면 key가 갈려 집계가 섞이지 않는다.
ticker seconds member의 첫 segment는 score와 같은 epoch ms여야 하고, 아니면 `corrupt`다.

Ticker day 집계는 DB에만 저장한다. flat price가 반복돼도 ticker seconds member에 epoch ms가 포함되므로
ZSet member collision로 관측값이 사라지지 않는다. Premium aggregation의 nullable `fxRate`는 마지막 빈 segment로
표현할 수 있으며 reader는 `null`로 복원한다.

### Premium seconds member (#214)

Premium seconds member도 첫 segment에 관측 epoch ms를 둔다. 같은 김프 값이 다른 초에 다시 관측돼도 member가
겹치지 않아 분봉 open·count·avg가 모든 초를 센다. 같은 관측 시각(score)에 두 번 쓰면 writer가 그 score의 기존
member를 지우고 새로 넣으므로 마지막 값 하나만 남는다.

- reader는 5 segment `{epochMs}:rate:koreaPrice:foreignPrice:fxRate`만 읽는다. epoch는 그 member의 score와
  같아야 한다.
- epoch가 정수가 아니거나 score와 다르거나, 숫자가 아닌 segment가 있거나, segment 수가 5가 아니거나,
  score가 없으면 corrupt다. 범위 전체를 버리고 `corrupt`를 기록한다.

Premium history ZSet은 #214에서 제거했다. 운영에서 읽는 곳이 없었고, API 이력 조회는 DB를 읽는다. 배포 전에
쓰인 key는 TTL(1시간)이 지나면 사라진다.

## Summary Hash

```text
premium:{korea}:{foreign}:{symbol}:summary:{interval}
```

Payload는 `high`, `low`, `current`, `current_ts`, `updated_at`이다.

| interval | TTL |
|---|---:|
| `1m` | 10초 |
| `10m` | 30초 |
| `1h` | 1분 |
| `1d` | 5분 |

## Premium legacy cutover

Legacy symbol-only key는 다음 형태다.

```text
premium:{symbol}
premium:minutes:{symbol}
premium:hours:{symbol}
premium:days:{symbol}
summary:{interval}:{symbol}
```

- writer는 legacy key를 갱신하지 않는다.
- `MarketPair.default(symbol)`인 BITHUMB/BINANCE 요청만 v2 miss 뒤 legacy를 읽는다.
- non-default pair는 legacy를 절대 읽지 않는다.
- legacy hit은 남은 TTL이 없거나 5초보다 길 때만 최대 5초로 줄인다. 조회로 TTL을 연장하지 않는다.
- partial metadata, 잘못된 version/숫자/시각은 legacy라도 corrupt로 폐기한다.
- `cache.read.total`의 `legacy_hit`을 cutover 관찰에 사용하고 0이 유지된 뒤 외부 consumer 의존을 제거한다.

## Ticker 시계열 key 이행 (#221)

#221에서 ticker 시계열 key에 `{quote}`를 붙였다. 옛 key `ticker:{seconds|minutes|hours}:{exchange}:{symbol}`는
새 코드가 읽지도 쓰지도 않는다. 수동 이행(RENAME·dual-read)은 하지 않고, 옛 key는 TTL로 사라진다.

| 옛 key | 마지막 쓰기 뒤 사라지는 시점 |
|---|---|
| `ticker:seconds:{exchange}:{symbol}` | 5분 |
| `ticker:minutes:{exchange}:{symbol}` | 25시간 |
| `ticker:hours:{exchange}:{symbol}` | 31일 |

배포 순간 새 key는 비어 있다. 그래서 거래소·심볼마다 아래 DB row가 한 번씩 부분 집계로 만들어진다.

- 배포 시각이 속한 분의 `ticker_minute` row: 배포 뒤 초 데이터만으로 집계한다.
- 배포 시각이 속한 시간의 `ticker_hour` row: 배포 뒤 minute 집계만으로 집계한다.
- 배포 시각이 속한 날의 `ticker_day` row: 배포 뒤 hour 집계만으로 집계한다.

운영에서 이 테이블을 읽는 곳은 API ticker cache miss fallback(최신 `ticker_minute` row의 `close`)뿐이다.
부분 minute의 `close`도 그 분의 마지막 초 가격이라 값이 맞다. high·low·open·avg·count가 틀린 row는 읽는 곳이
없고, 초 데이터는 5분 TTL이라 사후 재집계도 할 수 없으므로 복구 절차를 두지 않는다.

배포는 옛 batch를 내린 뒤 새 batch를 띄운다(단일 인스턴스, 롤링 없음). 옛 writer와 새 writer가 동시에 다른
key를 쓰는 구간은 없다. 롤백은 옛 batch를 다시 띄우는 것이다. 옛 key는 TTL 안이면 남아 있고 배포 이후 구간만
비어 있어, 롤백 시점의 minute·hour·day에 같은 부분 집계 row가 한 번 더 생긴다. 새 key는 TTL로 사라진다.

`ticker_minute`·`ticker_hour`·`ticker_day`의 unique key는 `(exchange, symbol, currency, {unit}_at)`다(V35, #239).
같은 거래소·심볼에서 currency 코드가 다른 quote는 DB row가 분리되고, upsert는 중복 시 `currency`를 갱신하지 않는다.
USDT quote는 USD로 바뀌어 저장되므로(`MarketData`) USD quote와 분리되지 않는다.
cache miss fallback은 거래소 region(KOREA는 KRW, 그 외 USD)으로 currency를 정해 그 currency의 최신 `ticker_minute` row만
읽고, 알 수 없는 거래소는 집계 조회 전에 miss로 처리한다.

## Auth와 Job operational key

| Key | 값/TTL |
|---|---|
| `auth:refresh:{memberId}` | refresh hash/jti/family/generation/expiry; Refresh Token 남은 TTL |
| configured `batch.jobs.*.lock-key` | owner token lock; job별 typed lease와 renew |
| `batch:last_run:{job}` | 마지막 성공 epoch ms; 5분 |

Refresh Token 원문은 Redis에 저장하지 않는다. `auth:refresh` key는 Lua replace/rotate/revoke만으로 상태를
바꾸고 Redis `TIME`을 concurrent grace 판정에 사용한다.

## 변경 절차

1. `modules:redis` key/TTL 함수와 adapter reader/writer를 함께 변경한다.
2. 기존 key consumer가 있으면 versioned write와 bounded dual-read 기간을 명시한다.
3. 정상/legacy/corrupt/TTL/range/Redis outage 통합 테스트를 추가한다.
4. 이 문서와 cache metric/dashboard를 같은 commit에서 갱신한다.
5. 배포 뒤 `legacy_hit`, `corrupt`, `error` 증가를 확인하고 cutover 종료 전 rollback 호환성을 검증한다.
