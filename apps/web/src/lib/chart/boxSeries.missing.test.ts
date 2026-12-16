import { describe, expect, it } from 'vitest';
import type { UTCTimestamp } from 'lightweight-charts';
import type { Box, BoxRange } from '@/lib/box/boxApi';
import { boxDayStart, toBoxOverlay, type BoxLine } from './boxSeries';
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

function premiumTimesFromIso(isoTimes: string[]): UTCTimestamp[] {
  const rows: AggregationRow[] = isoTimes.map((observedAt) => ({ observedAt, close: 1, fxRate: 1400 }));
  return toPremiumSeries(rows).premium.map((p) => p.time);
}

/** fromIso 부터 toIso 까지(포함) stepSec 간격 김프 점 시각. */
function premiumTimes(fromIso: string, toIso: string, stepSec: number): UTCTimestamp[] {
  const iso: string[] = [];
  for (let s = epoch(fromIso); s <= epoch(toIso); s += stepSec) iso.push(new Date(s * 1000).toISOString());
  return premiumTimesFromIso(iso);
}

const T = 'transparent';
/** `[time, value | null, color | null]` — 결손 날 투명 점만 color 를 가진다. */
const cpts = (line: BoxLine) =>
  line.map((p) => [p.time, 'value' in p ? p.value : null, 'color' in p && p.color != null ? p.color : null]);

const full: BoxRange = {
  boxes: [box('2026-11-29', 1), box('2026-11-30', 2), box('2026-12-01', 3)],
  missingDates: [],
};
const withMissing: BoxRange = {
  boxes: [box('2026-11-29', 1), box('2026-12-01', 3)],
  missingDates: ['2026-11-30'],
};

const d29 = boxDayStart('2026-11-29');
const d30 = boxDayStart('2026-11-30');
const d01 = boxDayStart('2026-12-01');

describe('toBoxOverlay — 결손 날 (AC2, CR2)', () => {
  // 1시간봉: 11-29 00:00 KST ~ 12-01 12:00 KST
  const hourly = premiumTimes('2026-11-28T15:00:00Z', '2026-12-01T03:00:00Z', 3600);
  // 1분봉: 11-29 00:00 KST ~ 12-01 01:00 KST
  const minutely = premiumTimes('2026-11-28T15:00:00Z', '2026-11-30T16:00:00Z', 60);

  it('다섯 줄 모두 결손 날 00:00 KST 점이 transparent 값 점이고 값은 다음 박스 날(12-01) 값이다', () => {
    const { lines } = toBoxOverlay(withMissing, hourly);
    const next: Record<string, number> = { entry: 3, mid: 3.5, exit: 4, high: 5, low: 2 };
    for (const [key, line] of Object.entries(lines)) {
      expect(line.find((p) => p.time === d30)).toEqual({ time: d30, value: next[key], color: T });
    }
  });

  it('결손 없는 입력의 P30 줄과 결과가 다르다', () => {
    const missing = toBoxOverlay(withMissing, hourly).lines.entry;
    const complete = toBoxOverlay(full, hourly).lines.entry;
    expect(cpts(complete)).toEqual([
      [d29, 1, null],
      [d30, 2, null],
      [d01, 3, null],
      [hourly.at(-1)!, 3, null],
    ]);
    expect(cpts(missing)).not.toEqual(cpts(complete));
  });

  it('음영 구간(segments)에 결손 날이 없다', () => {
    const { segments } = toBoxOverlay(withMissing, hourly);
    expect(segments.map((s) => s.box.boxDate)).toEqual(['2026-11-29', '2026-12-01']);
    expect(segments[0]).toMatchObject({ from: d29, to: d30 });
    expect(segments.some((s) => s.box.boxDate === '2026-11-30')).toBe(false);
  });

  it.each([
    ['1시간봉', hourly],
    ['1분봉', minutely],
  ])('%s: 앞 박스 날(11-29) 시작 점과 결손 날 점 사이에 다른 점이 없다', (_, times) => {
    const { lines, lastIsMissing } = toBoxOverlay(withMissing, times);
    expect(cpts(lines.entry)).toEqual([
      [d29, 1, null],
      [d30, 3, T],
      [d01, 3, null],
      [times.at(-1)!, 3, null],
    ]);
    for (const line of Object.values(lines)) {
      const i = line.findIndex((p) => p.time === d29);
      expect(line[i + 1].time).toBe(d30);
    }
    expect(lastIsMissing).toBe(false);
  });

  it('결손 날이 창의 마지막 날이면 투명 점 값은 앞 박스 날 값이고 lastIsMissing 이다', () => {
    // 창: 11-29 00:00 KST ~ 11-30 12:00 KST, 12-01 결손은 창 뒤라 버려진다
    const times = premiumTimes('2026-11-28T15:00:00Z', '2026-11-30T03:00:00Z', 3600);
    const range: BoxRange = { boxes: [box('2026-11-29', 1)], missingDates: ['2026-11-30', '2026-12-01'] };
    const overlay = toBoxOverlay(range, times);
    expect(cpts(overlay.lines.entry)).toEqual([
      [d29, 1, null],
      [d30, 1, T],
    ]);
    expect(overlay.lines.low.at(-1)).toEqual({ time: d30, value: 0, color: T });
    expect(overlay.lastIsMissing).toBe(true);
  });
});

