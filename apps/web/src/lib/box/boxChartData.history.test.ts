import { describe, expect, it, vi } from 'vitest';
import type { AggregationRow } from '@/lib/chart/premiumSeries';
import type { Box, BoxRange } from './boxApi';
import { loadBoxHistory, type BoxChartData, type BoxChartDeps } from './boxChartData';

const NOW = new Date('2026-12-02T05:37:12Z'); // KST 12-02 14:37:12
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

function deps(agg: AggregationRow[] | Error, range: BoxRange | Error) {
  return {
    fetchAggregation: vi.fn<BoxChartDeps['fetchAggregation']>(() =>
      agg instanceof Error ? Promise.reject(agg) : Promise.resolve(agg),
    ),
    fetchBoxRange: vi.fn<BoxChartDeps['fetchBoxRange']>(() =>
      range instanceof Error ? Promise.reject(range) : Promise.resolve(range),
    ),
  };
}

const snapshot = (windowFrom: string, overrides: Partial<BoxChartData> = {}): BoxChartData => ({
  rows: [row(windowFrom), row('2026-12-02T05:00:00Z')],
  range: { boxes: [box('2026-11-02', 2)], missingDates: [] },
  boxError: false,
  aggregationError: false,
  windowFrom,
  historyLoaded: false,
  historyEnd: false,
  historyError: false,
  ...overrides,
});

describe('loadBoxHistory — 덩어리 요청 (H1·H2, AC3)', () => {
  it('1시간봉은 windowFrom 앞 30일 집계와 그 구간의 박스 날짜를 함께 받아 앞에 붙인다', async () => {
    const prev = snapshot('2026-11-02T05:00:00.000Z');
    const d = deps([row('2026-10-03T05:00:00Z', 7)], {
      boxes: [box('2026-10-03', 1), box('2026-11-02', 2)],
      missingDates: ['2026-10-04'],
    });
    const result = await loadBoxHistory('1h', NOW, prev, d);

    expect(d.fetchAggregation).toHaveBeenCalledWith(
      '1h',
      new Date('2026-10-03T05:00:00Z'),
      new Date('2026-11-02T05:00:00Z'),
    );
    expect(d.fetchBoxRange).toHaveBeenCalledWith('2026-10-03', '2026-11-03');
    expect(result.rows).toEqual([row('2026-10-03T05:00:00Z', 7), ...prev.rows]);
    expect(result.range).toEqual({ boxes: [box('2026-10-03', 1), box('2026-11-02', 2)], missingDates: ['2026-10-04'] });
    expect(result).toMatchObject({
      windowFrom: '2026-10-03T05:00:00.000Z',
      historyLoaded: true,
      historyEnd: false,
      historyError: false,
    });
  });

  it('1분봉은 24시간 덩어리', async () => {
    const d = deps([row('2026-11-30T06:00:00Z')], { boxes: [], missingDates: [] });
    const result = await loadBoxHistory('1m', NOW, snapshot('2026-12-01T05:37:00.000Z'), d);
    expect(d.fetchAggregation).toHaveBeenCalledWith(
      '1m',
      new Date('2026-11-30T05:37:00Z'),
      new Date('2026-12-01T05:37:00Z'),
    );
    expect(d.fetchBoxRange).toHaveBeenCalledWith('2026-11-30', '2026-12-02');
    expect(result.windowFrom).toBe('2026-11-30T05:37:00.000Z');
  });
});

