import type { CandlestickData, UTCTimestamp } from 'lightweight-charts';
import type { AggregationRow } from './premiumSeries';
import { withAlpha } from './boxZonesPrimitive';
import { toKstChartTime } from '@/lib/time';

/**
 * 백필 판정 기준: 버킷의 분당 평균 표본 수가 이 값 이하면 백필이다(#199 D5, 근거 #195).
 * 인프라 정지 구간을 손으로 백필한 분봉은 `count = 4`(OHLC 4표본), 실시간 분봉은 보통 20~40 이다.
 */
export const BACKFILL_MAX_PER_MINUTE = 4;

/** 연속한 백필 봉 구간 `[from, to]`(봉 시각, 양 끝 포함). */
export interface BackfillRun {
  from: UTCTimestamp;
  to: UTCTimestamp;
}

export interface PremiumCandles {
  /** 백필 봉만 `color: 'transparent'`(속 빈 봉) — 테두리·꼬리는 계열의 상승/하락 색을 쓴다 */
  candles: CandlestickData<UTCTimestamp>[];
  backfillRuns: BackfillRun[];
  /** 툴팁용: 그 시각 봉이 백필인가 */
  isBackfillAt(time: number): boolean;
}

/**
 * `count ÷ unitMinutes ≤ 4` 면 백필. 시간·일 봉 `count` 는 분봉 `count` 의 합이라 같은 식이 모든 간격에 맞는다.
 * `count` 가 없으면 판정 근거가 없어 백필로 보지 않는다.
 */
export function isBackfillBucket(count: number | null | undefined, unitMinutes: number): boolean {
  if (count == null || !Number.isFinite(count)) return false;
  return count / unitMinutes <= BACKFILL_MAX_PER_MINUTE;
}

/**
 * 집계 행을 김프 봉으로 바꾼다(#199 D4). `toPremiumSeries` 와 같은 규칙 — 시각 오름차순, 같은 시각은 뒤 행,
 * close 가 없는 행은 뺀다 — 이라 김프 선과 봉의 시각 집합이 같다. open·high·low 가 없으면 close 로 채운다.
 * 봉 순서상 연속한 백필 봉은 한 구간으로 묶는다(사이 시간 공백은 따지지 않는다 — 시간축은 봉 순서로 그린다).
 */
export function toPremiumCandles(rows: AggregationRow[], unitMinutes: number): PremiumCandles {
  const byTime = new Map<number, AggregationRow>();
  for (const row of rows) {
    if (row.observedAt == null || row.close == null) continue;
    byTime.set(toKstChartTime(row.observedAt), row);
  }

  const candles: CandlestickData<UTCTimestamp>[] = [];
  const backfillRuns: BackfillRun[] = [];
  const backfillTimes = new Set<number>();
  let run: BackfillRun | null = null;

  for (const time of [...byTime.keys()].sort((a, b) => a - b) as UTCTimestamp[]) {
    const row = byTime.get(time)!;
    const close = row.close as number;
    const candle: CandlestickData<UTCTimestamp> = {
      time,
      open: row.open ?? close,
      high: row.high ?? close,
      low: row.low ?? close,
      close,
    };
    if (isBackfillBucket(row.count, unitMinutes)) {
      candle.color = 'transparent';
      backfillTimes.add(time);
      if (run == null) {
        run = { from: time, to: time };
        backfillRuns.push(run);
      } else {
        run.to = time;
      }
    } else {
      run = null;
    }
    candles.push(candle);
  }

  return { candles, backfillRuns, isBackfillAt: (time) => backfillTimes.has(time) };
}

/**
 * 속 빈 봉(`color: 'transparent'`)을 방향 색의 알파 0 으로 칠한다(상승 = close ≥ open, lightweight-charts 와 같은 판정).
 * lightweight-charts 는 가격 축 마지막 값 라벨 배경을 몸통 색에서 알파를 버리고 만든다 — `transparent` 그대로면 백필 봉이
 * 보이는 끝일 때 라벨이 검정이 된다. 알파 0 이면 몸통은 그대로 비고 라벨은 상승/하락 색이다. 토큰 색을 해석할 수 없으면 그대로 둔다.
 */
export function paintHollowCandles(
  candles: CandlestickData<UTCTimestamp>[],
  upColor: string,
  downColor: string,
): CandlestickData<UTCTimestamp>[] {
  const up = withAlpha(upColor, 0);
  const down = withAlpha(downColor, 0);
  return candles.map((candle) => {
    if (candle.color !== 'transparent') return candle;
    const color = candle.close >= candle.open ? up : down;
    return color == null ? candle : { ...candle, color };
  });
}
