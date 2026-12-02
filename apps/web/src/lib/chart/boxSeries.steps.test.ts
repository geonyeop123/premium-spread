import { describe, expect, it } from 'vitest';
import type { UTCTimestamp } from 'lightweight-charts';
import type { Box, BoxRange } from '@/lib/box/boxApi';
import { boxDayStart, toBoxOverlay, type BoxLine, type BoxOverlay } from './boxSeries';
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

/** fromIso 부터 toIso 까지(포함) stepSec 간격 집계 행 → 김프 점 시각. */
function premiumTimes(fromIso: string, toIso: string, stepSec: number): UTCTimestamp[] {
  const rows: AggregationRow[] = [];
  for (let s = epoch(fromIso); s <= epoch(toIso); s += stepSec) {
    rows.push({ observedAt: new Date(s * 1000).toISOString(), close: 1, fxRate: 1400 });
  }
  return toPremiumSeries(rows).premium.map((p) => p.time);
}

const pts = (line: BoxLine) => line.map((p) => [p.time, 'value' in p ? p.value : null]);

function assertStrictlyAscending(overlay: BoxOverlay) {
  for (const line of Object.values(overlay.lines)) {
    for (let i = 1; i < line.length; i++) expect(line[i].time).toBeGreaterThan(line[i - 1].time);
  }
}

describe('toBoxOverlay — 계단선 (AC1)', () => {
  // 창: 11-30 06:00 KST(= 11-29 21:00Z) ~ 12-01 12:00 KST(= 12-01 03:00Z), 1시간봉
  const times = premiumTimes('2026-11-29T21:00:00Z', '2026-12-01T03:00:00Z', 3600);
  const start = times[0];
  const end = times.at(-1)!;
  const range: BoxRange = {
    boxes: [box('2026-11-30', 1), box('2026-12-01', 2), box('2026-12-02', 9)],
    missingDates: [],
  };

  it('경계 시각은 같은 순간의 김프 점 시각과 같다(epoch 초 + 32400)', () => {
    const premiumMidnight = toPremiumSeries([{ observedAt: '2026-11-30T15:00:00Z', close: 1, fxRate: 1400 }]).premium[0]
      .time;
    expect(boxDayStart('2026-12-01')).toBe(premiumMidnight);
    expect(boxDayStart('2026-12-01')).toBe(epoch('2026-11-30T15:00:00Z') + 32400);
  });

  it('P30 줄은 [창 시작(11-30 값), 12-01 00:00(12-01 값), 창 끝(12-01 값)]', () => {
    const { lines } = toBoxOverlay(range, times);
    expect(start).toBe(epoch('2026-11-29T21:00:00Z') + 32400);
    expect(end).toBe(epoch('2026-12-01T03:00:00Z') + 32400);
    expect(pts(lines.entry)).toEqual([
      [start, 1],
      [boxDayStart('2026-12-01'), 2],
      [end, 2],
    ]);
  });

  it('P50·P80·최고·최저 줄도 같은 시각에 각 값이다', () => {
    const { lines } = toBoxOverlay(range, times);
    const at = [start, boxDayStart('2026-12-01'), end];
    expect(pts(lines.mid)).toEqual([
      [at[0], 1.5],
      [at[1], 2.5],
      [at[2], 2.5],
    ]);
    expect(pts(lines.exit)).toEqual([
      [at[0], 2],
      [at[1], 3],
      [at[2], 3],
    ]);
    expect(pts(lines.high)).toEqual([
      [at[0], 3],
      [at[1], 4],
      [at[2], 4],
    ]);
    expect(pts(lines.low)).toEqual([
      [at[0], 0],
      [at[1], 1],
      [at[2], 1],
    ]);
  });

  it('창 끝보다 늦은 날(12-02)은 점이 없다', () => {
    const { lines } = toBoxOverlay(range, times);
    for (const line of Object.values(lines)) {
      expect(line.every((p) => p.time <= end)).toBe(true);
      expect(line.some((p) => 'value' in p && p.value >= 8)).toBe(false);
    }
  });

  it('창 시작보다 이른 날은 마지막 하나만 창 시작으로 당겨 남는다', () => {
    const early: BoxRange = { boxes: [box('2026-11-28', 5), box('2026-11-29', 6), ...range.boxes], missingDates: [] };
    const { lines } = toBoxOverlay(early, times);
    // 11-28·11-29 는 창 시작 전이고 11-30 00:00 도 창 시작(06:00) 전 → 마지막(11-30)만 창 시작으로
    expect(pts(lines.entry)).toEqual([
      [start, 1],
      [boxDayStart('2026-12-01'), 2],
      [end, 2],
    ]);
  });

  it('구간(segments)은 박스 날마다 [그 날 시각, 다음 날 시각 또는 창 끝)', () => {
    const { segments } = toBoxOverlay(range, times);
    expect(segments.map((s) => [s.from, s.to, s.box.boxDate])).toEqual([
      [start, boxDayStart('2026-12-01'), '2026-11-30'],
      [boxDayStart('2026-12-01'), end, '2026-12-01'],
    ]);
  });

  it('김프 시각이 없으면 빈 결과', () => {
    const overlay = toBoxOverlay(range, []);
    expect(Object.values(overlay.lines).every((l) => l.length === 0)).toBe(true);
    expect(overlay.segments).toEqual([]);
  });
});

