import { apiClient } from '@/lib/api';
import { mergeAggregationRows, type AggregationRow } from '@/lib/chart/premiumSeries';
import { DAY_MS, fetchBoxRange, kstBoxDateRange, type BoxRange } from './boxApi';

const MINUTE_MS = 60_000;
const HOUR_MS = 60 * MINUTE_MS;

/**
 * 박스 차트 봉 간격(design I8·D17). 1시간봉 = 최근 30일 한 번 + 60초마다 최근 3시간, 1분봉 = 최근 24시간 한 번 +
 * 10초마다 최근 10분. 1일봉은 박스 화면에 두지 않는다.
 */
export const BOX_INTERVALS = [
  { value: '1h', label: '1시간', refreshMs: 60_000, windowMs: 30 * DAY_MS, tailMs: 3 * HOUR_MS, unitMs: HOUR_MS },
  { value: '1m', label: '1분', refreshMs: 10_000, windowMs: DAY_MS, tailMs: 10 * MINUTE_MS, unitMs: MINUTE_MS },
] as const;

export type BoxInterval = (typeof BOX_INTERVALS)[number]['value'];

/** 차트가 그리는 한 시점의 데이터. `range` 는 마지막으로 성공한 박스 조회(없으면 null). */
export interface BoxChartData {
  rows: AggregationRow[];
  range: BoxRange | null;
  /** 이번 박스 조회가 실패했다(이전 박스는 `range` 에 남는다) */
  boxError: boolean;
  /** 이번 집계 조회가 실패해 `rows` 가 이전 데이터다. 다음 조회가 성공하면 꺼진다 (D20) */
  aggregationError: boolean;
}

export interface BoxChartDeps {
  fetchAggregation(interval: BoxInterval, from: Date, to: Date): Promise<AggregationRow[]>;
  fetchBoxRange(from: string, to: string): Promise<BoxRange>;
}

const floorTo = (epochMs: number, unitMs: number) => new Date(Math.floor(epochMs / unitMs) * unitMs);

/**
 * 한 번의 폴링(design I8). 집계와 박스 구간을 함께 받는다 — 박스는 하루 한 번 바뀌므로 매 조회마다 다시 받아 날짜
 * 경계·00:05 계산을 따라잡는다. 이전 행이 없으면 창 전체, 있으면 최근 구간만 받아 `mergeAggregationRows` 로 합치고
 * 창 밖 행은 버린다. 시간 단위 내림은 UTC 로 해도 KST(+9h, 정수 시간)와 같다.
 * 탭이 잠들어 마지막 행이 최근 구간보다 오래면 그 사이가 비지 않게 마지막 행 시각(창 시작보다 앞서면 창 시작)부터 받는다.
 *
 * - 집계 실패: 이전 행이 없으면 거부(패널 오류, 다음 주기 재시도), 있으면 이전 행 유지 + `aggregationError`
 * - 박스 실패: 이전 박스 유지 + `boxError`
 */
export async function loadBoxChart(
  interval: BoxInterval,
  now: Date,
  prev: BoxChartData | null,
  deps: BoxChartDeps,
): Promise<BoxChartData> {
  const config = BOX_INTERVALS.find((i) => i.value === interval)!;
  const windowStart = floorTo(now.getTime() - config.windowMs, config.unitMs);
  const full = prev == null || prev.rows.length === 0;
  const from = full ? windowStart : tailFrom(prev.rows, now, windowStart, config);
  const boxDates = kstBoxDateRange(windowStart, now);

  const [agg, box] = await Promise.allSettled([
    deps.fetchAggregation(interval, from, now),
    deps.fetchBoxRange(boxDates.from, boxDates.to),
  ]);

  if (agg.status === 'rejected' && full) throw agg.reason;
  const merged =
    agg.status === 'fulfilled'
      ? full
        ? agg.value
        : mergeAggregationRows(prev!.rows, agg.value, 'append')
      : prev!.rows;
  const cutoff = windowStart.getTime();

  return {
    rows: merged.filter((row) => Date.parse(row.observedAt) >= cutoff),
    range: box.status === 'fulfilled' ? box.value : (prev?.range ?? null),
    boxError: box.status === 'rejected',
    aggregationError: agg.status === 'rejected',
  };
}

/** 최근 구간 시작. 마지막 행이 그보다 오래면 마지막 행 시각부터(공백 재조회), 창 시작보다 앞서지는 않는다. */
function tailFrom(
  rows: AggregationRow[],
  now: Date,
  windowStart: Date,
  config: { tailMs: number; unitMs: number },
): Date {
  const tail = floorTo(now.getTime() - config.tailMs, config.unitMs);
  const last = floorTo(Date.parse(rows[rows.length - 1].observedAt), config.unitMs);
  if (last >= tail) return tail;
  return last > windowStart ? last : windowStart;
}

interface AggregationResponse {
  data: AggregationRow[];
  hasMore: boolean;
}

/** 실제 API 로 묶은 의존성. 심볼은 BTC 하나(대시보드 차트와 같다). */
export function boxChartApi(symbol: string): BoxChartDeps {
  return {
    fetchAggregation: async (interval, from, to) => {
      const query = new URLSearchParams({ interval, from: from.toISOString(), to: to.toISOString() });
      const res = await apiClient<AggregationResponse>(
        `/premiums/aggregation/${encodeURIComponent(symbol)}?${query}`,
      );
      return res.data ?? [];
    },
    fetchBoxRange: (from, to) => fetchBoxRange(symbol, from, to),
  };
}
