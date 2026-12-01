import { describe, expect, it } from 'vitest';
import type { UTCTimestamp } from 'lightweight-charts';
import type { Box, BoxRange } from '@/lib/box/boxApi';
import { boxDayStart, toBoxOverlay, type BoxLine } from './boxSeries';
import { toPremiumSeries, type AggregationRow } from './premiumSeries';
import { toKstChartTime } from './time';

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

const pts = (line: BoxLine) => line.map((p) => [p.time, 'value' in p ? p.value : null]);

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

describe('toBoxOverlay — 결손 날 (AC2)', () => {
  // 1시간봉: 11-29 00:00 KST ~ 12-01 12:00 KST
  const hourly = premiumTimes('2026-11-28T15:00:00Z', '2026-12-01T03:00:00Z', 3600);
  // 1분봉: 11-29 00:00 KST ~ 12-01 01:00 KST
  const minutely = premiumTimes('2026-11-28T15:00:00Z', '2026-11-30T16:00:00Z', 60);

  it('다섯 줄 모두 결손 날 00:00 KST 점이 값 없는 whitespace 점이다', () => {
    const { lines } = toBoxOverlay(withMissing, hourly);
    for (const line of Object.values(lines)) {
      const at = line.find((p) => p.time === d30);
      expect(at).toEqual({ time: d30 });
    }
  });

  it('결손 없는 입력의 P30 줄과 결과가 다르다', () => {
    const missing = toBoxOverlay(withMissing, hourly).lines.entry;
    const complete = toBoxOverlay(full, hourly).lines.entry;
    expect(pts(complete)).toEqual([
      [d29, 1],
      [d30, 2],
      [d01, 3],
      [hourly.at(-1)!, 3],
    ]);
    expect(pts(missing)).not.toEqual(pts(complete));
  });

  it('음영 구간(segments)에 결손 날이 없다', () => {
    const { segments } = toBoxOverlay(withMissing, hourly);
    expect(segments.map((s) => s.box.boxDate)).toEqual(['2026-11-29', '2026-12-01']);
    expect(segments[0]).toMatchObject({ from: d29, to: d30 });
    expect(segments.some((s) => s.box.boxDate === '2026-11-30')).toBe(false);
  });

  it('(I2a) 1시간봉: 결손 앞 박스 날은 그 날 마지막 김프 시각 11-29 23:00 KST 에 같은 값 점으로 닫힌다', () => {
    const close = toKstChartTime('2026-11-29T23:00:00+09:00');
    expect(hourly).toContain(close);
    expect(pts(toBoxOverlay(withMissing, hourly).lines.entry)).toEqual([
      [d29, 1],
      [close, 1],
      [d30, null],
      [d01, 3],
      [hourly.at(-1)!, 3],
    ]);
  });

  it('(I2a) 1분봉: 닫기 점은 11-29 23:59 KST, 11-30 00:00 KST 는 whitespace', () => {
    const close = toKstChartTime('2026-11-29T23:59:00+09:00');
    expect(minutely).toContain(close);
    const { lines } = toBoxOverlay(withMissing, minutely);
    expect(pts(lines.entry)).toEqual([
      [d29, 1],
      [close, 1],
      [d30, null],
      [d01, 3],
      [minutely.at(-1)!, 3],
    ]);
    expect(lines.entry.find((p) => p.time === d30)).toEqual({ time: d30 });
    // 다섯 줄 모두 같은 닫기 점
    for (const line of Object.values(lines)) expect(line.some((p) => p.time === close && 'value' in p)).toBe(true);
  });
});

describe('toBoxOverlay — 결손 날 시각 충돌 방지', () => {
  it('박스 날과 결손 날 사이에 김프 시각이 없으면 닫기 점을 두지 않는다', () => {
    const times = premiumTimesFromIso([
      '2026-11-29T00:00:00+09:00',
      '2026-11-30T00:00:00+09:00',
      '2026-11-30T06:00:00+09:00',
    ]);
    const overlay = toBoxOverlay({ boxes: [box('2026-11-29', 1)], missingDates: ['2026-11-30'] }, times);
    expect(pts(overlay.lines.entry)).toEqual([
      [d29, 1],
      [d30, null],
    ]);
  });

  it('창 시작으로 당긴 박스 날 뒤 결손 날 사이에 김프 시각이 창 시작뿐이면 닫기 점을 두지 않는다', () => {
    // 창 시작 11-29 23:00 KST → 11-29 박스는 23:00 으로 당겨지고 (23:00, 00:00) 사이 김프 시각이 없다
    const times = premiumTimes('2026-11-29T14:00:00Z', '2026-11-30T03:00:00Z', 3600);
    const overlay = toBoxOverlay({ boxes: [box('2026-11-29', 1)], missingDates: ['2026-11-30'] }, times);
    expect(pts(overlay.lines.entry)).toEqual([
      [times[0], 1],
      [d30, null],
    ]);
  });

  it('창 시작으로 당긴 박스 날 뒤에 김프 시각이 있으면 닫기 점은 창 시작보다 뒤다', () => {
    // 창 시작 11-29 22:00 KST → 닫기 점 23:00
    const times = premiumTimes('2026-11-29T13:00:00Z', '2026-11-30T03:00:00Z', 3600);
    const overlay = toBoxOverlay({ boxes: [box('2026-11-29', 1)], missingDates: ['2026-11-30'] }, times);
    expect(pts(overlay.lines.entry)).toEqual([
      [times[0], 1],
      [toKstChartTime('2026-11-29T23:00:00+09:00'), 1],
      [d30, null],
    ]);
  });

  it('마지막 날이 결손이면 창 끝 점을 덧붙이지 않는다', () => {
    const times = premiumTimes('2026-11-28T15:00:00Z', '2026-11-30T03:00:00Z', 3600);
    const overlay = toBoxOverlay({ boxes: [box('2026-11-29', 1)], missingDates: ['2026-11-30'] }, times);
    expect(overlay.lines.entry.at(-1)).toEqual({ time: d30 });
  });
});
