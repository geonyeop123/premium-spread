import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, waitFor, fireEvent } from '@testing-library/react';
import { PnlScreen } from './PnlScreen';
import { ApiError } from '@/lib/api';
import { resetPnlAccess } from '@/lib/pnl/usePnlAccess';
import type { PnlEpisodePage, PnlSummary } from '@/lib/pnl/pnlApi';

const auth = vi.hoisted(() => ({
  user: null as { id: number; email: string; nickname: string } | null,
  loading: false,
}));
const api = vi.hoisted(() => ({ apiClient: vi.fn() }));

vi.mock('@/lib/auth', () => ({ useAuth: () => ({ user: auth.user, loading: auth.loading }) }));
vi.mock('@/lib/api', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/lib/api')>()),
  apiClient: api.apiClient,
}));
// jsdom 에는 canvas 가 없다. 차트 자체는 화면 상태 검증 범위 밖이다.
vi.mock('@/components/chart/PnlLineChart', () => ({ PnlLineChart: () => <div data-testid="pnl-curve-chart" /> }));

const SUMMARY: PnlSummary = {
  confirmedTotalKrw: 1234567,
  counts: { confirmed: 1, manual: 1, pending: 0 },
  months: [{ month: '2026-12', totalKrw: 1234567, count: 1 }],
  curve: [{ at: '2026-12-01T00:00:00Z', episodeId: 1, totalKrw: 1234567, cumulativeKrw: 1234567 }],
  seedKrw: null,
  returnPercent: null,
};

const PAGE: PnlEpisodePage = {
  episodes: [
    {
      id: 1,
      status: 'CLOSED',
      openedAt: '2026-11-30T00:00:00Z',
      closedAt: '2026-12-01T00:00:00Z',
      koreaSettlement: 'OK',
      foreignSettlement: 'OK',
      settlementFailure: null,
      settledSeq: 1,
      settledAt: '2026-12-01T00:01:00Z',
      koreaRealizedKrw: 100000,
      foreignRealizedPnlUsdt: null,
      foreignCommissionUsdt: null,
      foreignFundingUsdt: null,
      fxRate: null,
      fxObservedAt: null,
      totalRealizedKrw: 1234567,
      ledgerState: 'CONFIRMED',
    },
  ],
  nextCursor: null,
};

describe('PnlScreen 상태 (AC11)', () => {
  beforeEach(() => {
    auth.user = null;
    auth.loading = false;
    api.apiClient.mockReset();
    resetPnlAccess();
  });

  it('비로그인이면 로그인 안내만 보이고 API 를 부르지 않는다', () => {
    render(<PnlScreen />);
    expect(screen.getByText(/로그인이 필요/)).toBeTruthy();
    expect(screen.getByRole('link', { name: '로그인' }).getAttribute('href')).toBe('/login');
    expect(api.apiClient).not.toHaveBeenCalled();
    expect(screen.queryByText('누적 확정 손익')).toBeNull();
  });

  it('API 404 면 "볼 수 없는 화면" 문구만 보이고 금액 요소를 렌더하지 않는다', async () => {
    auth.user = { id: 1, email: 'a@b.c', nickname: 'a' };
    api.apiClient.mockRejectedValue(new ApiError(404, 'NOT_FOUND', 'not found'));
    render(<PnlScreen />);
    expect(await screen.findByText('볼 수 없는 화면입니다')).toBeTruthy();
    expect(screen.queryByText('누적 확정 손익')).toBeNull();
    expect(screen.queryByTestId('pnl-curve-chart')).toBeNull();
    expect(screen.queryByRole('table')).toBeNull();
    expect(screen.queryByText(/원$/)).toBeNull();
  });

  it('owner 면 타일·월별 표·건별 표(배지)·안내 문구를 보인다', async () => {
    auth.user = { id: 1, email: 'a@b.c', nickname: 'a' };
    api.apiClient.mockImplementation(async (path: string) =>
      path.startsWith('/account-pnl/summary') ? SUMMARY : PAGE,
    );
    render(<PnlScreen />);
    expect(await screen.findByText('누적 확정 손익')).toBeTruthy();
    expect(screen.getByText('시드 미설정')).toBeTruthy();
    expect(screen.getByTestId('pnl-curve-chart')).toBeTruthy();
    expect(await screen.findByText('확정')).toBeTruthy();
    // null 금액은 0 이 아니라 대시
    expect(screen.getAllByText('—').length).toBeGreaterThan(0);
    expect(screen.getByText(/전용 계좌 전제/)).toBeTruthy();
    const calls = api.apiClient.mock.calls.map((c) => c[0] as string);
    expect(calls.some((p) => p.startsWith('/account-pnl/episodes?') && !p.includes('cursor'))).toBe(true);
  });

  it('더 보기는 nextCursor 를 그대로 이어 읽는다', async () => {
    auth.user = { id: 1, email: 'a@b.c', nickname: 'a' };
    api.apiClient.mockImplementation(async (path: string) => {
      if (path.startsWith('/account-pnl/summary')) return SUMMARY;
      if (path.includes('cursor=')) return { episodes: [], nextCursor: null };
      return { ...PAGE, nextCursor: 'c1' };
    });
    render(<PnlScreen />);
    fireEvent.click(await screen.findByRole('button', { name: '더 보기' }));
    await waitFor(() =>
      expect(api.apiClient.mock.calls.some((c) => String(c[0]).includes('cursor=c1'))).toBe(true),
    );
  });

  it('건 목록만 실패하면 다시 시도로 같은 페이지를 재요청한다', async () => {
    auth.user = { id: 1, email: 'a@b.c', nickname: 'a' };
    let episodeCalls = 0;
    api.apiClient.mockImplementation(async (path: string) => {
      if (path.startsWith('/account-pnl/summary')) return SUMMARY;
      episodeCalls += 1;
      if (episodeCalls === 1) throw new Error('network');
      return PAGE;
    });
    render(<PnlScreen />);
    expect(await screen.findByText('누적 확정 손익')).toBeTruthy();
    fireEvent.click(await screen.findByRole('button', { name: '다시 시도' }));
    expect(await screen.findByText('확정')).toBeTruthy();
    expect(episodeCalls).toBe(2);
    expect(screen.queryByRole('button', { name: '다시 시도' })).toBeNull();
  });
});
