import { describe, expect, it } from 'vitest';
import type { UTCTimestamp } from 'lightweight-charts';
import { entryLine } from './entryLine';

const T = [100, 160, 220] as UTCTimestamp[];

describe('entryLine — 내 진입 김프 가로선 점(#199 D7)', () => {
  it('김프 시각마다 같은 값 점 — 어느 구간을 보든 축 범위에 들어가고 시간축에 새 시각을 만들지 않는다', () => {
    expect(entryLine(1.3, T)).toEqual([
      { time: 100, value: 1.3 },
      { time: 160, value: 1.3 },
      { time: 220, value: 1.3 },
    ]);
  });

  it('진입 값이 없거나 유한수가 아니면 빈 선', () => {
    expect(entryLine(null, T)).toEqual([]);
    expect(entryLine(undefined, T)).toEqual([]);
    expect(entryLine(Number.NaN, T)).toEqual([]);
  });

  it('김프 시각이 없으면 빈 선', () => {
    expect(entryLine(1.3, [])).toEqual([]);
  });
});
