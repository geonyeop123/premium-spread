import { describe, expect, it } from 'vitest';
import { toLinePoints } from './linePoints';

const base = Date.parse('2026-12-15T00:01:00Z') / 1000 + 9 * 3600;

describe('toLinePoints', () => {
  it('시각 순으로 정렬하고 같은 초는 마지막 값을 쓴다', () => {
    const points = toLinePoints(
      [
        { at: '2026-12-15T00:02:00Z', v: 300 },
        { at: '2026-12-15T00:01:00Z', v: 100 },
        { at: '2026-12-15T00:02:00.500Z', v: 350 },
      ],
      (p) => p.at,
      (p) => p.v,
    );
    expect(points).toEqual([
      { time: base, value: 100 },
      { time: base + 60, value: 350 },
    ]);
    expect(Number.isInteger(points[0].time)).toBe(true);
  });

  it('같은 밀리초면 배열에서 뒤 항목이 이긴다', () => {
    const points = toLinePoints(
      [
        { at: '2026-12-15T00:01:00Z', v: 1 },
        { at: '2026-12-15T00:01:00Z', v: 2 },
      ],
      (p) => p.at,
      (p) => p.v,
    );
    expect(points).toEqual([{ time: base, value: 2 }]);
  });
});
