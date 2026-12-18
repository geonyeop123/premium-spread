-- V35: ticker 분·시·일 집계 unique key에 currency 포함 (#239)
--
-- V6 unique key (exchange, symbol, {unit}_at) 에는 V9 에서 추가한 currency 가 빠져 있어, 같은 거래소·심볼·시각에
-- 통화가 둘이면 한 row 로 덮인다. 기존 row 는 옛 key 에서 유일하므로 그 상위 집합인 새 key 에서도 유일하다 —
-- 데이터 변환이 없고 적용이 실패할 row 조합이 없다. ADD 와 DROP 을 한 ALTER 에 넣어 unique 보장이 빠지는 구간을 두지 않는다.

ALTER TABLE ticker_minute
    ADD UNIQUE KEY uk_ticker_minute_exchange_symbol_currency_minute (exchange, symbol, currency, minute_at),
    DROP INDEX uk_exchange_symbol_minute;

ALTER TABLE ticker_hour
    ADD UNIQUE KEY uk_ticker_hour_exchange_symbol_currency_hour (exchange, symbol, currency, hour_at),
    DROP INDEX uk_exchange_symbol_hour;

ALTER TABLE ticker_day
    ADD UNIQUE KEY uk_ticker_day_exchange_symbol_currency_day (exchange, symbol, currency, day_at),
    DROP INDEX uk_exchange_symbol_day;
