import { describe, expect, it } from 'vitest';
import type { UTCTimestamp } from 'lightweight-charts';
import type { Box } from '@/lib/box/boxApi';
import type { BoxSegment } from './boxSeries';
import { withAlpha, zoneRects } from './boxZonesPrimitive';

describe('withAlpha — 토큰 색을 불투명도 있는 rgba 로', () => {
  it('6자리·3자리 hex', () => {
    expect(withAlpha('#008f75', 0.12)).toBe('rgba(0, 143, 117, 0.12)');
    expect(withAlpha('#D9591A', 0.12)).toBe('rgba(217, 89, 26, 0.12)');
    expect(withAlpha('#abc', 0.5)).toBe('rgba(170, 187, 204, 0.5)');
  });

  it('8자리·4자리 hex 는 원래 알파를 버리고 새 알파를 쓴다', () => {
    expect(withAlpha('#008f7580', 0.12)).toBe('rgba(0, 143, 117, 0.12)');
    expect(withAlpha('#abcd', 0.12)).toBe('rgba(170, 187, 204, 0.12)');
  });

  it('rgb()·rgba() 와 앞뒤 공백', () => {
    expect(withAlpha('rgb(1, 2, 3)', 0.12)).toBe('rgba(1, 2, 3, 0.12)');
    expect(withAlpha(' rgba(1,2,3,0.5) ', 0.12)).toBe('rgba(1, 2, 3, 0.12)');
    expect(withAlpha('rgb(1 2 3)', 0.12)).toBe('rgba(1, 2, 3, 0.12)');
  });

  it('해석할 수 없는 색이면 null (그리는 쪽이 globalAlpha 로 대신한다)', () => {
    expect(withAlpha('oklch(0.6 0.1 170)', 0.12)).toBeNull();
    expect(withAlpha('', 0.12)).toBeNull();
    expect(withAlpha('#12', 0.12)).toBeNull();
    expect(withAlpha('#ggg', 0.12)).toBeNull();
  });
});

function box(entry: number, exit: number): Box {
  return {
    boxDate: '2026-12-01',
    windowFrom: '2026-10-31T15:00:00Z',
    windowTo: '2026-11-30T15:00:00Z',
    entry: { percentile: 0.3, value: entry },
    mid: { percentile: 0.5, value: (entry + exit) / 2 },
    exit: { percentile: 0.8, value: exit },
    high: exit + 1,
    low: entry - 1,
    sampleCount: 43000,
    expectedCount: 43200,
    computedAt: '2026-11-30T15:05:00Z',
  };
}

const seg = (from: number, to: number, b: Box, toInclusive = false): BoxSegment => ({
  from: from as UTCTimestamp,
  to: to as UTCTimestamp,
  box: b,
  toInclusive,
});

describe('zoneRects — 구간별 진입·정리 음영 사각형', () => {
  const x = (t: number) => t * 2;
  const y = (p: number) => 100 - p * 10;

  it('구간마다 x 는 시작·끝 시각 좌표, 진입은 y(P30) 아래, 정리는 y(P80) 위', () => {
    expect(zoneRects([seg(10, 20, box(1, 3)), seg(20, 30, box(2, 4), true)], x, y)).toEqual([
      { left: 20, right: 40, entryTop: 90, exitBottom: 70 },
      { left: 40, right: 60, entryTop: 80, exitBottom: 60 },
    ]);
  });

  it('폭 0 구간(to <= from)은 건너뛴다', () => {
    expect(zoneRects([seg(20, 20, box(1, 3), true)], x, y)).toEqual([]);
  });

  it('시각 좌표가 없으면 그 구간을 건너뛴다', () => {
    const partial = (t: number) => (t === 30 ? null : t * 2);
    expect(zoneRects([seg(10, 20, box(1, 3)), seg(20, 30, box(1, 3))], partial, y)).toEqual([
      { left: 20, right: 40, entryTop: 90, exitBottom: 70 },
    ]);
  });

  it('가격 좌표가 없으면 그 쪽 음영만 null', () => {
    const noEntry = (p: number) => (p === 1 ? null : 100 - p * 10);
    expect(zoneRects([seg(10, 20, box(1, 3))], x, noEntry)).toEqual([
      { left: 20, right: 40, entryTop: null, exitBottom: 70 },
    ]);
  });

  it('P30·P80 토글을 끄면 그 쪽 음영이 null 이다(#199 D2)', () => {
    const segments = [seg(10, 20, box(1, 3)), seg(20, 30, box(2, 4))];
    expect(zoneRects(segments, x, y, { entry: false, exit: true })).toEqual([
      { left: 20, right: 40, entryTop: null, exitBottom: 70 },
      { left: 40, right: 60, entryTop: null, exitBottom: 60 },
    ]);
    expect(zoneRects(segments, x, y, { entry: true, exit: false }).map((r) => r.exitBottom)).toEqual([null, null]);
  });

  it('halfBar 를 주면 구간이 봉 경계(반 칸 왼쪽)에서 시작하고 끝난다 — 1일봉에서 D일 봉 전체가 D일 박스 음영 위에 놓인다', () => {
    expect(zoneRects([seg(10, 20, box(1, 3)), seg(20, 30, box(2, 4), true)], x, y, { entry: true, exit: true }, 5)).toEqual([
      { left: 15, right: 35, entryTop: 90, exitBottom: 70 },
      { left: 35, right: 65, entryTop: 80, exitBottom: 60 },
    ]);
  });

  it('halfBar 를 주면 창 끝 폭 0 구간(마지막 날 봉 하나)도 봉 한 칸으로 그린다', () => {
    expect(zoneRects([seg(20, 20, box(1, 3), true)], x, y, { entry: true, exit: true }, 5)).toEqual([
      { left: 35, right: 45, entryTop: 90, exitBottom: 70 },
    ]);
  });
});
