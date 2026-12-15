import { describe, expect, it } from 'vitest';
import { isBackfillBucket } from './premiumCandles';

/** 백필 판정 경계(#199 D5): 분당 평균 표본 수 `count ÷ 버킷 분 수` 가 4 이하면 백필, 5 이상(4 초과)이면 실시간. */
describe('isBackfillBucket — 경계값 4 와 5', () => {
  it('1분봉 count 4 는 백필(분당 4)', () => expect(isBackfillBucket(4, 1)).toBe(true));
  it('1분봉 count 5 는 실시간(분당 5)', () => expect(isBackfillBucket(5, 1)).toBe(false));

  it('1시간봉 count 240 은 백필(분당 4.0)', () => expect(isBackfillBucket(240, 60)).toBe(true));
  it('1시간봉 count 241 은 실시간(분당 4.02)', () => expect(isBackfillBucket(241, 60)).toBe(false));
  it('1시간봉 count 300 은 실시간(분당 5)', () => expect(isBackfillBucket(300, 60)).toBe(false));

  it('1일봉 count 5760 은 백필(분당 4.0)', () => expect(isBackfillBucket(5760, 1440)).toBe(true));
  it('1일봉 count 5761 은 실시간', () => expect(isBackfillBucket(5761, 1440)).toBe(false));
  it('1일봉 count 7200 은 실시간(분당 5)', () => expect(isBackfillBucket(7200, 1440)).toBe(false));

  it('count 0 은 백필(분당 0 ≤ 4)', () => expect(isBackfillBucket(0, 60)).toBe(true));
  it('count 가 없으면(null·undefined) 판정 근거가 없어 백필로 보지 않는다', () => {
    expect(isBackfillBucket(null, 1)).toBe(false);
    expect(isBackfillBucket(undefined, 1)).toBe(false);
  });
});
