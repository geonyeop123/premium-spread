import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen } from '@testing-library/react';
import { Header } from './Header';

const auth = vi.hoisted(() => ({ user: null as { id: number; email: string; nickname: string } | null }));
const access = vi.hoisted(() => ({ value: 'unknown' as 'owner' | 'denied' | 'unknown' }));

vi.mock('next/navigation', () => ({ usePathname: () => '/' }));
vi.mock('@/lib/auth', () => ({
  useAuth: () => ({ user: auth.user, loading: false, logout: vi.fn() }),
}));
vi.mock('@/lib/pnl/usePnlAccess', () => ({ usePnlAccess: () => access.value }));

const USER = { id: 1, email: 'a@b.c', nickname: 'a' };

describe('Header 손익 내비 (AC12)', () => {
  beforeEach(() => {
    auth.user = null;
    access.value = 'unknown';
  });

  it('로그인한 owner 에게는 손익 링크가 보인다', () => {
    auth.user = USER;
    access.value = 'owner';
    render(<Header />);
    expect(screen.getByRole('link', { name: '손익' }).getAttribute('href')).toBe('/pnl');
  });

  it('로그인했어도 owner 가 아니면(denied·unknown) 없다', () => {
    auth.user = USER;
    for (const value of ['denied', 'unknown'] as const) {
      access.value = value;
      const { unmount } = render(<Header />);
      expect(screen.queryByRole('link', { name: '손익' })).toBeNull();
      unmount();
    }
  });

  it('로그인한 owner 에게도 포지션 기록(/trackings) 링크는 없다 (#197)', () => {
    auth.user = USER;
    access.value = 'owner';
    const { container } = render(<Header />);
    expect(container.querySelectorAll('a[href="/trackings"]')).toHaveLength(0);
  });

  it('비로그인이면 판별 값과 무관하게 없다', () => {
    access.value = 'owner';
    render(<Header />);
    expect(screen.queryByRole('link', { name: '손익' })).toBeNull();
  });
});
