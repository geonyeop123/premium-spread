-- 헤지 풀림·보유 기한 알림 상태 (#163). 계좌 알림 상태 단일 행에 두어 기존 version 조건부 save 가 outbox 와 함께 원자성을 준다.
-- 기존 행은 기본값(에피소드 없음·미헤지 0회·미발송)으로 채워진다. 수량·가격은 저장하지 않는다.
ALTER TABLE account_pnl_monitor_state
    ADD COLUMN guard_episode_id          BIGINT      NULL,
    ADD COLUMN unhedged_rounds           INT         NOT NULL DEFAULT 0,
    ADD COLUMN hedge_broken_sent         BOOLEAN     NOT NULL DEFAULT FALSE,
    ADD COLUMN box_timeout_sent          BOOLEAN     NOT NULL DEFAULT FALSE,
    ADD COLUMN guard_closed_observed_at  DATETIME(6) NULL,
    ADD CONSTRAINT ck_account_pnl_monitor_state_guard CHECK (unhedged_rounds >= 0);
