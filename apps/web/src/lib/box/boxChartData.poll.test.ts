import { describe, expect, it, vi } from 'vitest';
import type { AggregationRow } from '@/lib/chart/premiumSeries';
import type { Box, BoxRange } from './boxApi';
import { loadBoxChart, type BoxChartData, type BoxChartDeps } from './boxChartData';

const NOW = new Date('2026-12-02T05:37:12Z'); // KST 12-02 14:37:12, 1시간봉 창 시작 2026-11-02T05:00Z
const row = (iso: string, close = 1): AggregationRow => ({ observedAt: iso, close, fxRate: 1400 });

const box = (boxDate: string, entry = 1): Box => ({
  boxDate,
  windowFrom: `${boxDate}T00:00:00+09:00`,
  windowTo: `${boxDate}T00:00:00+09:00`,
  entry: { percentile: 0.3, value: entry },
  mid: { percentile: 0.5, value: entry + 0.5 },
  exit: { percentile: 0.8, value: entry + 1 },
  high: entry + 2,
  low: entry - 1,
  sampleCount: 100,
  expectedCount: 100,
  computedAt: `${boxDate}T00:05:00+09:00`,
});

function deps(agg: AggregationRow[], range: BoxRange) {
  return {
    fetchAggregation: vi.fn<BoxChartDeps['fetchAggregation']>(() => Promise.resolve(agg)),
    fetchBoxRange: vi.fn<BoxChartDeps['fetchBoxRange']>(() => Promise.resolve(range)),
  };
}

/** 1시간봉에서 과거 한 덩어리(10-03~)를 이미 붙인 스냅숏 */
const withHistory = (historyLoaded: boolean): BoxChartData => ({
  rows: [row('2026-10-03T05:00:00Z'), row('2026-11-15T00:00:00Z'), row('2026-12-02T03:00:00Z')],
  range: { boxes: [box('2026-10-03'), box('2026-11-15')], missingDates: ['2026-12-01'] },
  boxError: false,
  aggregationError: false,
  windowFrom: '2026-10-03T05:00:00.000Z',
  historyLoaded,
  historyEnd: true,
  historyError: false,
});

describe('loadBoxChart — 폴링과 과거 구간 공존 (H4·H5, AC2)', () => {
  it('과거를 불러온 상태면 폴링 1회 뒤에도 가장 오래된 행과 박스가 남는다', async () => {
    const d = deps([row('2026-12-02T04:00:00Z'), row('2026-12-02T05:00:00Z')], {
      boxes: [box('2026-11-15', 2), box('2026-12-02')],
      missingDates: ['2026-12-01'],
    });
    const result = await loadBoxChart('1h', NOW, withHistory(true), d);

    expect(result.rows[0]).toEqual(row('2026-10-03T05:00:00Z'));
    expect(result.rows).toHaveLength(5);
    expect(result.range?.boxes.map((b) => b.boxDate)).toEqual(['2026-10-03', '2026-11-15', '2026-12-02']);
    expect(result.range?.boxes[1]).toEqual(box('2026-11-15', 2)); // 요청 구간 안은 새 응답
    expect(result.range?.missingDates).toEqual(['2026-12-01']);
    expect(result).toMatchObject({
      windowFrom: '2026-10-03T05:00:00.000Z',
      historyLoaded: true,
      historyEnd: true,
      historyError: false,
    });
  });

  it('과거 실패 표시(historyError)도 폴링이 그대로 넘긴다', async () => {
    const d = deps([], { boxes: [], missingDates: [] });
    const result = await loadBoxChart('1h', NOW, { ...withHistory(true), historyError: true }, d);
    expect(result.historyError).toBe(true);
  });

  it('과거를 불렀어도 창보다 오래 잠들었다 깨면(마지막 행이 창 시작 이전) 과거를 버리고 창 전체를 다시 받는다 — 중간 구멍 방지', async () => {
    const asleep: BoxChartData = { ...withHistory(true), rows: [row('2026-10-03T05:00:00Z'), row('2026-10-20T00:00:00Z')] };
    const d = deps([row('2026-11-02T05:00:00Z'), row('2026-12-02T05:00:00Z')], { boxes: [box('2026-12-02')], missingDates: [] });
    const result = await loadBoxChart('1h', NOW, asleep, d);
    expect(d.fetchAggregation).toHaveBeenCalledWith('1h', new Date('2026-11-02T05:00:00Z'), NOW);
    expect(result.rows.map((r) => r.observedAt)).toEqual(['2026-11-02T05:00:00Z', '2026-12-02T05:00:00Z']);
    expect(result.range?.boxes.map((b) => b.boxDate)).toEqual(['2026-12-02']);
    expect(result).toMatchObject({
      windowFrom: '2026-11-02T05:00:00.000Z',
      historyLoaded: false,
      historyEnd: false,
      historyError: false,
    });
  });

  it('폴링의 박스 요청은 최근 30일 그대로다(박스 API 60일 한도)', async () => {
    const d = deps([], { boxes: [], missingDates: [] });
    await loadBoxChart('1h', NOW, withHistory(true), d);
    expect(d.fetchBoxRange).toHaveBeenCalledWith('2026-11-02', '2026-12-03');
  });

  it('과거를 안 불렀으면 지금처럼 창 시작 이전 행·박스 날짜를 버린다', async () => {
    const d = deps([], { boxes: [box('2026-11-15'), box('2026-12-02')], missingDates: [] });
    const result = await loadBoxChart('1h', NOW, withHistory(false), d);
    expect(result.rows.map((r) => r.observedAt)).toEqual(['2026-11-15T00:00:00Z', '2026-12-02T03:00:00Z']);
    expect(result.range?.boxes.map((b) => b.boxDate)).toEqual(['2026-11-15', '2026-12-02']);
    expect(result.windowFrom).toBe('2026-11-02T05:00:00.000Z');
    expect(result.historyLoaded).toBe(false);
  });
});
