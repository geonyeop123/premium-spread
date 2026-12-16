import { describe, expect, it } from 'vitest';
import type { UTCTimestamp } from 'lightweight-charts';
import type { Box, BoxRange } from '@/lib/box/boxApi';
import { boxAt, boxDayStart, toBoxOverlay } from './boxSeries';
import { toPremiumSeries, type AggregationRow } from './premiumSeries';
import { toKstChartTime } from '@/lib/time';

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

function premiumTimes(fromIso: string, toIso: string, stepSec: number): UTCTimestamp[] {
  const rows: AggregationRow[] = [];
  for (let s = epoch(fromIso); s <= epoch(toIso); s += stepSec) {
    rows.push({ observedAt: new Date(s * 1000).toISOString(), close: 1, fxRate: 1400 });
  }
  return toPremiumSeries(rows).premium.map((p) => p.time);
}

const kst = (local: string) => toKstChartTime(`${local}+09:00`);

describe('boxAt — 툴팁 박스 조회 (AC4)', () => {
  // 창: 11-29 06:00 KST ~ 12-01 12:00 KST, 11-30 결손
  const times = premiumTimes('2026-11-28T21:00:00Z', '2026-12-01T03:00:00Z', 3600);
  const range: BoxRange = {
    boxes: [box('2026-11-29', 1), box('2026-12-01', 3)],
    missingDates: ['2026-11-30'],
  };
  const { segments } = toBoxOverlay(range, times);
  const levels = (b: Box | null) => (b == null ? null : [b.entry.value, b.mid.value, b.exit.value]);

  it('박스 날 안의 시각이면 그 날 박스(P30·P50·P80)', () => {
    expect(boxAt(segments, kst('2026-11-29T12:00:00'))?.boxDate).toBe('2026-11-29');
    expect(levels(boxAt(segments, kst('2026-11-29T12:00:00')))).toEqual([1, 1.5, 2]);
    expect(levels(boxAt(segments, kst('2026-11-29T23:00:00')))).toEqual([1, 1.5, 2]);
    expect(levels(boxAt(segments, kst('2026-12-01T00:00:00')))).toEqual([3, 3.5, 4]);
    expect(levels(boxAt(segments, kst('2026-12-01T09:00:00')))).toEqual([3, 3.5, 4]);
  });

  it('창 시작(당긴 첫 구간 시작)과 창 끝(마지막 구간 끝)도 박스를 낸다', () => {
    expect(boxAt(segments, times[0])?.boxDate).toBe('2026-11-29');
    expect(boxAt(segments, times.at(-1)!)?.boxDate).toBe('2026-12-01');
  });

  it('(CR2) 결손 날 선에 투명 값 점이 있어도 결손 날 00:00 과 그 날 안의 시각은 null', () => {
    const { lines } = toBoxOverlay(range, times);
    for (const line of Object.values(lines)) {
      const at = line.find((p) => p.time === boxDayStart('2026-11-30'));
      expect(at).toMatchObject({ color: 'transparent' });
      expect(at).toHaveProperty('value');
    }
    expect(boxAt(segments, boxDayStart('2026-11-30'))).toBeNull();
    expect(boxAt(segments, kst('2026-11-30T00:30:00'))).toBeNull();
    expect(boxAt(segments, kst('2026-11-30T18:00:00'))).toBeNull();
  });

  it('결손 날 시각이면 null', () => {
    expect(boxAt(segments, boxDayStart('2026-11-30'))).toBeNull();
    expect(boxAt(segments, kst('2026-11-30T12:00:00'))).toBeNull();
    expect(boxAt(segments, kst('2026-11-30T23:59:00'))).toBeNull();
  });

  it('첫 구간 이전·마지막 구간 이후 시각이면 null', () => {
    expect(boxAt(segments, times[0] - 1)).toBeNull();
    expect(boxAt(segments, kst('2026-11-29T00:00:00'))).toBeNull();
    expect(boxAt(segments, times.at(-1)! + 1)).toBeNull();
  });

  it('구간이 없으면 null', () => {
    expect(boxAt([], times[0])).toBeNull();
  });
});

describe('boxAt — 창 끝 경계 (AC4, fix round 1)', () => {
  it('(a) 창의 마지막 날이 결손이면 결손 날 00:00 KST(창 안) 시각은 null', () => {
    // 창: 11-29 06:00 KST ~ 11-30 12:00 KST, 11-30 결손
    const times = premiumTimes('2026-11-28T21:00:00Z', '2026-11-30T03:00:00Z', 3600);
    const range: BoxRange = { boxes: [box('2026-11-29', 1)], missingDates: ['2026-11-30'] };
    const { segments } = toBoxOverlay(range, times);

    expect(times).toContain(boxDayStart('2026-11-30'));
    expect(boxAt(segments, kst('2026-11-29T23:00:00'))?.boxDate).toBe('2026-11-29');
    expect(boxAt(segments, boxDayStart('2026-11-30'))).toBeNull();
    expect(boxAt(segments, times.at(-1)!)).toBeNull();
  });

  it('(b) 창 끝이 박스 날 00:00 KST 와 같으면 창 끝 시각은 그 날 박스', () => {
    // 1시간봉 창: 11-29 06:00 KST ~ 11-30 00:00 KST (00:00~00:59 KST 마다 생기는 경우)
    const times = premiumTimes('2026-11-28T21:00:00Z', '2026-11-29T15:00:00Z', 3600);
    const end = times.at(-1)!;
    expect(end).toBe(boxDayStart('2026-11-30'));
    const range: BoxRange = { boxes: [box('2026-11-29', 1), box('2026-11-30', 2)], missingDates: [] };
    const { segments } = toBoxOverlay(range, times);

    expect(boxAt(segments, end)?.boxDate).toBe('2026-11-30');
    expect(boxAt(segments, end - 3600)?.boxDate).toBe('2026-11-29');
    expect(boxAt(segments, end + 1)).toBeNull();
  });
});
