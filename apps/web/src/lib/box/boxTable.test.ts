import { describe, expect, it } from 'vitest';
import type { Box, BoxRange } from './boxApi';
import { toBoxTableRows } from './boxTable';

function box(boxDate: string, over: Partial<Box> = {}): Box {
  return {
    boxDate,
    windowFrom: '2026-11-01T15:00:00Z',
    windowTo: '2026-12-01T15:00:00Z',
    entry: { percentile: 0.3, value: 1.1 },
    mid: { percentile: 0.5, value: 1.5 },
    exit: { percentile: 0.8, value: 2.456 },
    high: 3,
    low: -0.5,
    sampleCount: 42684,
    expectedCount: 43200,
    computedAt: '2026-12-01T16:17:30Z',
    ...over,
  };
}

describe('toBoxTableRows', () => {
  const range: BoxRange = {
    boxes: [box('2026-12-02'), box('2026-12-01'), box('2026-11-28')],
    missingDates: ['2026-11-30', '2026-11-29', '2026-11-27', '2026-11-26'],
  };

  it('오늘부터 7행, 날짜 내림차순', () => {
    const rows = toBoxTableRows(range, '2026-12-02', 7);
    expect(rows.map((r) => r.date)).toEqual([
      '2026-12-02',
      '2026-12-01',
      '2026-11-30',
      '2026-11-29',
      '2026-11-28',
      '2026-11-27',
      '2026-11-26',
    ]);
    expect(rows.map((r) => r.today)).toEqual([true, false, false, false, false, false, false]);
  });

  it('결손 날은 missing: true, 박스 행은 false', () => {
    const rows = toBoxTableRows(range, '2026-12-02', 7);
    expect(rows.map((r) => r.missing)).toEqual([false, false, true, true, false, true, true]);
    expect(rows[2].entry).toBeUndefined();
  });

  it('박스 행 표시 문자열: 표본·입력 구간·계산 시각(KST)', () => {
    const [row] = toBoxTableRows(range, '2026-12-02', 7);
    expect(row.samples).toBe('42,684 / 43,200');
    expect(row.window).toBe('11-02 00:00 ~ 12-02 00:00');
    expect(row.computedAt).toBe('12-02 01:17:30');
    expect(row.entry).toBe('1.10%');
    expect(row.mid).toBe('1.50%');
    expect(row.exit).toBe('2.46%');
    expect(row.high).toBe('3.00%');
    expect(row.low).toBe('-0.50%');
  });

  it('기본 count 는 7, 월 경계를 넘어도 날짜가 맞는다', () => {
    const rows = toBoxTableRows({ boxes: [], missingDates: [] }, '2027-01-02');
    expect(rows.map((r) => r.date)).toEqual([
      '2027-01-02',
      '2027-01-01',
      '2026-12-31',
      '2026-12-30',
      '2026-12-29',
      '2026-12-28',
      '2026-12-27',
    ]);
    expect(rows.every((r) => r.missing)).toBe(true);
  });
});
