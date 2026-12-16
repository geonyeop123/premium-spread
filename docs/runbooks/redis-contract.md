# Redis key, TTL, payload 계약

## 소유권과 공통 원칙

- key/TTL 함수의 코드 SSOT는 `modules/redis`의 `RedisKeyGenerator`, `RedisTtl`, time-unit enum이다.
- business Hash payload version은 `infrastructure:common`의 `schema_version=2`다.
- key segment는 lowercase canonical form을 사용한다.
- score는 epoch milliseconds다. 시간 범위는 `[from,to)`다.
- payload identity가 요청 key와 다르거나 필수 필드가 없거나 숫자/시각 파싱에 실패하면 `corrupt`다.
- corrupt time-series row가 하나라도 있으면 부분 결과를 반환하지 않는다.
- Redis 장애는 bounded `cache.read.total{cache,outcome=error}`를 남기고 가능한 조회만 DB로 fallback한다.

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
| `ticker:seconds:{exchange}:{symbol}` | 5분 | `{epochMs}:{price}` | sampled epoch ms |
| `ticker:minutes:{exchange}:{symbol}` | 25시간 | `high:low:open:close:avg:count` | bucket epoch ms |
| `ticker:hours:{exchange}:{symbol}` | 31일 | `high:low:open:close:avg:count` | bucket epoch ms |
| `premium:{korea}:{foreign}:{symbol}:seconds` | 5분 | `{epochMs}:rate:koreaPrice:foreignPrice:fxRate` | observed epoch ms |
| `premium:{korea}:{foreign}:{symbol}:minutes` | 25시간 | `high:low:open:close:avg:count:fxRate` | bucket epoch ms |
| `premium:{korea}:{foreign}:{symbol}:hours` | 31일 | 같은 형식 | bucket epoch ms |
| `premium:{korea}:{foreign}:{symbol}:days` | 366일 | 같은 형식 | bucket epoch ms |

Ticker day 집계는 DB에만 저장한다. flat price가 반복돼도 ticker seconds member에 epoch ms가 포함되므로
ZSet member collision로 관측값이 사라지지 않는다. Premium aggregation의 nullable `fxRate`는 마지막 빈 segment로
표현할 수 있으며 reader는 `null`로 복원한다.

### Premium seconds member (#214)

Premium seconds member도 첫 segment에 관측 epoch ms를 둔다. 같은 김프 값이 다른 초에 다시 관측돼도 member가
겹치지 않아 분봉 open·count·avg가 모든 초를 센다. 같은 관측 시각(score)에 두 번 쓰면 writer가 그 score의 기존
member를 지우고 새로 넣으므로 마지막 값 하나만 남는다.

- reader는 5 segment(새 형식)와 4 segment(옛 형식 `rate:koreaPrice:foreignPrice:fxRate`)를 모두 읽는다.
  새 형식의 epoch는 그 member의 score와 같아야 한다.
- epoch가 정수가 아니거나 score와 다르거나, 숫자가 아닌 segment가 있거나, segment 수가 4·5가 아니거나,
  score가 없으면 corrupt다. 범위 전체를 버리고 `corrupt`를 기록한다.
- 옛 4 segment 분기는 #214 배포 뒤 `SECONDS_DATA`(5분)가 지나면 key 안에 옛 member가 남지 않으므로 그 뒤
  배포에서 지워도 된다.
- 롤백: #214 이전 batch는 5 segment member를 corrupt로 보고 그 key의 seconds 범위 전체를 버린다. 새 batch를 내린
  뒤 `DEL premium:bithumb:binance:btc:seconds`(운영 pair마다 실제 key)로 새 형식 member를 지우고 옛 batch 를 기동한다.
  그 사이 비는 분봉은 premium 백필(#195)로 채운다.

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
premium:seconds:{symbol}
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
