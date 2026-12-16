import { describe, expect, it, vi } from 'vitest';
import { render } from '@testing-library/react';
import type { UTCTimestamp } from 'lightweight-charts';
import { PnlLineChart } from './PnlLineChart';

const chart = vi.hoisted(() => ({ setData: [] as unknown[], fitContent: 0 }));

vi.mock('lightweight-charts', async (importOriginal) => {
  const actual = await importOriginal<typeof import('lightweight-charts')>();
  return {
    ...actual,
    createChart: vi.fn(() => ({
      addSeries: () => ({
        setData: (d: unknown) => chart.setData.push(d),
        applyOptions: vi.fn(),
        createPriceLine: vi.fn(),
      }),
      timeScale: () => ({ fitContent: () => (chart.fitContent += 1) }),
      subscribeCrosshairMove: vi.fn(),
      unsubscribeCrosshairMove: vi.fn(),
      applyOptions: vi.fn(),
      remove: vi.fn(),
    })),
  };
});

const at = (sec: number) => sec as UTCTimestamp;

describe('PnlLineChart', () => {
  it('처음 데이터에서만 화면을 맞추고 갱신 때는 줌을 둔다', () => {
    const format = (v: number) => String(v);
    const { rerender } = render(<PnlLineChart points={[{ time: at(1), value: 1 }]} height={180} formatValue={format} />);
    rerender(
      <PnlLineChart
        points={[
          { time: at(1), value: 1 },
          { time: at(2), value: 2 },
        ]}
        height={180}
        formatValue={format}
      />,
    );

    expect(chart.setData).toHaveLength(2);
    expect(chart.fitContent).toBe(1);
  });

  it('점이 없으면 빈 상태를 그린다', () => {
    const { container } = render(<PnlLineChart points={[]} height={240} formatValue={String} />);
    expect(container.textContent).not.toBe('');
  });
});
