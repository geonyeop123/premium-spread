-- 계좌 최신 상태에 보유 현금·빗썸 USDT 가격(#160, kimp-box-alarm D18). 모두 NULL 허용, 기존 행 변환 없음(다음 회차에 채워짐).
ALTER TABLE account_pnl_latest
    ADD COLUMN bithumb_krw_balance    DECIMAL(24,8) NULL,
    ADD COLUMN binance_available_usdt DECIMAL(30,8) NULL,
    ADD COLUMN bithumb_usdt_price_krw DECIMAL(20,8) NULL;