describe('toBoxOverlay — 결손 날 값 고르기·경계', () => {
  it('결손 날이 이어지면 둘 다 다음 박스 날 값이다', () => {
    const times = premiumTimes('2026-11-28T15:00:00Z', '2026-12-01T03:00:00Z', 3600);
    const range: BoxRange = {
      boxes: [box('2026-11-28', 9), box('2026-12-01', 3)],
      missingDates: ['2026-11-29', '2026-11-30'],
    };
    // 11-28 은 창 시작(11-29 00:00) 이전이라 버려지고 11-29(결손)가 창 시작으로 남는다
    expect(cpts(toBoxOverlay(range, times).lines.entry)).toEqual([
      [d29, 3, T],
      [d30, 3, T],
      [d01, 3, null],
      [times.at(-1)!, 3, null],
    ]);
  });

  it('창 시작으로 당긴 결손 날도 다음 박스 날 값의 투명 점이다', () => {
    // 창 시작 11-30 06:00 KST
    const times = premiumTimes('2026-11-29T21:00:00Z', '2026-12-01T03:00:00Z', 3600);
    const overlay = toBoxOverlay(withMissing, times);
    expect(cpts(overlay.lines.entry)).toEqual([
      [times[0], 3, T],
      [d01, 3, null],
      [times.at(-1)!, 3, null],
    ]);
    expect(overlay.segments.map((s) => s.box.boxDate)).toEqual(['2026-12-01']);
  });

  it('창 안에 박스 날이 하나도 없으면 결손 날은 whitespace 점이다', () => {
    const times = premiumTimes('2026-11-28T15:00:00Z', '2026-11-30T03:00:00Z', 3600);
    const overlay = toBoxOverlay({ boxes: [], missingDates: ['2026-11-29', '2026-11-30'] }, times);
    for (const line of Object.values(overlay.lines)) expect(line).toEqual([{ time: d29 }, { time: d30 }]);
    expect(overlay.segments).toEqual([]);
    expect(overlay.lastIsMissing).toBe(true);
  });

  it('창 뒤의 박스 날 값은 결손 날 값으로 쓰지 않는다', () => {
    // 창 끝 11-30 12:00 KST → 12-01 박스는 버려지고 11-30 결손은 앞 박스(11-29) 값
    const times = premiumTimes('2026-11-28T15:00:00Z', '2026-11-30T03:00:00Z', 3600);
    const overlay = toBoxOverlay(withMissing, times);
    expect(cpts(overlay.lines.entry)).toEqual([
      [d29, 1, null],
      [d30, 1, T],
    ]);
    expect(overlay.lastIsMissing).toBe(true);
  });

  it('결손이 없거나 김프 시각이 없으면 lastIsMissing 은 false 다', () => {
    const times = premiumTimes('2026-11-28T15:00:00Z', '2026-12-01T03:00:00Z', 3600);
    expect(toBoxOverlay(full, times).lastIsMissing).toBe(false);
    expect(toBoxOverlay(withMissing, []).lastIsMissing).toBe(false);
  });

  it('박스 날과 결손 날 사이에 김프 시각이 있어도 닫기 점을 두지 않는다', () => {
    const times = premiumTimesFromIso([
      '2026-11-29T00:00:00+09:00',
      '2026-11-29T23:00:00+09:00',
      '2026-11-30T00:00:00+09:00',
      '2026-11-30T06:00:00+09:00',
    ]);
    expect(times[1]).toBe(toKstChartTime('2026-11-29T23:00:00+09:00'));
    const overlay = toBoxOverlay({ boxes: [box('2026-11-29', 1)], missingDates: ['2026-11-30'] }, times);
    for (const line of Object.values(overlay.lines)) expect(line.map((p) => p.time)).toEqual([d29, d30]);
  });
});
