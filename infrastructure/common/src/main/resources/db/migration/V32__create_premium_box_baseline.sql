-- 30일 김프 박스 기준선(#159). 하루·pair 당 한 행이며 저장 뒤 갱신하지 않는다.
CREATE TABLE premium_box_baseline (
    id               BIGINT AUTO_INCREMENT PRIMARY KEY,
    korea_exchange   VARCHAR(50)   NOT NULL,
    foreign_exchange VARCHAR(50)   NOT NULL,
    symbol           VARCHAR(10)   NOT NULL,
    box_date         DATE          NOT NULL,
    window_from      DATETIME      NOT NULL,
    window_to        DATETIME      NOT NULL,
    entry_percentile DECIMAL(4,3)  NOT NULL,
    entry_value      DECIMAL(12,6) NOT NULL,
    mid_percentile   DECIMAL(4,3)  NOT NULL,
    mid_value        DECIMAL(12,6) NOT NULL,
    exit_percentile  DECIMAL(4,3)  NOT NULL,
    exit_value       DECIMAL(12,6) NOT NULL,
    high             DECIMAL(10,4) NOT NULL,
    low              DECIMAL(10,4) NOT NULL,
    sample_count     INT           NOT NULL,
    expected_count   INT           NOT NULL,
    computed_at      DATETIME(6)   NOT NULL,
    created_at       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_premium_box_baseline_pair_date UNIQUE (korea_exchange, foreign_exchange, symbol, box_date),
    CONSTRAINT ck_premium_box_baseline_window CHECK (window_from < window_to),
    CONSTRAINT ck_premium_box_baseline_percentile CHECK (
        entry_percentile > 0 AND entry_percentile < mid_percentile
        AND mid_percentile < exit_percentile AND exit_percentile < 1),
    CONSTRAINT ck_premium_box_baseline_value CHECK (
        low <= entry_value AND entry_value <= mid_value AND mid_value <= exit_value AND exit_value <= high),
    CONSTRAINT ck_premium_box_baseline_sample CHECK (sample_count >= 1 AND sample_count <= expected_count)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
