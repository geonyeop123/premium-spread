import { act, render, renderHook, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { UTCTimestamp } from 'lightweight-charts';
import { ChartPanelState } from '@/components/chart/ChartPanelState';
import { toBoxOverlay } from '@/lib/chart/boxSeries';
import { usePolling } from '@/lib/usePolling';
import { boxChartView, boxLegend } from './boxChartStates';
import type { BoxChartData } from './boxChartData';

const TIMES = [1_700_000_000, 1_700_086_400] as UTCTimestamp[];

describe('박스 0건 overlay·legend', () => {
  it('boxes: [] 면 다섯 줄이 모두 비고 음영 구간이 0개다', () => {
    const overlay = toBoxOverlay({ boxes: [], missingDates: [] }, TIMES);
    expect(Object.keys(overlay.lines)).toHaveLength(5);
    expect(Object.values(overlay.lines).every((line) => line.length === 0)).toBe(true);
    expect(overlay.segments).toHaveLength(0);
  });

  it('0건이면 김프 견본과 박스 없음 문구만 낸다', () => {
    expect(boxLegend(0, false)).toEqual([
      { key: 'premium', label: '김프', swatch: 'premium' },
      { key: 'empty', label: '박스 없음', swatch: null },
    ]);
  });

  it('조회 실패면 박스 불러올 수 없음 문구를 낸다', () => {
    expect(boxLegend(0, true).map((i) => i.label)).toEqual(['김프', '박스 불러올 수 없음']);
    expect(boxLegend(3, true).map((i) => i.label)).toEqual(['김프', '박스 불러올 수 없음']);
  });

  it('박스가 있으면 김프·P30·P50·P80·최고/최저 견본을 낸다', () => {
    const items = boxLegend(2, false);
    expect(items.map((i) => i.label)).toEqual(['김프', 'P30', 'P50', 'P80', '최고/최저']);
    expect(items.map((i) => i.swatch)).toEqual(['premium', 'entry', 'mid', 'exit', 'extreme']);
  });
});

describe('usePolling', () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  it('실패하면 error true, 다음 주기에 다시 부르고 성공하면 error false 와 데이터', async () => {
    const fetcher = vi
      .fn<() => Promise<string>>()
      .mockRejectedValueOnce(new Error('boom'))
      .mockResolvedValue('ok');
    const { result } = renderHook(() => usePolling(fetcher, 1000, 'k'));
    expect(result.current.loading).toBe(true);
    await act(async () => {
      await vi.advanceTimersByTimeAsync(0);
    });
    expect(fetcher).toHaveBeenCalledTimes(1);
    expect(result.current).toEqual({ data: null, error: true, loading: false });
    await act(async () => {
      await vi.advanceTimersByTimeAsync(1000);
    });
    expect(fetcher).toHaveBeenCalledTimes(2);
    expect(result.current).toEqual({ data: 'ok', error: false, loading: false });
  });

  it('실패해도 이전 데이터를 유지한다', async () => {
    const fetcher = vi
      .fn<() => Promise<string>>()
      .mockResolvedValueOnce('v1')
      .mockRejectedValueOnce(new Error('x'));
    const { result } = renderHook(() => usePolling(fetcher, 1000, 'k'));
    await act(async () => {
      await vi.advanceTimersByTimeAsync(0);
    });
    await act(async () => {
      await vi.advanceTimersByTimeAsync(1000);
    });
    expect(result.current).toEqual({ data: 'v1', error: true, loading: false });
  });

  it('key 가 바뀌면 data 를 비우고 이전 key 의 늦은 응답은 버린다', async () => {
    let resolveOld!: (v: string) => void;
    const fetcher = vi
      .fn<() => Promise<string>>()
      .mockImplementationOnce(() => new Promise<string>((r) => (resolveOld = r)))
      .mockResolvedValue('new');
    const { result, rerender } = renderHook(({ k }) => usePolling(fetcher, 1000, k), {
      initialProps: { k: 'a' },
    });
    rerender({ k: 'b' });
    await act(async () => {
      await vi.advanceTimersByTimeAsync(0);
    });
    expect(result.current.data).toBe('new');
    await act(async () => {
      resolveOld('old');
      await vi.advanceTimersByTimeAsync(0);
    });
    expect(result.current.data).toBe('new');
  });

  it('조회가 진행 중이면 다음 주기를 건너뛰고, 끝난 뒤 첫 주기에 다시 부른다', async () => {
    let resolveSlow!: (v: string) => void;
    const fetcher = vi
      .fn<() => Promise<string>>()
      .mockImplementationOnce(() => new Promise<string>((r) => (resolveSlow = r)))
      .mockResolvedValue('next');
    const { result } = renderHook(() => usePolling(fetcher, 1000, 'k'));
    await act(async () => {
      await vi.advanceTimersByTimeAsync(2500);
    });
    expect(fetcher).toHaveBeenCalledTimes(1);
    await act(async () => {
      resolveSlow('slow');
      await vi.advanceTimersByTimeAsync(0);
    });
    expect(result.current.data).toBe('slow');
    await act(async () => {
      await vi.advanceTimersByTimeAsync(500);
    });
    expect(fetcher).toHaveBeenCalledTimes(2);
    expect(result.current.data).toBe('next');
  });

  it('같은 key 에서 fetcher 함수가 새로 만들어져도 즉시 다시 부르지 않는다', async () => {
    const calls = vi.fn<() => Promise<string>>().mockResolvedValue('v');
    const { rerender } = renderHook(() => usePolling(() => calls(), 1000, 'k'));
    await act(async () => {
      await vi.advanceTimersByTimeAsync(0);
    });
    rerender();
    rerender();
    await act(async () => {
      await vi.advanceTimersByTimeAsync(0);
    });
    expect(calls).toHaveBeenCalledTimes(1);
  });

  it('key 전환 뒤 첫 조회가 실패하면 data null, error true', async () => {
    const fetcher = vi
      .fn<() => Promise<string>>()
      .mockResolvedValueOnce('a-data')
      .mockRejectedValueOnce(new Error('x'));
    const { result, rerender } = renderHook(({ k }) => usePolling(fetcher, 1000, k), {
      initialProps: { k: 'a' },
    });
    await act(async () => {
      await vi.advanceTimersByTimeAsync(0);
    });
    expect(result.current.data).toBe('a-data');
    rerender({ k: 'b' });
    await act(async () => {
      await vi.advanceTimersByTimeAsync(0);
    });
    expect(result.current).toEqual({ data: null, error: true, loading: false });
  });

  it('언마운트 뒤에는 호출하지 않는다', async () => {
    const fetcher = vi.fn<() => Promise<string>>().mockResolvedValue('v');
    const { unmount } = renderHook(() => usePolling(fetcher, 1000, 'k'));
    await act(async () => {
      await vi.advanceTimersByTimeAsync(0);
    });
    unmount();
    await vi.advanceTimersByTimeAsync(5000);
    expect(fetcher).toHaveBeenCalledTimes(1);
  });
});