describe('toBoxOverlay — 시각 충돌 방지', () => {
  it('박스 날 시작이 창 끝과 같으면 점은 하나뿐이고 창 끝 점을 덧붙이지 않는다', () => {
    // 창: 11-30 12:00 KST ~ 12-01 00:00 KST
    const times = premiumTimes('2026-11-30T03:00:00Z', '2026-11-30T15:00:00Z', 3600);
    const end = times.at(-1)!;
    expect(end).toBe(boxDayStart('2026-12-01'));
    const overlay = toBoxOverlay({ boxes: [box('2026-11-30', 1), box('2026-12-01', 2)], missingDates: [] }, times);

    expect(pts(overlay.lines.entry)).toEqual([
      [times[0], 1],
      [end, 2],
    ]);
    assertStrictlyAscending(overlay);
    // 12-01 은 창의 마지막 날이라 폭 0 이어도 `[end, end]` 포함 구간으로 남는다(창 끝 툴팁). 음영은 소비자가 건너뛴다
    expect(overlay.segments.map((s) => [s.from, s.to, s.box.boxDate, s.toInclusive])).toEqual([
      [times[0], end, '2026-11-30', false],
      [end, end, '2026-12-01', true],
    ]);
  });

  it('박스 날 시작이 창 시작과 같으면 당긴 점과 겹치지 않는다', () => {
    const times = premiumTimes('2026-11-30T15:00:00Z', '2026-12-01T03:00:00Z', 3600);
    expect(times[0]).toBe(boxDayStart('2026-12-01'));
    const overlay = toBoxOverlay({ boxes: [box('2026-11-30', 1), box('2026-12-01', 2)], missingDates: [] }, times);

    expect(pts(overlay.lines.entry)).toEqual([
      [times[0], 2],
      [times.at(-1)!, 2],
    ]);
    assertStrictlyAscending(overlay);
  });

  it('김프 점이 하나뿐인 창(시작 = 끝)에서도 점은 하나다', () => {
    const times = premiumTimes('2026-11-30T03:00:00Z', '2026-11-30T03:00:00Z', 3600);
    const overlay = toBoxOverlay({ boxes: [box('2026-11-30', 1)], missingDates: [] }, times);
    expect(pts(overlay.lines.entry)).toEqual([[times[0], 1]]);
    expect(overlay.segments.map((s) => [s.from, s.to, s.toInclusive])).toEqual([[times[0], times[0], true]]);
  });

  it('박스·결손 날 조합을 훑어도 모든 줄이 시각 오름차순·중복 없음', () => {
    const dates = ['2026-11-28', '2026-11-29', '2026-11-30', '2026-12-01', '2026-12-02'];
    const windows: [string, string, number][] = [
      ['2026-11-28T15:00:00Z', '2026-12-01T15:00:00Z', 3600], // 자정 ~ 자정
      ['2026-11-28T21:00:00Z', '2026-12-01T03:00:00Z', 3600], // 06:00 ~ 12:00
      ['2026-11-29T14:00:00Z', '2026-11-30T16:00:00Z', 60], // 1분봉
      ['2026-11-29T15:00:00Z', '2026-11-29T15:00:00Z', 60], // 점 하나
    ];
    for (const [from, to, step] of windows) {
      const times = premiumTimes(from, to, step);
      for (let mask = 0; mask < 1 << dates.length; mask++) {
        const boxes = dates.filter((_, i) => mask & (1 << i)).map((d, i) => box(d, i));
        const missingDates = dates.filter((_, i) => !(mask & (1 << i)));
        const overlay = toBoxOverlay({ boxes, missingDates }, times);
        assertStrictlyAscending(overlay);
        for (const s of overlay.segments) expect(s.to > s.from || s.toInclusive).toBe(true);
        // 포함 구간은 마지막 하나뿐이다
        expect(overlay.segments.filter((s) => s.toInclusive).length).toBeLessThanOrEqual(1);
        if (overlay.segments.some((s) => s.toInclusive)) expect(overlay.segments.at(-1)!.toInclusive).toBe(true);
      }
    }
  });
});
