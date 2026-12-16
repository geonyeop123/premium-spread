import type { LineData, UTCTimestamp, WhitespaceData } from 'lightweight-charts';
import { toKstChartTime } from '@/lib/time';

/**
 * 집계 API 행(`PremiumResponse.Aggregation`) 중 차트가 쓰는 필드. 봉·백필 판정 필드(#199)는 옛 대시보드 차트가 쓰지 않아 선택이다.
 * `count` 는 그 봉의 원시 표본 수 — 시간·일 봉은 분봉 `count` 의 합이다.
 */
export interface AggregationRow {
  observedAt: string;
  close: number | null;
  fxRate: number | null;
  open?: number | null;
  high?: number | null;
  low?: number | null;
  avg?: number | null;
  count?: number | null;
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

/**
 * 차트가 들고 있는 행에 새 응답을 합친다. 초기 로드·폴링(append)·과거 구간(prepend) 모두 이 함수를 거친 뒤
 * toPremiumSeries 로 두 계열을 함께 다시 만든다 — 두 패널의 시각 집합이 항상 같아야 logical range 동기화가 맞는다.
 * - append: 응답 첫 시각부터는 응답으로 갈아 끼운다(폴링은 최근 구간을 다시 받아 마지막 봉을 갱신한다)
 * - prepend: 응답을 앞에 붙인다(같은 시각이 겹치면 toPremiumSeries 에서 뒤 행이 이긴다)
 */
export function mergeAggregationRows(
  existing: AggregationRow[],
  incoming: AggregationRow[],
  mode: 'append' | 'prepend',
): AggregationRow[] {
  if (incoming.length === 0) return existing;
  if (mode === 'prepend') return [...incoming, ...existing];
  const cutoff = Date.parse(incoming[0].observedAt);
  return [...existing.filter((row) => Date.parse(row.observedAt) < cutoff), ...incoming];
}
