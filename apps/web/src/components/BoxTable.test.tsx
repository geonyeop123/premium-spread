import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { render, screen, within } from '@testing-library/react';
import type { Box } from '@/lib/box/boxApi';
import { BoxTable } from './BoxTable';

const fetchBoxRange = vi.hoisted(() => vi.fn());
vi.mock('@/lib/box/boxApi', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/lib/box/boxApi')>()),
  fetchBoxRange,
}));

function box(boxDate: string): Box {
  return {
    boxDate,
    windowFrom: '2026-11-01T15:00:00Z',
    windowTo: '2026-12-01T15:00:00Z',
    entry: { percentile: 0.3, value: 0.987 },
    mid: { percentile: 0.5, value: 1.5 },
    exit: { percentile: 0.8, value: 2 },
    high: 3,
    low: -1,
    sampleCount: 42684,
    expectedCount: 43200,
    computedAt: '2026-12-01T15:05:30Z',
  };
}

describe('BoxTable — 오늘 박스 표 (design I11)', () => {
  beforeEach(() => {
    // KST 2026-12-02 14:37
    vi.useFakeTimers({ now: new Date('2026-12-02T05:37:00Z'), toFake: ['Date'] });
    fetchBoxRange.mockReset();
  });
  afterEach(() => vi.useRealTimers());

  it('최근 7일 구간을 조회하고 오늘 행을 강조, 결손 날은 값 칸 전체에 박스 없음', async () => {
    fetchBoxRange.mockResolvedValue({ boxes: [box('2026-12-02'), box('2026-11-30')], missingDates: ['2026-12-01'] });
    render(<BoxTable />);

    const todayRow = (await screen.findByText('2026-12-02')).closest('tr')!;
    expect(fetchBoxRange).toHaveBeenCalledWith('BTC', '2026-11-26', '2026-12-03');
    expect(screen.getByText('오늘 박스 · 최근 7일')).toBeInTheDocument();
    expect(screen.getAllByRole('row')).toHaveLength(8); // 머리글 + 7일

    expect(todayRow).toHaveAttribute('aria-current', 'date');
    expect(within(todayRow).getByText('0.99%')).toHaveClass('text-right', 'font-mono', 'tabular-nums');
    expect(within(todayRow).getByText('42,684 / 43,200')).toBeInTheDocument();

    const missing = screen.getByText('2026-12-01').closest('tr')!;
    const cell = within(missing).getByText('박스 없음');
    expect(cell).toHaveAttribute('colspan', '8');
    expect(missing).not.toHaveAttribute('aria-current');
  });

  it('첫 조회가 실패하면 표 안에 오류 문구 하나만', async () => {
    fetchBoxRange.mockRejectedValue(new Error('x'));
    render(<BoxTable />);
    expect(await screen.findByText('불러올 수 없음 — 다음 갱신 때 다시 시도합니다')).toBeInTheDocument();
    expect(screen.queryByText(/갱신 실패/)).not.toBeInTheDocument();
  });
});
