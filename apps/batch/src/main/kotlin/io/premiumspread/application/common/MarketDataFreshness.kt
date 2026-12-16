package io.premiumspread.application.common

import java.time.Duration

/**
 * 시세 관측값의 신선도 기준. 이보다 오래된 호가·체결 관측은 계산·기록에 쓰지 않는다.
 *
 * 1초 down-sample(`TickerFlushJob`), 실계정 손익 호가 나이(`AccountPnlMonitorJob`), 트레이드 준비 평가의
 * 기본 최대 나이가 같은 값을 쓴다 — 한 곳만 바뀌어 기준이 갈라지지 않게 여기 하나로 둔다.
 */
object MarketDataFreshness {
    val MAX_OBSERVATION_AGE: Duration = Duration.ofSeconds(10)
}
