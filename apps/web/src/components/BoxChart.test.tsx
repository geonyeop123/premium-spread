import { act, cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { CandlestickSeries } from 'lightweight-charts';
import { TOGGLES_STORAGE_KEY } from '@/lib/chart/chartToggles';

/**
 * BoxChart 연결 테스트(#199 AC7). jsdom 은 canvas 를 그리지 않으므로 lightweight-charts 의 `createChart` 만 가짜로 바꿔
 * 계열별 옵션(`visible`)을 기록한다. 계열 정의(LineSeries·CandlestickSeries)·상수는 진짜를 쓴다.
 */
interface FakeSeries {
  type: unknown;
  options: Record<string, unknown>;
  applied: Record<string, unknown>[];
  data: { time: number }[][];
}

const series: FakeSeries[] = [];

function fakeTimeScale() {
  return {
    subscribeVisibleTimeRangeChange: vi.fn(),
    unsubscribeVisibleTimeRangeChange: vi.fn(),
    subscribeVisibleLogicalRangeChange: vi.fn(),
    unsubscribeVisibleLogicalRangeChange: vi.fn(),
    getVisibleRange: () => null,
    getVisibleLogicalRange: () => null,
    setVisibleLogicalRange: vi.fn(),
    setVisibleRange: vi.fn(),
    options: () => ({ barSpacing: 6 }),
    timeToCoordinate: () => null,
  };
}

vi.mock('lightweight-charts', async (importOriginal) => {
  const actual = await importOriginal<typeof import('lightweight-charts')>();
  return {
    ...actual,
    createChart: vi.fn(() => {
      const timeScale = fakeTimeScale();
      return {
        addSeries: (type: unknown, options: Record<string, unknown> = {}) => {
          const record: FakeSeries = { type, options, applied: [], data: [] };
          series.push(record);
          return {
            setData: (d: { time: number }[]) => record.data.push(d),
            applyOptions: (o: Record<string, unknown>) => record.applied.push(o),
            attachPrimitive: vi.fn(),
            detachPrimitive: vi.fn(),
            priceToCoordinate: () => null,
            dataByIndex: () => null,
          };
        },
        timeScale: () => timeScale,
        subscribeCrosshairMove: vi.fn(),
        unsubscribeCrosshairMove: vi.fn(),
        setCrosshairPosition: vi.fn(),
        clearCrosshairPosition: vi.fn(),
        applyOptions: vi.fn(),
        remove: vi.fn(),
      };
    }),
  };
});

/**
 * 테스트의 "지금". `Date` 를 이 시각으로 고정하고 폴링 주기(`setInterval`)도 가짜로 둬 실행 시각·속도와 무관하게 한다.
 * `setTimeout` 은 React 가 쓰므로 그대로 둔다. 기다림은 가짜 interval 에 묶이지 않는 `vi.waitFor` 로 한다(testing-library
 * `waitFor` 는 전역 `setInterval` 로 다시 확인해 DOM 변화가 없는 단언에서 멈춘다).
 */
const FIXED = Date.parse('2026-12-16T03:30:00Z');
const HOUR_MS = 3_600_000;
/** 집계 3행: 고정 시각 직전 세 정시. 1시간봉 첫 조회 창(30일) 안에 든다 */
const ROWS = [3, 2, 1].map((h) => ({
  observedAt: new Date(Math.floor(FIXED / HOUR_MS) * HOUR_MS - h * HOUR_MS).toISOString(),
  open: 1,
  high: 2,
  low: 0.5,
  close: 1.5,
  avg: 1.4,
  count: h === 2 ? 240 : 1800,
  fxRate: 1400,
}));

vi.mock('@/lib/api', () => ({
  apiClient: vi.fn(async (url: string) =>
    url.includes('/box/') ? { boxes: [], missingDates: [] } : { data: ROWS },
  ),
}));

const { BoxChart } = await import('./BoxChart');

/** 계열의 지금 `visible`: 마지막 applyOptions 값, 없으면 생성 옵션(없으면 true) */
function visibleOf(s: FakeSeries): boolean {
  for (let i = s.applied.length - 1; i >= 0; i--) {
    if ('visible' in s.applied[i]) return s.applied[i].visible as boolean;
  }
  return (s.options.visible as boolean | undefined) ?? true;
}

const byTitle = (title: string) => series.find((s) => s.options.title === title)!;
const candle = () => series.find((s) => s.type === CandlestickSeries)!;
/** 김프 선 = 첫 차트(김프 패널)에 맨 먼저 더한 계열 */
const premiumLine = () => series[0];

const chips = () => within(screen.getByRole('group', { name: '표시' })).getAllByRole('button');
const chip = (name: string) => within(screen.getByRole('group', { name: '표시' })).getByRole('button', { name });

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date', 'setInterval', 'clearInterval'], now: FIXED });
  series.length = 0;
  localStorage.clear();
});
afterEach(() => {
  cleanup();
  vi.useRealTimers();
});

