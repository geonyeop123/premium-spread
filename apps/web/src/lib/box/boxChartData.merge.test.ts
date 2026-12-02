import { describe, expect, it } from 'vitest';
import type { AggregationRow } from '@/lib/chart/premiumSeries';
import type { Box, BoxRange } from './boxApi';
import { mergeBoxRange, prependRows } from './boxChartData';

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

describe('prependRows — 과거 덩어리를 앞에 붙인다 (H6, AC1)', () => {
  const existing = [row('2026-11-02T05:00:00Z', 2), row('2026-11-02T06:00:00Z', 3)];

  it('기존 첫 행보다 이른 행만 붙인다 — 경계 행은 기존 것이 남고 오름차순·중복이 없다', () => {
    const incoming = [row('2026-10-31T05:00:00Z', 1), row('2026-11-02T05:00:00Z', 99)];
    expect(prependRows(existing, incoming)).toEqual([
      row('2026-10-31T05:00:00Z', 1),
      row('2026-11-02T05:00:00Z', 2),
      row('2026-11-02T06:00:00Z', 3),
    ]);
  });

  it('과거 0행이면 기존 그대로', () => {
    expect(prependRows(existing, [])).toEqual(existing);
  });

  it('기존 행이 없으면 과거 행 그대로', () => {
    const incoming = [row('2026-10-31T05:00:00Z')];
    expect(prependRows([], incoming)).toEqual(incoming);
  });
});

describe('mergeBoxRange — 요청한 날짜 구간만 새 응답으로 (H5, AC1)', () => {
  const prev: BoxRange = { boxes: [box('2026-11-02', 2), box('2026-11-03', 3)], missingDates: ['2026-11-04'] };
  const incoming: BoxRange = { boxes: [box('2026-10-31', 1)], missingDates: ['2026-11-01', '2026-11-02'] };

  it('[from,to) 안 날짜는 새 응답이 이기고 밖 날짜는 이전 것이 남는다 — 날짜 오름차순·중복 없음', () => {
    expect(mergeBoxRange(prev, incoming, '2026-10-31', '2026-11-03')).toEqual({
      boxes: [box('2026-10-31', 1), box('2026-11-03', 3)],
      missingDates: ['2026-11-01', '2026-11-02', '2026-11-04'],
    });
  });

  it('구간 안에서 결손이던 날이 박스로 바뀐다', () => {
    const merged = mergeBoxRange(prev, { boxes: [box('2026-11-04', 4)], missingDates: [] }, '2026-11-04', '2026-11-05');
    expect(merged.boxes.map((b) => b.boxDate)).toEqual(['2026-11-02', '2026-11-03', '2026-11-04']);
    expect(merged.missingDates).toEqual([]);
  });

  it('이전 구간이 없으면 새 응답(날짜순)', () => {
    expect(mergeBoxRange(null, incoming, '2026-10-31', '2026-11-03')).toEqual({
      boxes: [box('2026-10-31', 1)],
      missingDates: ['2026-11-01', '2026-11-02'],
    });
  });
});
