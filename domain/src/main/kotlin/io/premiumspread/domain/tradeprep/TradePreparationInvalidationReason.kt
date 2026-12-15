package io.premiumspread.domain.tradeprep

/**
 * 계획 무효화 트리거 (design.md D4). 시간 경과는 트리거가 아니며 이 열거형에 시간 기반 값이
 * 없다(AC6).
 *
 * `@Enumerated(STRING)` 으로 저장되므로 값을 지우거나 이름을 바꾸지 않는다 — 그 값이 저장된 행을
 * 읽지 못하게 된다.
 */
enum class TradePreparationInvalidationReason {
    /**
     * **사용 중단 — 더 이상 생성되지 않는다.** 포지션 기록(Tracking) 기능이 이 owner 의 기록을
     * 만들거나 종료할 때 쓰던 사유다. 기능은 #197 에서 삭제됐고, 이 값은 이미 저장된 행을 읽기
     * 위해서만 남긴다.
     */
    TRACKING_EVENT,

    /** owner의 명시 refresh 요청 (D11). */
    OWNER_REFRESH,

    /** 판정용 잔고 스냅샷이 결속된 스냅샷과 달라졌다 (D5·D17 — reconcile Job). */
    RECONCILE_MISMATCH,
}