describe('ChartPanelState', () => {
  it('로딩이면 지정 높이의 스켈레톤을 낸다', () => {
    render(<ChartPanelState status="loading" height={280} />);
    const el = screen.getByTestId('chart-panel-skeleton');
    expect(el.style.height).toBe('280px');
    expect(el.getAttribute('aria-busy')).toBe('true');
  });

  it('오류면 패널 안 문구를 같은 높이 박스에 낸다', () => {
    render(<ChartPanelState status="error" height={280} />);
    const text = screen.getByText('불러올 수 없음 — 다음 갱신 때 다시 시도합니다');
    const box = screen.getByTestId('chart-panel-error');
    expect(box.style.height).toBe('280px');
    expect(box.getAttribute('role')).toBe('status');
    expect(box.contains(text)).toBe(true);
  });

  it('빈 데이터면 같은 높이 박스에 데이터 없음', () => {
    render(<ChartPanelState status="empty" height={160} />);
    const box = screen.getByTestId('chart-panel-empty');
    expect(box.style.height).toBe('160px');
    expect(box.getAttribute('role')).toBe('status');
    expect(box).toHaveTextContent('데이터 없음');
  });
});

describe('boxChartView — 패널 상태·범례·안내 선택', () => {
  const RANGE = {
    boxes: [
      {
        boxDate: '2026-12-02',
        windowFrom: '2026-11-01T15:00:00Z',
        windowTo: '2026-12-01T15:00:00Z',
        entry: { percentile: 0.3, value: 1 },
        mid: { percentile: 0.5, value: 1.5 },
        exit: { percentile: 0.8, value: 2 },
        high: 3,
        low: 0,
        sampleCount: 1,
        expectedCount: 1,
        computedAt: '2026-12-01T15:05:00Z',
      },
    ],
    missingDates: [],
  };
  const ROW = { observedAt: '2026-12-02T05:00:00Z', close: 1, fxRate: 1400 };
  const data = (over: Partial<BoxChartData> = {}): BoxChartData => ({
    rows: [ROW],
    range: RANGE,
    boxError: false,
    aggregationError: false,
    windowFrom: '2026-11-02T05:00:00.000Z',
    historyLoaded: false,
    historyEnd: false,
    historyError: false,
    ...over,
  });
  const labels = (d: BoxChartData) => boxChartView(d, false).legend.map((i) => i.label);

  it('첫 데이터 전: 로딩, 첫 조회 실패: 오류, 범례 없음', () => {
    expect(boxChartView(null, false)).toEqual({ panel: 'loading', legend: [], boxUnavailable: false, note: null });
    expect(boxChartView(null, true)).toEqual({ panel: 'error', legend: [], boxUnavailable: false, note: null });
  });

  it('집계가 0행이면 패널에 데이터 없음', () => {
    expect(boxChartView(data({ rows: [] }), false).panel).toBe('empty');
    expect(boxChartView(data(), false).panel).toBeNull();
  });

  it('박스 조회가 일시 실패해도 이전 박스를 들고 있으면 평소 범례 + 박스 갱신 실패 안내', () => {
    const view = boxChartView(data({ boxError: true }), false);
    expect(view.legend.map((i) => i.label)).toEqual(['김프', 'P30', 'P50', 'P80', '최고/최저']);
    expect(view.boxUnavailable).toBe(false);
    expect(view.note).toBe('박스 갱신 실패 — 다음 갱신 때 다시 시도합니다');
  });

  it('들고 있는 박스가 없을 때만 박스 불러올 수 없음', () => {
    const view = boxChartView(data({ boxError: true, range: null }), false);
    expect(view.legend.map((i) => i.label)).toEqual(['김프', '박스 불러올 수 없음']);
    expect(view.boxUnavailable).toBe(true);
    expect(view.note).toBeNull();
  });

  it('박스 0건이면 박스 없음, 정상이면 안내 없음', () => {
    expect(labels(data({ range: { boxes: [], missingDates: ['2026-12-02'] } }))).toEqual(['김프', '박스 없음']);
    expect(boxChartView(data(), false).note).toBeNull();
  });

  it('집계 갱신 실패 안내가 박스 갱신 실패보다 우선한다', () => {
    expect(boxChartView(data({ aggregationError: true }), false).note).toBe('갱신 실패 — 다음 갱신 때 다시 시도합니다');
    expect(boxChartView(data({ aggregationError: true, boxError: true }), false).note).toBe(
      '갱신 실패 — 다음 갱신 때 다시 시도합니다',
    );
  });
});
