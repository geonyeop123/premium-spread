import { describe, expect, it } from 'vitest';
import type { UTCTimestamp } from 'lightweight-charts';
import type { Box, BoxRange } from '@/lib/box/boxApi';
import { boxDayStart, missingAt, toBoxOverlay } from './boxSeries';
import { toPremiumSeries, type AggregationRow } from './premiumSeries';

function box(boxDate: string, base: number): Box {
  return {
    boxDate,
    windowFrom: '2026-09-01T15:00:00Z',
    windowTo: '2026-10-01T15:00:00Z',
    entry: { percentile: 0.3, value: base },
    mid: { percentile: 0.5, value: base + 0.5 },
    exit: { percentile: 0.8, value: base + 1 },
    high: base + 2,
    low: base - 1,
    sampleCount: 43000,
    expectedCount: 43200,
    computedAt: '2026-10-01T15:05:00Z',
  };
}

/** 09-29 00:00 KST ~ 10-02 12:00 KST 1시간봉 */
function hourlyTimes(): UTCTimestamp[] {
  const rows: AggregationRow[] = [];
  for (let t = Date.parse('2026-09-28T15:00:00Z'); t <= Date.parse('2026-10-02T03:00:00Z'); t += 3_600_000) {
    rows.push({ observedAt: new Date(t).toISOString(), close: 1, fxRate: 1400 });
  }
  return toPremiumSeries(rows).premium.map((p) => p.time);
}

/** 과거 구간: 9월은 박스가 없고(결손) 10-01 부터 박스가 있다 */
const range: BoxRange = {
  boxes: [box('2026-10-01', 1), box('2026-10-02', 2)],
  missingDates: ['2026-09-29', '2026-09-30'],
};

describe('missingAt — 보이는 오른쪽 끝 날짜가 결손인가 (#181 직접 라벨, CR2 확장)', () => {
  const times = hourlyTimes();
  const { lines } = toBoxOverlay(range, times);

  it('9월(결손 날) 안의 시각이면 true — 박스선 축 라벨이 10월 박스 값을 보이지 않게 끈다', () => {
    expect(missingAt(lines.entry, boxDayStart('2026-09-30') + 3600)).toBe(true);
    expect(missingAt(lines.entry, boxDayStart('2026-09-29'))).toBe(true);
  });

  it('박스 날 안의 시각이면 false', () => {
    expect(missingAt(lines.entry, boxDayStart('2026-10-01'))).toBe(false);
    expect(missingAt(lines.entry, boxDayStart('2026-10-02') + 7200)).toBe(false);
  });

  it('첫 점보다 이른 시각은 박스가 없다(true)', () => {
    expect(missingAt(lines.entry, times[0] - 3600)).toBe(true);
  });

  it('박스 날이 하나도 없어 whitespace 점만 있으면 true', () => {
    const empty = toBoxOverlay({ boxes: [], missingDates: ['2026-09-29'] }, times);
    expect(missingAt(empty.lines.entry, times[times.length - 1])).toBe(true);
  });

  it('창 끝 시각에서는 overlay.lastIsMissing 과 같다', () => {
    const end = times[times.length - 1];
    expect(missingAt(lines.entry, end)).toBe(toBoxOverlay(range, times).lastIsMissing);
    const lastMissing = toBoxOverlay({ boxes: [box('2026-10-01', 1)], missingDates: ['2026-10-02'] }, times);
    expect(missingAt(lastMissing.lines.entry, end)).toBe(true);
    expect(lastMissing.lastIsMissing).toBe(true);
  });
});
