import type { LineData, UTCTimestamp, WhitespaceData } from 'lightweight-charts';
import { toKstChartTime } from './time';

/** 집계 API 행 중 차트가 쓰는 필드. */
export interface AggregationRow {
  observedAt: string;
  close: number | null;
  fxRate: number | null;
}

export interface PremiumSeries {
  premium: LineData<UTCTimestamp>[];
  /** 환율 결손 시각은 whitespace 점(값 없음) — 두 패널의 시간 눈금 집합을 같게 둔다 (design I10) */
  fx: (LineData<UTCTimestamp> | WhitespaceData<UTCTimestamp>)[];
}

/** 집계 행을 김프·환율 두 계열로 바꾼다. 시각 오름차순, 같은 시각은 뒤 행이 이긴다. 김프가 없는 행은 뺀다. */
export function toPremiumSeries(rows: AggregationRow[]): PremiumSeries {
  const byTime = new Map<number, AggregationRow>();
  for (const row of rows) {
    if (row.observedAt == null || row.close == null) continue;
    byTime.set(toKstChartTime(row.observedAt), row);
  }

  const times = [...byTime.keys()].sort((a, b) => a - b) as UTCTimestamp[];
  return {
    premium: times.map((time) => ({ time, value: byTime.get(time)!.close as number })),
    fx: times.map((time) => {
      const fxRate = byTime.get(time)!.fxRate;
      return fxRate == null ? { time } : { time, value: fxRate };
    }),
  };
}
