import { describe, expect, it } from 'vitest';
import type { Box } from './boxApi';
import { boxTooltipRows } from './boxChartStates';

const box: Box = {
  boxDate: '2026-12-01',
  windowFrom: '2026-10-31T15:00:00Z',
  windowTo: '2026-11-30T15:00:00Z',
  entry: { percentile: 0.3, value: 0.987 },
  mid: { percentile: 0.5, value: 1.5 },
  exit: { percentile: 0.8, value: -0.004 },
  high: 3,
  low: -1,
  sampleCount: 43000,
  expectedCount: 43200,
  computedAt: '2026-11-30T15:05:00Z',
};

describe('boxTooltipRows — 툴팁 박스 줄 (design I4)', () => {
  it('그 날 박스가 있으면 P30·P50·P80 세 줄', () => {
    expect(boxTooltipRows(box)).toEqual(['P30 0.99%', 'P50 1.50%', 'P80 0.00%']);
  });

  it('결손 날·구간 밖이면 박스 없음 한 줄', () => {
    expect(boxTooltipRows(null)).toEqual(['박스 없음']);
    expect(boxTooltipRows(null, false)).toEqual(['박스 없음']);
  });

  it('박스 조회가 실패해 박스 정보가 아예 없으면 범례와 같은 박스 불러올 수 없음 한 줄', () => {
    expect(boxTooltipRows(null, true)).toEqual(['박스 불러올 수 없음']);
  });

  it('박스가 있으면 조회 실패 표시와 무관하게 P30·P50·P80', () => {
    expect(boxTooltipRows(box, true)).toEqual(['P30 0.99%', 'P50 1.50%', 'P80 0.00%']);
  });

  it('백필 봉이면 맨 앞에 백필 줄(#199 D6)', () => {
    expect(boxTooltipRows(box, false, true)).toEqual(['백필', 'P30 0.99%', 'P50 1.50%', 'P80 0.00%']);
    expect(boxTooltipRows(null, false, true)).toEqual(['백필', '박스 없음']);
    expect(boxTooltipRows(box, false, false)).toEqual(['P30 0.99%', 'P50 1.50%', 'P80 0.00%']);
  });
});
