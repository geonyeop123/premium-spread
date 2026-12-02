import { describe, expect, it, vi } from 'vitest';
import type { AggregationRow } from '@/lib/chart/premiumSeries';
import type { BoxRange } from './boxApi';
import type { BoxChartDeps, BoxInterval } from './boxChartData';
import { BoxChartSession } from './boxChartSession';

const NOW = new Date('2026-12-02T05:37:12Z');
const row = (iso: string, close = 1): AggregationRow => ({ observedAt: iso, close, fxRate: 1400 });
const EMPTY: BoxRange = { boxes: [], missingDates: [] };

interface Deferred<T> {
  promise: Promise<T>;
  resolve(value: T): void;
  reject(reason: unknown): void;
}

function deferred<T>(): Deferred<T> {
  let resolve!: (value: T) => void;
  let reject!: (reason: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

/**
 * 가짜 deps. `to` 가 지금이면 폴링(최근 행), 아니면 과거 조회다. 과거 응답은 `history` 큐에서 하나씩 꺼낸다 —
 * 행 배열이면 바로, Deferred 면 테스트가 풀 때까지 기다린다.
 */
function fakeDeps(recent: AggregationRow[]) {
  const history: Array<AggregationRow[] | Error | Deferred<AggregationRow[]>> = [];
  const fetchAggregation = vi.fn<BoxChartDeps['fetchAggregation']>((_interval, _from, to) => {
    if (to.getTime() === NOW.getTime()) return Promise.resolve(recent);
    const next = history.shift();
    if (next == null) throw new Error('unexpected history fetch');
    if (next instanceof Error) return Promise.reject(next);
    return Array.isArray(next) ? Promise.resolve(next) : next.promise;
  });
  const fetchBoxRange = vi.fn<BoxChartDeps['fetchBoxRange']>(() => Promise.resolve(EMPTY));
  const historyCalls = () => fetchAggregation.mock.calls.filter(([, , to]) => to.getTime() !== NOW.getTime());
  return { deps: { fetchAggregation, fetchBoxRange }, history, historyCalls };
}

async function started(recent: AggregationRow[], interval: BoxInterval = '1h') {
  const fake = fakeDeps(recent);
  const session = new BoxChartSession(fake.deps, () => NOW, interval);
  await session.poll();
  return { session, ...fake };
}

const RECENT = [row('2026-11-02T05:00:00Z'), row('2026-12-02T05:00:00Z')];

describe('BoxChartSession — 과거 조회 가드 (H7, AC4)', () => {
  it('(a) 집계 0행으로 끝난 뒤에는 다시 트리거해도 fetch 하지 않는다', async () => {
    const { session, history, historyCalls } = await started(RECENT);
    history.push([]);
    await session.loadHistory();
    expect(session.snapshot?.historyEnd).toBe(true);

    expect(await session.loadHistory()).toBeNull();
    expect(historyCalls()).toHaveLength(1);
  });

  it('(b) 과거 조회가 진행 중이면 두 번째 트리거는 fetch 없이 null', async () => {
    const { session, history, historyCalls } = await started(RECENT);
    const pending = deferred<AggregationRow[]>();
    history.push(pending);

    const first = session.loadHistory();
    expect(session.historyLoading).toBe(true);
    expect(await session.loadHistory()).toBeNull();

    pending.resolve([row('2026-10-03T05:00:00Z')]);
    expect((await first)?.rows[0]).toEqual(row('2026-10-03T05:00:00Z'));
    expect(session.historyLoading).toBe(false);
    expect(historyCalls()).toHaveLength(1);
  });

  it('(c) 과거 조회 중 간격을 바꾸면 늦게 온 응답은 버린다', async () => {
    const { session, history } = await started(RECENT);
    const pending = deferred<AggregationRow[]>();
    history.push(pending);

    const result = session.loadHistory();
    session.switchInterval('1m');
    pending.resolve([row('2026-10-03T05:00:00Z')]);

    expect(await result).toBeNull();
    expect(session.snapshot).toBeNull();
    expect(session.historyLoading).toBe(false);
  });

  it('(d) 과거 조회 중 시작한 폴링은 그 뒤에 돌아 과거 첫 행을 지킨다', async () => {
    const { session, history, deps } = await started(RECENT);
    const pending = deferred<AggregationRow[]>();
    history.push(pending);

    const historyDone = session.loadHistory();
    const polled = session.poll();
    await new Promise((resolve) => setTimeout(resolve, 0));
    expect(deps.fetchAggregation).toHaveBeenCalledTimes(2); // 첫 폴링 + 과거 — 두 번째 폴링은 아직 대기

    pending.resolve([row('2026-10-03T05:00:00Z')]);
    await historyDone;
    const result = await polled;
    expect(result.rows[0]).toEqual(row('2026-10-03T05:00:00Z'));
    expect(session.snapshot?.rows[0]).toEqual(row('2026-10-03T05:00:00Z'));
    expect(session.snapshot?.historyLoaded).toBe(true);
  });

  it('(e) 과거 조회가 실패하면 historyError, 다음 트리거는 같은 구간을 다시 받는다', async () => {
    const { session, history, historyCalls } = await started(RECENT);
    history.push(new Error('boom'), [row('2026-10-03T05:00:00Z')]);

    await session.loadHistory();
    expect(session.snapshot?.historyError).toBe(true);
    expect(session.snapshot?.rows).toEqual(RECENT);

    await session.loadHistory();
    const [first, second] = historyCalls();
    expect(second.slice(1)).toEqual(first.slice(1));
    expect(session.snapshot?.historyError).toBe(false);
    expect(session.snapshot?.rows[0]).toEqual(row('2026-10-03T05:00:00Z'));
  });

  it('간격을 바꾸면 이전 간격의 대기 작업은 fetch 없이 끝나고 새 간격 폴링이 기다리지 않는다', async () => {
    const { session, history, deps } = await started(RECENT);
    history.push(deferred<AggregationRow[]>());
    void session.loadHistory();
    const stalePoll = session.poll();
    session.switchInterval('1m');

    const fresh = await session.poll(); // 과거 조회(pending)가 끝나기 전에 돈다
    expect(fresh.windowFrom).toBe('2026-12-01T05:37:00.000Z');
    await expect(stalePoll).rejects.toThrow('stale');
    // 첫 폴링 + 1분봉 폴링뿐 — 전환 전에 줄을 선 과거 조회·폴링은 차례가 와도 fetch 하지 않는다
    expect(deps.fetchAggregation.mock.calls.map(([interval]) => interval)).toEqual(['1h', '1m']);
    expect(history).toHaveLength(1); // 과거 응답(pending)을 꺼내지 않았다
    expect(session.snapshot?.windowFrom).toBe('2026-12-01T05:37:00.000Z');
  });

  it('(f) 간격을 바꾸면 그 간격의 과거 상태를 새로 시작한다', async () => {
    const { session, history, historyCalls } = await started(RECENT);
    history.push([row('2026-10-03T05:00:00Z')], []);
    await session.loadHistory();
    await session.loadHistory();
    expect(session.snapshot).toMatchObject({ historyLoaded: true, historyEnd: true });

    session.switchInterval('1m');
    await session.poll();
    expect(session.snapshot).toMatchObject({
      windowFrom: '2026-12-01T05:37:00.000Z',
      historyLoaded: false,
      historyEnd: false,
      historyError: false,
    });
    expect(session.snapshot?.rows).toEqual(RECENT.filter((r) => r.observedAt >= '2026-12-01T05:37:00Z'));

    history.push([row('2026-11-30T06:00:00Z')]);
    await session.loadHistory();
    expect(historyCalls().at(-1)).toEqual(['1m', new Date('2026-11-30T05:37:00Z'), new Date('2026-12-01T05:37:00Z')]);
  });
});
