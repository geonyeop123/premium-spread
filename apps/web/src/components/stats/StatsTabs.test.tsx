import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen } from '@testing-library/react';
import { StatsTabs } from './StatsTabs';
import StatsHistoryPage from '@/app/stats/history/page';
import StatsPage from '@/app/stats/page';
import type { PnlAccess } from '@/lib/pnl/usePnlAccess';

const nav = vi.hoisted(() => ({ pathname: '/stats', access: 'owner' as PnlAccess }));

vi.mock('next/navigation', () => ({ usePathname: () => nav.pathname }));
vi.mock('@/lib/pnl/usePnlAccess', () => ({ usePnlAccess: () => nav.access }));
vi.mock('@/components/pnl/PnlScreen', () => ({ PnlScreen: () => <div data-testid="pnl-screen" /> }));
vi.mock('./StatsCurrent', () => ({ StatsCurrent: () => <div data-testid="stats-current" /> }));

beforeEach(() => {
  nav.pathname = '/stats';
  nav.access = 'owner';
});

describe('거래통계 탭', () => {
  it('owner 면 현재·기록 탭이 각 경로로 연결되고 /stats 에서 현재가 선택돼 있다', () => {
    render(<StatsTabs />);
    const current = screen.getByRole('tab', { name: '현재' });
    const history = screen.getByRole('tab', { name: '기록' });
    expect(current).toHaveAttribute('href', '/stats');
    expect(history).toHaveAttribute('href', '/stats/history');
    expect(current).toHaveAttribute('aria-selected', 'true');
    expect(history).toHaveAttribute('aria-selected', 'false');
  });

  it('/stats/history 에서는 기록이 선택돼 있다', () => {
    nav.pathname = '/stats/history';
    render(<StatsTabs />);
    expect(screen.getByRole('tab', { name: '기록' })).toHaveAttribute('aria-selected', 'true');
    expect(screen.getByRole('tab', { name: '현재' })).toHaveAttribute('aria-selected', 'false');
  });

  it.each(['denied', 'unknown'] as PnlAccess[])('owner 가 아니면(%s) 탭이 없다', (access) => {
    nav.access = access;
    const { container } = render(<StatsTabs />);
    expect(screen.queryByRole('tab')).toBeNull();
    expect(container).toBeEmptyDOMElement();
  });
});

describe('거래통계 경로', () => {
  it('/stats/history 는 PnlScreen 을, /stats 는 현재 탭을 렌더한다', () => {
    const { unmount } = render(<StatsHistoryPage />);
    expect(screen.getByTestId('pnl-screen')).toBeTruthy();
    unmount();
    render(<StatsPage />);
    expect(screen.getByTestId('stats-current')).toBeTruthy();
  });
});
