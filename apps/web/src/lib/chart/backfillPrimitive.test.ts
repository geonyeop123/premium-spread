import { describe, expect, it } from 'vitest';
import type { UTCTimestamp } from 'lightweight-charts';
import { backfillRects } from './backfillPrimitive';
import type { BackfillRun } from './premiumCandles';

const run = (from: number, to: number): BackfillRun => ({ from: from as UTCTimestamp, to: to as UTCTimestamp });

describe('backfillRects — 백필 구간 배경 사각형(#199 D6)', () => {
  const x = (t: number) => t * 2;

  it('구간마다 첫 봉 왼쪽 반 칸부터 끝 봉 오른쪽 반 칸까지', () => {
    expect(backfillRects([run(10, 20), run(30, 30)], x, 3)).toEqual([
      { left: 17, right: 43 },
      { left: 57, right: 63 },
    ]);
  });

  it('시각 좌표가 없는 구간은 건너뛴다', () => {
    const partial = (t: number) => (t === 30 ? null : t * 2);
    expect(backfillRects([run(10, 20), run(30, 40)], partial, 3)).toEqual([{ left: 17, right: 43 }]);
  });

  it('구간이 없으면 빈 목록', () => {
    expect(backfillRects([], x, 3)).toEqual([]);
  });
});
