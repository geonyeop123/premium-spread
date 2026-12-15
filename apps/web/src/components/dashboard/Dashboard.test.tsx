import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { act, render, screen, within } from '@testing-library/react';
import { Dashboard } from './Dashboard';
import { ApiError } from '@/lib/api';
import { resetPnlAccess } from '@/lib/pnl/usePnlAccess';
import { FIXTURE_OBSERVED_AT, FIXTURE_SUMMARY, flatLive, holdingLive } from '@/lib/account/liveFixtures';
import type { AccountLive } from '@/lib/account/accountLiveApi';

const auth = vi.hoisted(() => ({
  user: null as { id: number; email: string; nickname: string } | null,
}));
const api = vi.hoisted(() => ({ apiClient: vi.fn() }));

vi.mock('@/lib/auth', () => ({ useAuth: () => ({ user: auth.user, loading: false }) }));
vi.mock('@/lib/api', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/lib/api')>()),
  apiClient: api.apiClient,
}));
// 김프 카드·차트는 자기 테스트가 있다. 여기서는 받은 진입 김프만 본다(캔버스·5초 폴링 없이).
vi.mock('@/components/dashboard/PremiumCard', () => ({
  PremiumCard: ({ entryPremium }: { entryPremium?: number }) => (
    <div data-testid="premium-card" data-entry={String(entryPremium)} />
  ),
}));
vi.mock('@/components/BoxChart', () => ({
  BoxChart: ({ entryPremium }: { entryPremium?: number | null }) => (
    <div data-testid="box-chart" data-entry={String(entryPremium)} />
  ),
}));

const USER = { id: 7, email: 'o@x.y', nickname: 'o' };
const NOW = Date.parse(FIXTURE_OBSERVED_AT);
const NOT_FOUND = () => Promise.reject(new ApiError(404, 'ACCOUNT_PNL_NOT_FOUND', 'not found'));

function routeApi(live: () => Promise<unknown>) {
  api.apiClient.mockImplementation((path: string) => {
    if (path === '/account-pnl/live') return live();
    if (path === '/account-pnl/summary') return Promise.resolve(FIXTURE_SUMMARY);
    return Promise.reject(new Error(`unexpected ${path}`));
  });
}

function liveCalls(): number {
  return api.apiClient.mock.calls.filter(([p]) => p === '/account-pnl/live').length;
}

async function flush(ms = 0) {
  await act(async () => {
    await vi.advanceTimersByTimeAsync(ms);
  });
}

function entries(): { card: string | null; chart: string | null } {
  return {
    card: screen.getByTestId('premium-card').getAttribute('data-entry'),
    chart: screen.getByTestId('box-chart').getAttribute('data-entry'),
  };
}

function waitingObservation(): AccountLive {
  const live = holdingLive();
  live.holding!.observation = null;
  return live;
}

beforeEach(() => {
  vi.useFakeTimers({ now: NOW });
  auth.user = null;
  api.apiClient.mockReset();
  resetPnlAccess();
});

afterEach(() => {
  vi.useRealTimers();
});

