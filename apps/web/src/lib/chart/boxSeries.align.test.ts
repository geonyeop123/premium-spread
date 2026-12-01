import { describe, expect, it } from 'vitest';
import type { Box, BoxRange } from '@/lib/box/boxApi';
import { boxDayStart, timeAnchor, toBoxOverlay } from './boxSeries';
import { toPremiumSeries, type AggregationRow } from './premiumSeries';

function box(boxDate: string, base: number): Box {
  return {
    boxDate,
    windowFrom: '2026-10-31T15:00:00Z',
    windowTo: '2026-11-30T15:00:00Z',
    entry: { percentile: 0.3, value: base },
    mid: { percentile: 0.5, value: base + 0.5 },
    exit: { percentile: 0.8, value: base + 1 },
    high: base + 2,
    low: base - 1,
    sampleCount: 43000,
    expectedCount: 43200,
    computedAt: '2026-11-30T16:05:00Z',
  };
}

const epoch = (iso: string) => Date.parse(iso) / 1000;

/**
 * 1시간봉 11-29 06:00 KST ~ 12-01 12:00 KST. 박스 경계 자정(11-30·12-01 00:00 KST) 행이 빠져 있고
 * 환율은 한 행(11-30 10:00 KST)만 `fxRate: null`.
 */
function rows(): AggregationRow[] {
  const skip = new Set([epoch('2026-11-29T15:00:00Z'), epoch('2026-11-30T15:00:00Z')]);
  const fxNull = epoch('2026-11-30T01:00:00Z');
  const out: AggregationRow[] = [];
  for (let s = epoch('2026-11-28T21:00:00Z'); s <= epoch('2026-12-01T03:00:00Z'); s += 3600) {
    if (skip.has(s)) continue;
    out.push({ observedAt: new Date(s * 1000).toISOString(), close: 1, fxRate: s === fxNull ? null : 1400 });
  }
  return out;
}

const range: BoxRange = {
  boxes: [box('2026-11-29', 1), box('2026-12-01', 3)],
  missingDates: ['2026-11-30'],
};

const isWhitespace = (p: object) => !('value' in p);

describe('timeAnchor — 두 패널 시간축 점 집합 맞춤 (AC3, CR1)', () => {
  const { premium, fx } = toPremiumSeries(rows());
  const premiumTimes = premium.map((p) => p.time);
  const overlay = toBoxOverlay(range, premiumTimes);
  const anchor = timeAnchor(premiumTimes, overlay);
  const boxTimes = Object.values(overlay.lines).flatMap((line) => line.map((p) => p.time));

  it('전제: 박스 경계 시각이 김프 점에 없다', () => {
    expect(premiumTimes).not.toContain(boxDayStart('2026-11-30'));
    expect(premiumTimes).not.toContain(boxDayStart('2026-12-01'));
    expect(boxTimes).toContain(boxDayStart('2026-11-30'));
    expect(boxTimes).toContain(boxDayStart('2026-12-01'));
  });

  it('김프 점 시각과 박스선 점 시각을 모두 포함한다', () => {
    const anchorTimes = new Set(anchor.map((p) => p.time));
    expect(premiumTimes.every((t) => anchorTimes.has(t))).toBe(true);
    expect(boxTimes.every((t) => anchorTimes.has(t))).toBe(true);
    expect(anchor).toHaveLength(new Set([...premiumTimes, ...boxTimes]).size);
  });

  it('오름차순·중복 없음·전부 whitespace', () => {
    for (let i = 1; i < anchor.length; i++) expect(anchor[i].time).toBeGreaterThan(anchor[i - 1].time);
    expect(anchor.length).toBeGreaterThan(0);
    expect(anchor.every(isWhitespace)).toBe(true);
  });

  it('김프 계열 whitespace 0개, 환율 계열 whitespace 는 fxRate null 행 1개뿐', () => {
    expect(premium.filter(isWhitespace)).toHaveLength(0);
    const fxBlank = fx.filter(isWhitespace);
    expect(fxBlank).toEqual([{ time: epoch('2026-11-30T01:00:00Z') + 32400 }]);
  });

  it('김프 패널(김프 + 박스선 다섯 줄) 시각 합집합 = 환율 패널(환율 + 앵커) 시각 합집합', () => {
    const union = (times: number[]) => [...new Set(times)].sort((a, b) => a - b);
    const premiumPanel = union([...premiumTimes, ...boxTimes]);
    const fxPanel = union([...fx.map((p) => p.time), ...anchor.map((p) => p.time)]);
    expect(fxPanel).toEqual(premiumPanel);
  });
});
