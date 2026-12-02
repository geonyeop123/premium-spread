import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { LogicalRangeChangeEventHandler, UTCTimestamp } from 'lightweight-charts';
import type { AggregationRow } from '@/lib/chart/premiumSeries';
import { toPremiumSeries } from '@/lib/chart/premiumSeries';
import { timeAnchor, toBoxOverlay } from '@/lib/chart/boxSeries';
import type { BoxChartData, BoxChartDeps } from '@/lib/box/boxChartData';
import { BoxChartSession } from '@/lib/box/boxChartSession';
import { bindHistoryTrigger, keepViewAfterPrepend, prependedCount } from './keepViewAfterPrepend';

type Range = { from: number; to: number };

/** setVisibleLogicalRange 를 받으면 그 범위를 구독자에게 알리는 가짜 timeScale. */
function fakeTimeScale(initial: Range | null = null) {
  let range = initial;
  const handlers = new Set<LogicalRangeChangeEventHandler>();
  /** 라이브러리가 범위 변경을 알린다(setData 뒤에도 알린다) */
  const notify = () => handlers.forEach((h) => h(range as Parameters<LogicalRangeChangeEventHandler>[0]));
  const set = vi.fn((next: Range) => {
    range = { ...next };
    notify();
  });
  return {
    set,
    setVisibleLogicalRange: set,
    notify,
    getVisibleLogicalRange: () => range,
    subscribeVisibleLogicalRangeChange: (h: LogicalRangeChangeEventHandler) => void handlers.add(h),
    unsubscribeVisibleLogicalRangeChange: (h: LogicalRangeChangeEventHandler) => void handlers.delete(h),
    handlerCount: () => handlers.size,
  };
}

describe('prependedCount — 앞에 생긴 점 수 (H9, AC5)', () => {
  it('이전 첫 시각보다 이른 점만 센다', () => {
    expect(prependedCount([3, 4, 5], [0, 1, 2, 3, 4, 5])).toBe(3);
  });

  it('앞이 그대로면(끝에만 붙어도) 0', () => {
    expect(prependedCount([3, 4, 5], [3, 4, 5])).toBe(0);
    expect(prependedCount([3, 4, 5], [3, 4, 5, 6])).toBe(0);
  });

  it('이전 점이 없으면 0', () => {
    expect(prependedCount([], [0, 1])).toBe(0);
  });
});

describe('keepViewAfterPrepend — 두 패널을 같이 N 만큼 민다 (H9, AC5)', () => {
  it('두 스케일 모두 {from+N, to+N} 을 1회씩 받는다', () => {
    const a = fakeTimeScale();
    const b = fakeTimeScale();
    keepViewAfterPrepend([a, b], { from: 2, to: 40 }, 3);
    expect(a.set).toHaveBeenCalledTimes(1);
    expect(a.set).toHaveBeenCalledWith({ from: 5, to: 43 });
    expect(b.set).toHaveBeenCalledTimes(1);
    expect(b.set).toHaveBeenCalledWith({ from: 5, to: 43 });
  });

  it('N = 0 이거나 이전 범위가 없으면 건드리지 않는다', () => {
    const a = fakeTimeScale();
    keepViewAfterPrepend([a], { from: 2, to: 40 }, 0);
    keepViewAfterPrepend([a], null, 3);
    expect(a.set).not.toHaveBeenCalled();
  });
});

