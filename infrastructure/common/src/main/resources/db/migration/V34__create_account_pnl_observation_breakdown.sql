-- HOLDING 관측 한 건의 손익 분해 (#198). account_pnl_observation 의 HOLDING 행 하나에 0~1행이 같은 키로 붙는다(FLAT 은 0행).
-- 값은 batch 가 순손익 계산에 쓴 입력 그대로다 — 수수료율이 batch 설정에만 있어 api 가 다시 계산하지 않는다.
-- 행 없음 = 기록 전(V34 이전 관측), 행 안의 NULL = 미확보(진입 수수료·펀딩, 계산은 0). 0 과 NULL 을 구분한다.
-- 표시·집계용이라 V28 처럼 DECIMAL 이다(다음 회차 비교 입력이 아니다). 열 scale 밑은 반올림된다.
CREATE TABLE account_pnl_observation_breakdown (
    episode_id             BIGINT        NOT NULL,
    observed_at            DATETIME(6)   NOT NULL,
    korea_quantity         DECIMAL(30,8) NOT NULL,
    korea_average_price    DECIMAL(30,8) NOT NULL,
    foreign_quantity       DECIMAL(30,8) NOT NULL,
    foreign_entry_price    DECIMAL(30,8) NOT NULL,
    korea_pnl_krw          DECIMAL(24,4) NOT NULL,
    foreign_pnl_usdt       DECIMAL(30,8) NOT NULL,
    korea_entry_fee_krw    DECIMAL(24,4) NULL,
    foreign_entry_fee_usdt DECIMAL(30,8) NULL,
    korea_exit_fee_krw     DECIMAL(24,4) NOT NULL,
    foreign_exit_fee_usdt  DECIMAL(30,8) NOT NULL,
    funding_usdt           DECIMAL(30,8) NULL,
    created_at             DATETIME(6)   NOT NULL,
    CONSTRAINT pk_account_pnl_observation_breakdown PRIMARY KEY (episode_id, observed_at),
    CONSTRAINT fk_account_pnl_observation_breakdown_round FOREIGN KEY (episode_id, observed_at)
        REFERENCES account_pnl_observation (episode_id, observed_at),
    CONSTRAINT ck_account_pnl_observation_breakdown_quantity CHECK (korea_quantity > 0 AND foreign_quantity > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