describe('loadBoxHistory — 끝 판정 (H3, AC3)', () => {
  it('요청 from 이 상한(1시간봉 365일 전)보다 앞이면 상한으로 당기고 historyEnd 를 켠다', async () => {
    const d = deps([row('2025-12-03T00:00:00Z')], { boxes: [], missingDates: [] });
    const result = await loadBoxHistory('1h', NOW, snapshot('2025-12-20T05:00:00.000Z'), d);
    expect(d.fetchAggregation).toHaveBeenCalledWith(
      '1h',
      new Date('2025-12-02T05:00:00Z'),
      new Date('2025-12-20T05:00:00Z'),
    );
    expect(result).toMatchObject({ windowFrom: '2025-12-02T05:00:00.000Z', historyLoaded: true, historyEnd: true });
  });

  it('1분봉 상한은 7일 전', async () => {
    const d = deps([row('2026-11-25T06:00:00Z')], { boxes: [], missingDates: [] });
    const result = await loadBoxHistory('1m', NOW, snapshot('2026-11-25T12:00:00.000Z'), d);
    expect(d.fetchAggregation).toHaveBeenCalledWith(
      '1m',
      new Date('2026-11-25T05:37:00Z'),
      new Date('2026-11-25T12:00:00Z'),
    );
    expect(result.historyEnd).toBe(true);
  });

  it('이미 상한에 닿아 있으면 조회하지 않고 historyEnd', async () => {
    const d = deps([], { boxes: [], missingDates: [] });
    const result = await loadBoxHistory('1h', NOW, snapshot('2025-12-02T05:00:00.000Z'), d);
    expect(d.fetchAggregation).not.toHaveBeenCalled();
    expect(result.historyEnd).toBe(true);
  });

  it('집계 0행이면 historyEnd 이고 행·박스·windowFrom 은 그대로다', async () => {
    const prev = snapshot('2026-11-02T05:00:00.000Z');
    const result = await loadBoxHistory('1h', NOW, prev, deps([], { boxes: [box('2026-10-03')], missingDates: [] }));
    expect(result.historyEnd).toBe(true);
    expect(result.rows).toBe(prev.rows);
    expect(result.range).toBe(prev.range);
    expect(result.windowFrom).toBe(prev.windowFrom);
    expect(result.historyLoaded).toBe(false);
  });
});

describe('loadBoxHistory — 리뷰 반영 경계', () => {
  it('서버가 to 경계 행만 돌려주면(기존 첫 행보다 이른 행 0개) 끝이다', async () => {
    const prev = snapshot('2026-11-02T05:00:00.000Z');
    const result = await loadBoxHistory('1h', NOW, prev, deps([row('2026-11-02T05:00:00.000Z', 9)], { boxes: [], missingDates: [] }));
    expect(result.historyEnd).toBe(true);
    expect(result.rows).toBe(prev.rows);
    expect(result.windowFrom).toBe(prev.windowFrom);
    expect(result.historyLoaded).toBe(false);
  });

  it('들고 있는 박스 구간이 없으면(박스 조회 실패 상태) 과거를 붙이지 않는다 — 과거 박스만 최근까지 늘어나지 않게', async () => {
    const prev = snapshot('2026-11-02T05:00:00.000Z', { range: null, boxError: true });
    const d = deps([row('2026-10-03T05:00:00Z')], { boxes: [box('2026-11-02')], missingDates: [] });
    const result = await loadBoxHistory('1h', NOW, prev, d);
    expect(result).toEqual({ ...prev, historyError: true });
    expect(d.fetchAggregation).not.toHaveBeenCalled();
  });

  it('상한에 닿아 끝나면 이전 실패 표시를 끈다', async () => {
    const prev = snapshot('2025-12-02T05:00:00.000Z', { historyError: true });
    const result = await loadBoxHistory('1h', NOW, prev, deps([], { boxes: [], missingDates: [] }));
    expect(result).toMatchObject({ historyEnd: true, historyError: false });
  });
});

describe('loadBoxHistory — 실패는 아무것도 붙이지 않는다 (H2, AC3)', () => {
  const prev = snapshot('2026-11-02T05:00:00.000Z');

  it('집계가 실패하면 그대로 두고 historyError', async () => {
    const result = await loadBoxHistory('1h', NOW, prev, deps(new Error('agg'), { boxes: [], missingDates: [] }));
    expect(result).toEqual({ ...prev, historyError: true });
  });

  it('박스가 실패하면 집계가 와도 붙이지 않고 historyError', async () => {
    const result = await loadBoxHistory('1h', NOW, prev, deps([row('2026-10-03T05:00:00Z')], new Error('box')));
    expect(result).toEqual({ ...prev, historyError: true });
  });

  it('다음 조회가 성공하면 historyError 를 끈다', async () => {
    const failed = { ...prev, historyError: true };
    const result = await loadBoxHistory('1h', NOW, failed, deps([row('2026-10-03T05:00:00Z')], { boxes: [], missingDates: [] }));
    expect(result.historyError).toBe(false);
    expect(result.rows[0]).toEqual(row('2026-10-03T05:00:00Z'));
  });
});