describe('bindHistoryTrigger — 왼쪽 끝 트리거 (H8)', () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  it('from < 10 이면 300ms 뒤 한 번 부르고, 그 사이 이어진 알림은 하나로 묶는다', () => {
    const scale = fakeTimeScale();
    const onTrigger = vi.fn();
    bindHistoryTrigger(scale, onTrigger);
    scale.set({ from: 5, to: 50 });
    vi.advanceTimersByTime(200);
    scale.set({ from: 3, to: 48 });
    vi.advanceTimersByTime(299);
    expect(onTrigger).not.toHaveBeenCalled();
    vi.advanceTimersByTime(1);
    expect(onTrigger).toHaveBeenCalledTimes(1);
  });

  it('from ≥ 10 이면 부르지 않고, 대기 중인 트리거도 취소한다', () => {
    const scale = fakeTimeScale();
    const onTrigger = vi.fn();
    bindHistoryTrigger(scale, onTrigger);
    scale.set({ from: 5, to: 50 });
    scale.set({ from: 10, to: 55 });
    vi.advanceTimersByTime(1000);
    expect(onTrigger).not.toHaveBeenCalled();
  });

  it('해제하면 구독과 대기 중인 타이머를 정리한다', () => {
    const scale = fakeTimeScale();
    const onTrigger = vi.fn();
    const unbind = bindHistoryTrigger(scale, onTrigger);
    scale.set({ from: 0, to: 50 });
    unbind();
    vi.advanceTimersByTime(1000);
    expect(onTrigger).not.toHaveBeenCalled();
    expect(scale.handlerCount()).toBe(0);
  });
});

describe('연쇄 방지 — 첫 화면 맞춤 뒤 과거 조회는 정확히 1회 (조율 세션 승인 조건 1, AC5)', () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  const NOW = new Date('2026-12-02T05:37:12Z');
  const HOUR = 3_600_000;
  const hourly = (fromIso: string, count: number): AggregationRow[] =>
    Array.from({ length: count }, (_, i) => ({
      observedAt: new Date(Date.parse(fromIso) + i * HOUR).toISOString(),
      close: 1,
      fxRate: 1400,
    }));

  /** BoxChart 와 같은 패널 시각 합집합(김프 점 ∪ 박스선 점) */
  const panelTimes = (data: BoxChartData): number[] => {
    const times = toPremiumSeries(data.rows).premium.map((p) => p.time) as UTCTimestamp[];
    return timeAnchor(times, toBoxOverlay(data.range ?? { boxes: [], missingDates: [] }, times)).map((p) => p.time);
  };

  it('선조회 1회 뒤 범위가 from ≥ 10 으로 밀리고, 시간을 흘려도 더 조회하지 않는다', async () => {
    const recent = hourly('2026-11-02T05:00:00Z', 720);
    const fetchAggregation = vi.fn<BoxChartDeps['fetchAggregation']>((_i, from, to) =>
      Promise.resolve(
        to.getTime() === NOW.getTime() ? recent : hourly(from.toISOString(), (to.getTime() - from.getTime()) / HOUR),
      ),
    );
    const deps: BoxChartDeps = {
      fetchAggregation,
      fetchBoxRange: () => Promise.resolve({ boxes: [], missingDates: [] }),
    };
    const historyFetches = () => fetchAggregation.mock.calls.filter(([, , to]) => to.getTime() !== NOW.getTime());

    const session = new BoxChartSession(deps, () => NOW, '1h');
    const premium = fakeTimeScale();
    const fx = fakeTimeScale();
    await session.poll();
    let shownTimes = panelTimes(session.snapshot!);

    // BoxChart 그리기 effect 와 같은 순서: 그리기 전 범위를 읽고, setData(라이브러리가 아직 옛 범위를 알린다),
    // 앞에 생긴 점만큼 두 패널을 민다. 위치 유지가 실패하면 from < 10 이 남아 트리거가 이어진다(연쇄)
    const render = (data: BoxChartData) => {
      const before = premium.getVisibleLogicalRange();
      const times = panelTimes(data);
      premium.notify();
      keepViewAfterPrepend([premium, fx], before, prependedCount(shownTimes, times));
      shownTimes = times;
    };
    bindHistoryTrigger(premium, () => {
      void session.loadHistory().then((next) => next && render(next));
    });

    // 첫 화면 맞춤 → from ≈ 0
    premium.set({ from: 0, to: shownTimes.length - 1 });
    await vi.advanceTimersByTimeAsync(300);
    expect(historyFetches()).toHaveLength(1);
    expect(premium.getVisibleLogicalRange()).toEqual({ from: 720, to: 1439 });
    expect(fx.getVisibleLogicalRange()).toEqual({ from: 720, to: 1439 });

    await vi.advanceTimersByTimeAsync(10_000);
    expect(historyFetches()).toHaveLength(1);
  });
});
