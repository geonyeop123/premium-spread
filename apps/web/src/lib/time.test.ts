import { describe, expect, it } from 'vitest';
import {
  formatKstDateTime,
  KST_OFFSET_SEC,
  kstClock,
  kstDay,
  kstMonthDay,
  kstMonthOf,
  kstShort,
  toKstChartTime,
} from './time';

const epoch = (iso: string) => Date.parse(iso) / 1000;

describe('KST 시각', () => {
  it('차트 시각은 observedAt epoch 초에 KST 9시간을 더한 값이다', () => {
    expect(KST_OFFSET_SEC).toBe(32400);
    expect(toKstChartTime('2026-12-02T15:00:00Z')).toBe(epoch('2026-12-02T15:00:00Z') + 32400);
    expect(toKstChartTime('2026-12-03T00:00:00+09:00')).toBe(epoch('2026-12-02T15:00:00Z') + 32400);
  });

  it('kstDay 는 KST 자정을 넘으면 다음 날이다', () => {
    expect(kstDay(new Date('2026-12-01T14:59:59Z'))).toBe('2026-12-01');
    expect(kstDay(new Date('2026-12-01T15:00:00Z'))).toBe('2026-12-02');
  });

  it('kstMonthDay 는 MM/DD 다', () => {
    expect(kstMonthDay('2026-11-14T02:30:00Z')).toBe('11/14');
    // UTC 15시 이후는 KST 다음 날
    expect(kstMonthDay('2026-11-14T15:30:00Z')).toBe('11/15');
  });

  it('시각 표기는 시스템 시간대와 무관하다', () => {
    expect(kstClock('2026-12-15T01:12:30Z')).toBe('10:12:30');
    expect(kstShort('2026-12-15T01:12:30Z')).toBe('12/15 10:12');
    expect(formatKstDateTime('2026-01-31T15:00:00Z')).toBe('2026-02-01 00:00');
    expect(formatKstDateTime('2026-12-01T00:00:00.900Z')).toBe('2026-12-01 09:00');
    expect(formatKstDateTime(null)).toBe('—');
  });

  it('kstMonthOf 는 KST 달력 월이다', () => {
    expect(kstMonthOf(new Date('2026-01-31T14:59:59Z'))).toBe('2026-01');
    expect(kstMonthOf(new Date('2026-01-31T15:00:00Z'))).toBe('2026-02');
  });
});
