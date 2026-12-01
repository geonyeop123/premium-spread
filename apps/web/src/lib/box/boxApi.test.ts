import { afterEach, describe, expect, it, vi } from 'vitest';
import { fetchBoxRange, fetchTodayBox, kstBoxDateRange, kstDate } from './boxApi';

const d = (iso: string) => new Date(iso);

describe('kstDate', () => {
  it('UTC 15:00 부터는 KST 다음 날이다', () => {
    expect(kstDate(d('2026-12-01T14:59:59Z'))).toBe('2026-12-01');
    expect(kstDate(d('2026-12-01T15:00:00Z'))).toBe('2026-12-02');
  });
});

describe('kstBoxDateRange', () => {
  it('24시간 창(KST 10:00~10:00)은 2일 구간', () => {
    expect(kstBoxDateRange(d('2026-12-01T01:00:00Z'), d('2026-12-02T01:00:00Z'))).toEqual({
      from: '2026-12-01',
      to: '2026-12-03',
    });
  });

  it('KST 자정을 넘기는 창은 KST 날짜로 센다 (UTC 날짜면 11-30~12-02 가 나온다)', () => {
    expect(kstBoxDateRange(d('2026-11-30T16:00:00Z'), d('2026-12-01T16:00:00Z'))).toEqual({
      from: '2026-12-01',
      to: '2026-12-03',
    });
  });

  it('30일 창은 31일 구간', () => {
    const { from, to } = kstBoxDateRange(d('2026-11-02T01:00:00Z'), d('2026-12-02T01:00:00Z'));
    expect({ from, to }).toEqual({ from: '2026-11-02', to: '2026-12-03' });
    const days = (Date.parse(`${to}T00:00:00Z`) - Date.parse(`${from}T00:00:00Z`)) / 86_400_000;
    expect(days).toBe(31);
  });

  it('월말·연말 경계에서 +1일이 넘어간다', () => {
    expect(kstBoxDateRange(d('2026-12-30T20:00:00Z'), d('2026-12-31T00:00:00Z'))).toEqual({
      from: '2026-12-31',
      to: '2027-01-01',
    });
  });

  it('시스템 시간대와 무관하다 (epoch + UTC 필드만 사용)', () => {
    const before = process.env.TZ;
    const run = () => kstBoxDateRange(d('2026-11-30T16:00:00Z'), d('2026-12-01T16:00:00Z'));
    const expected = { from: '2026-12-01', to: '2026-12-03' };
    try {
      for (const tz of ['UTC', 'Asia/Seoul', 'America/Los_Angeles']) {
        process.env.TZ = tz;
        expect(run()).toEqual(expected);
      }
    } finally {
      if (before === undefined) delete process.env.TZ;
      else process.env.TZ = before;
    }
  });
});

describe('fetch', () => {
  afterEach(() => vi.unstubAllGlobals());

  it('fetchBoxRange 와 fetchTodayBox 는 정해진 경로로 요청한다', async () => {
    const fetchMock = vi
      .fn()
      .mockImplementation(async () => new Response('{"boxes":[],"missingDates":[]}', { status: 200 }));
    vi.stubGlobal('fetch', fetchMock);

    await expect(fetchBoxRange('BTC', '2026-12-01', '2026-12-03')).resolves.toEqual({
      boxes: [],
      missingDates: [],
    });
    await fetchTodayBox('BTC');

    expect(fetchMock.mock.calls[0][0]).toMatch(/\/premiums\/box\/BTC\?from=2026-12-01&to=2026-12-03$/);
    expect(fetchMock.mock.calls[1][0]).toMatch(/\/premiums\/box\/BTC\/today$/);
  });
});