describe('카드 노출 (#202 AC2)', () => {
  it('비로그인이면 김프 카드·차트만 있고 내 포지션 칸은 비어 숨는다(API 호출 없음)', async () => {
    render(<Dashboard />);
    await flush(100);
    expect(screen.getByTestId('premium-card')).toBeInTheDocument();
    expect(screen.getByTestId('box-chart')).toBeInTheDocument();
    const slot = screen.getByTestId('position-slot');
    expect(slot).toBeEmptyDOMElement();
    expect(slot).toHaveClass('empty:hidden');
    expect(liveCalls()).toBe(0);
  });

  it('로그인했어도 owner 가 아니면(404) 내 포지션 칸이 비어 있다', async () => {
    auth.user = USER;
    routeApi(NOT_FOUND);
    render(<Dashboard />);
    await flush(100);
    expect(screen.getByTestId('position-slot')).toBeEmptyDOMElement();
    expect(screen.getByTestId('premium-card')).toBeInTheDocument();
  });

  it('owner 가 보유 중이면 내 포지션 카드(/stats 링크)가 김프 카드와 같은 줄에 있다', async () => {
    auth.user = USER;
    routeApi(() => Promise.resolve(holdingLive()));
    render(<Dashboard />);
    await flush(100);
    const slot = screen.getByTestId('position-slot');
    expect(within(slot).getByTestId('position-card')).toHaveAttribute('href', '/stats');
    expect(within(slot).getByTestId('net-krw')).toHaveTextContent('+37,722원');
    expect(slot.parentElement).toBe(screen.getByTestId('premium-slot').parentElement);
  });

  it('owner 가 보유 없음이면 "보유 없음" 카드가 있다', async () => {
    auth.user = USER;
    routeApi(() => Promise.resolve(flatLive()));
    render(<Dashboard />);
    await flush(100);
    expect(within(screen.getByTestId('position-slot')).getByTestId('net-krw')).toHaveTextContent('보유 없음');
  });
});

describe('진입 김프 (#202 AC3)', () => {
  it('보유 중이면 김프 카드와 차트가 최신 관측의 진입 김프를 받는다', async () => {
    auth.user = USER;
    routeApi(() => Promise.resolve(holdingLive()));
    render(<Dashboard />);
    await flush(100);
    expect(entries()).toEqual({ card: '1.3', chart: '1.3' });
  });

  it('보유 없음·관측 대기·비 owner·비로그인이면 둘 다 받지 않는다', async () => {
    const cases: Array<[string, (() => Promise<unknown>) | null]> = [
      ['보유 없음', () => Promise.resolve(flatLive())],
      ['관측 대기', () => Promise.resolve(waitingObservation())],
      ['비 owner', NOT_FOUND],
      ['비로그인', null],
    ];
    for (const [name, live] of cases) {
      auth.user = live ? USER : null;
      resetPnlAccess();
      if (live) routeApi(live);
      const { unmount } = render(<Dashboard />);
      await flush(100);
      expect(entries(), name).toEqual({ card: 'undefined', chart: 'undefined' });
      unmount();
    }
  });

  it('보유 중이다가 다음 조회가 보유 없음·관측 대기·404 면 진입 김프가 사라진다', async () => {
    const cases: Array<[string, () => Promise<unknown>]> = [
      ['보유 없음', () => Promise.resolve(flatLive())],
      ['관측 대기', () => Promise.resolve(waitingObservation())],
      ['비 owner', NOT_FOUND],
    ];
    for (const [name, next] of cases) {
      auth.user = USER;
      resetPnlAccess();
      let after = false;
      routeApi(() => (after ? next() : Promise.resolve(holdingLive())));
      const { unmount } = render(<Dashboard />);
      await flush(100);
      expect(entries().card, name).toBe('1.3');
      after = true;
      await flush(60_000);
      expect(entries(), name).toEqual({ card: 'undefined', chart: 'undefined' });
      unmount();
    }
  });

  it('보유 중이던 사용자가 로그아웃하면 진입 김프가 사라진다', async () => {
    auth.user = USER;
    routeApi(() => Promise.resolve(holdingLive()));
    const { rerender } = render(<Dashboard />);
    await flush(100);
    expect(entries().card).toBe('1.3');

    auth.user = null;
    rerender(<Dashboard />);
    await flush(100);
    expect(entries()).toEqual({ card: 'undefined', chart: 'undefined' });
  });

  it('다음 조회가 실패해도 마지막 진입 김프를 유지한다', async () => {
    auth.user = USER;
    let fail = false;
    routeApi(() => (fail ? Promise.reject(new Error('boom')) : Promise.resolve(holdingLive())));
    render(<Dashboard />);
    await flush(100);
    fail = true;
    await flush(60_000);
    expect(liveCalls()).toBe(2);
    expect(entries()).toEqual({ card: '1.3', chart: '1.3' });
  });
});
