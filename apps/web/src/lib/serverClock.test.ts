import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { recordServerDate, resetServerClock, serverNow } from './serverClock';

const PC_NOW = Date.parse('2026-12-16T05:00:00.000Z');
const AHEAD_30S = 'Wed, 16 Dec 2026 05:00:30 GMT';

function response(status: number, headers: Record<string, string>): Pick<Response, 'status' | 'headers'> {
  return { status, headers: new Headers(headers) };
}

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'], now: PC_NOW });
  resetServerClock();
});

afterEach(() => {
  vi.useRealTimers();
});

describe('serverClock', () => {
  it('기록 전에는 브라우저 시계를 쓴다', () => {
    expect(serverNow()).toBe(PC_NOW);
  });

  it('Date 헤더로 서버 시각 차이를 기록한다', () => {
    recordServerDate(response(200, { Date: AHEAD_30S }));
    expect(serverNow()).toBe(PC_NOW + 30_000);

    vi.advanceTimersByTime(5_000);
    expect(serverNow()).toBe(PC_NOW + 35_000);
  });

  it.each([
    ['없으면', {}],
    ['깨졌으면', { Date: 'not-a-date' }],
  ])('Date 헤더가 %s 브라우저 시계로 돌아간다', (_label, headers) => {
    recordServerDate(response(200, { Date: AHEAD_30S }));
    recordServerDate(response(200, headers));
    expect(serverNow()).toBe(PC_NOW);
  });

  it('304 응답의 Date 로는 갱신하지 않는다', () => {
    recordServerDate(response(200, { Date: AHEAD_30S }));
    recordServerDate(response(304, { Date: 'Wed, 16 Dec 2026 04:00:00 GMT' }));
    expect(serverNow()).toBe(PC_NOW + 30_000);
  });

  it('캐시가 낸 응답(Age)의 Date 로는 갱신하지 않는다', () => {
    recordServerDate(response(200, { Date: AHEAD_30S }));
    recordServerDate(response(200, { Date: 'Wed, 16 Dec 2026 04:00:00 GMT', Age: '3600' }));
    expect(serverNow()).toBe(PC_NOW + 30_000);
  });
});
