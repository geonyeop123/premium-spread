import { describe, expect, it, vi } from 'vitest';
import type { AggregationRow } from '@/lib/chart/premiumSeries';
import type { BoxRange } from './boxApi';
import { BOX_INTERVALS, loadBoxChart, type BoxChartDeps } from './boxChartData';

const NOW = new Date('2026-12-02T05:37:12Z'); // KST 12-02 14:37:12
const row = (iso: string, close = 1): AggregationRow => ({ observedAt: iso, close, fxRate: 1400 });
const RANGE: BoxRange = { boxes: [], missingDates: ['2026-12-01'] };

function deps(agg: AggregationRow[] | Error, range: BoxRange | Error = RANGE) {
  const fetchAggregation = vi.fn<BoxChartDeps['fetchAggregation']>(() =>
    agg instanceof Error ? Promise.reject(agg) : Promise.resolve(agg),
  );
  const fetchBoxRange = vi.fn<BoxChartDeps['fetchBoxRange']>(() =>
    range instanceof Error ? Promise.reject(range) : Promise.resolve(range),
  );
  return { fetchAggregation, fetchBoxRange };
}

describe('BOX_INTERVALS (design I8, D17)', () => {
  it('1시간(기본)·1분 두 간격만, 1일봉 없음', () => {
    expect(BOX_INTERVALS.map((i) => [i.value, i.label, i.refreshMs])).toEqual([
      ['1h', '1시간', 60_000],
      ['1m', '1분', 10_000],
    ]);
  });
});

describe('loadBoxChart — 첫 조회는 창 전체', () => {
  it('1시간봉은 최근 30일(정시로 내림)과 그 창의 박스 날짜 범위를 함께 받는다', async () => {
    const d = deps([row('2026-11-02T06:00:00Z')]);
    const result = await loadBoxChart('1h', NOW, null, d);
    expect(d.fetchAggregation).toHaveBeenCalledWith('1h', new Date('2026-11-02T05:00:00Z'), NOW);
    expect(d.fetchBoxRange).toHaveBeenCalledWith('2026-11-02', '2026-12-03');
    expect(result).toEqual({ rows: [row('2026-11-02T06:00:00Z')], range: RANGE, boxError: false });
  });

  it('1분봉은 최근 24시간(분으로 내림)', async () => {
    const d = deps([]);
    await loadBoxChart('1m', NOW, null, d);
    expect(d.fetchAggregation).toHaveBeenCalledWith('1m', new Date('2026-12-01T05:37:00Z'), NOW);
    expect(d.fetchBoxRange).toHaveBeenCalledWith('2026-12-01', '2026-12-03');
  });

  it('이전 결과가 있어도 행이 비어 있으면 다시 창 전체를 받는다', async () => {
    const d = deps([]);
    await loadBoxChart('1h', NOW, { rows: [], range: RANGE, boxError: false }, d);
    expect(d.fetchAggregation).toHaveBeenCalledWith('1h', new Date('2026-11-02T05:00:00Z'), NOW);
  });

  it('집계가 실패하고 이전 행이 없으면 거부한다(패널 오류 → 다음 주기 재시도)', async () => {
    await expect(loadBoxChart('1h', NOW, null, deps(new Error('boom')))).rejects.toThrow('boom');
  });
});

describe('loadBoxChart — 이후 조회는 최근 구간만 받아 합친다', () => {
  const prev = {
    rows: [
      row('2026-11-02T04:00:00Z'),
      row('2026-11-02T05:00:00Z'),
      row('2026-12-02T02:00:00Z'),
      row('2026-12-02T03:00:00Z', 9),
    ],
    range: RANGE,
    boxError: false,
  };

  it('1시간봉은 최근 3시간을 append 로 합치고 30일 창 밖 행은 버린다', async () => {
    const d = deps([row('2026-12-02T03:00:00Z', 2), row('2026-12-02T04:00:00Z'), row('2026-12-02T05:00:00Z')]);
    const result = await loadBoxChart('1h', NOW, prev, d);
    expect(d.fetchAggregation).toHaveBeenCalledWith('1h', new Date('2026-12-02T02:00:00Z'), NOW);
    expect(result.rows).toEqual([
      row('2026-11-02T05:00:00Z'),
      row('2026-12-02T02:00:00Z'),
      row('2026-12-02T03:00:00Z', 2),
      row('2026-12-02T04:00:00Z'),
      row('2026-12-02T05:00:00Z'),
    ]);
  });

  it('1분봉은 최근 10분', async () => {
    const d = deps([]);
    await loadBoxChart('1m', NOW, { rows: [row('2026-12-02T05:00:00Z')], range: RANGE, boxError: false }, d);
    expect(d.fetchAggregation).toHaveBeenCalledWith('1m', new Date('2026-12-02T05:27:00Z'), NOW);
  });

  it('최근 구간 집계가 실패하면 이전 행을 유지하고 박스는 새로 받는다', async () => {
    const fresh: BoxRange = { boxes: [], missingDates: [] };
    const result = await loadBoxChart('1h', NOW, prev, deps(new Error('x'), fresh));
    expect(result.rows).toEqual(prev.rows.slice(1));
    expect(result.range).toBe(fresh);
    expect(result.boxError).toBe(false);
  });
});

describe('loadBoxChart — 박스 조회 실패', () => {
  it('이전 박스를 유지하고 boxError 를 켠다', async () => {
    const prev = { rows: [row('2026-12-02T05:00:00Z')], range: RANGE, boxError: false };
    const result = await loadBoxChart('1h', NOW, prev, deps([], new Error('box')));
    expect(result.range).toBe(RANGE);
    expect(result.boxError).toBe(true);
  });

  it('이전 박스가 없으면 range null, boxError true', async () => {
    const result = await loadBoxChart('1h', NOW, null, deps([row('2026-12-02T05:00:00Z')], new Error('box')));
    expect(result.range).toBeNull();
    expect(result.boxError).toBe(true);
    expect(result.rows).toHaveLength(1);
  });

  it('다음 조회가 성공하면 boxError 를 끈다', async () => {
    const prev = { rows: [row('2026-12-02T05:00:00Z')], range: RANGE, boxError: true };
    const result = await loadBoxChart('1h', NOW, prev, deps([]));
    expect(result.boxError).toBe(false);
  });
});
