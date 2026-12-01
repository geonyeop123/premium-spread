-- #158: 청산 근접 단계에 95(예약 손절 지점)를 허용한다. V27 의 CHECK 를 같은 이름으로 넓히기만 한다(기존 행 변환 없음).
-- 한 ALTER 문이라 DROP 과 ADD 사이에 제약 없는 상태가 남지 않는다.
ALTER TABLE account_pnl_monitor_state
    DROP CHECK ck_account_pnl_monitor_state_liquidation,
    ADD CONSTRAINT ck_account_pnl_monitor_state_liquidation CHECK (
        (liquidation_side IS NULL AND liquidation_entry_price IS NULL AND liquidation_level IS NULL)
        OR (liquidation_side IS NOT NULL AND liquidation_entry_price IS NOT NULL AND liquidation_level IS NOT NULL
            AND liquidation_side IN ('SHORT', 'LONG') AND liquidation_level IN (0, 50, 60, 70, 80, 90, 95))
    );