describe('BoxChart — 토글 칩·봉/선·간격 (#199 AC7)', () => {
  it('(a) 진입 김프가 없으면 칩 6개, 있으면 내 진입 김프 칩까지 7개', () => {
    render(<BoxChart />);
    expect(chips().map((b) => b.textContent)).toEqual(['김프', 'P30', 'P50', 'P80', '최고/최저', '환율']);
    cleanup();
    series.length = 0;
    render(<BoxChart entryPremium={1.3} />);
    expect(chips().map((b) => b.textContent)).toEqual([
      '김프',
      'P30',
      'P50',
      'P80',
      '최고/최저',
      '내 진입 김프',
      '환율',
    ]);
  });

  it('진입 김프가 있으면 진입선이 보인다', async () => {
    render(<BoxChart entryPremium={1.3} />);
    await vi.waitFor(() => expect(visibleOf(byTitle('진입'))).toBe(true));
  });

  it('(b) 첫 렌더에서 최고/최저 칩만 꺼져 있고 최고·최저 선이 숨는다', async () => {
    render(<BoxChart />);
    expect(chips().filter((b) => b.getAttribute('aria-pressed') === 'false').map((b) => b.textContent)).toEqual([
      '최고/최저',
    ]);
    await vi.waitFor(() => {
      expect(visibleOf(byTitle('최고'))).toBe(false);
      expect(visibleOf(byTitle('최저'))).toBe(false);
      expect(visibleOf(byTitle('P30'))).toBe(true);
    });
  });

  it('(c) P30 칩을 끄면 P30 선이 숨고 선택이 저장된다', async () => {
    render(<BoxChart />);
    fireEvent.click(chip('P30'));
    expect(chip('P30').getAttribute('aria-pressed')).toBe('false');
    await vi.waitFor(() => expect(visibleOf(byTitle('P30'))).toBe(false));
    expect(JSON.parse(localStorage.getItem(TOGGLES_STORAGE_KEY)!).entry).toBe(false);
  });

  it('(d) 저장된 선택을 다음 방문(마운트)에 읽는다', async () => {
    localStorage.setItem(TOGGLES_STORAGE_KEY, JSON.stringify({ extreme: true }));
    render(<BoxChart />);
    await vi.waitFor(() => expect(chip('최고/최저').getAttribute('aria-pressed')).toBe('true'));
    await vi.waitFor(() => expect(visibleOf(byTitle('최고'))).toBe(true));
  });

  it('(e) 기본은 봉, 선을 누르면 김프 선만 보인다', async () => {
    render(<BoxChart />);
    await vi.waitFor(() => {
      expect(visibleOf(candle())).toBe(true);
      expect(visibleOf(premiumLine())).toBe(false);
    });
    fireEvent.click(within(screen.getByRole('group', { name: '봉 모양' })).getByRole('button', { name: '선' }));
    await vi.waitFor(() => {
      expect(visibleOf(candle())).toBe(false);
      expect(visibleOf(premiumLine())).toBe(true);
    });
  });

  it('(f) 환율 칩을 끄면 환율 섹션이 aria-hidden 으로 접히고 DOM 에 남는다', async () => {
    const { container } = render(<BoxChart />);
    const section = () => container.querySelector('section[aria-label="환율 차트"]');
    expect(section()?.getAttribute('aria-hidden')).not.toBe('true');
    await act(async () => fireEvent.click(chip('환율')));
    expect(section()).not.toBeNull();
    expect(section()?.getAttribute('aria-hidden')).toBe('true');
  });

  it('(g) 간격 버튼은 1분·1시간·1일 순서, 기본 1시간', () => {
    render(<BoxChart />);
    const buttons = within(screen.getByRole('group', { name: '봉 간격' })).getAllByRole('button');
    expect(buttons.map((b) => b.textContent)).toEqual(['1분', '1시간', '1일']);
    expect(buttons.map((b) => b.getAttribute('aria-pressed'))).toEqual(['false', 'true', 'false']);
  });

  it('(h) 내 진입 김프 선은 김프 시각마다 같은 값 점이고 봉 시각 밖의 시각을 만들지 않는다', async () => {
    render(<BoxChart entryPremium={1.3} />);
    await vi.waitFor(() => expect(candle().data.at(-1)).toHaveLength(3));
    const candleTimes = candle().data.at(-1)!.map((p) => p.time);
    await vi.waitFor(() => expect(byTitle('진입').data.at(-1)).toEqual(candleTimes.map((time) => ({ time, value: 1.3 }))));
  });
});
