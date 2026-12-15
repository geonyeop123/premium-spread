import { describe, expect, it } from 'vitest';
import { positionText } from './boxTiles';

describe('positionText', () => {
  it('세 종류 문구', () => {
    expect(positionText({ kind: 'WITHIN', percentile: 38 })).toBe('약 P38');
    expect(positionText({ kind: 'ABOVE_HIGH', percentile: null })).toBe('30일 최고 위');
    expect(positionText({ kind: 'BELOW_LOW', percentile: null })).toBe('30일 최저 아래');
  });

  it('박스 안인데 백분위가 없으면 —', () => {
    expect(positionText({ kind: 'WITHIN', percentile: null })).toBe('—');
  });
});
