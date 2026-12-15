import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen } from '@testing-library/react';
import { Header } from './Header';

const auth = vi.hoisted(() => ({ user: null as { id: number; email: string; nickname: string } | null }));
const access = vi.hoisted(() => ({ value: 'unknown' as 'owner' | 'denied' | 'unknown' }));
const nav = vi.hoisted(() => ({ pathname: '/' }));

vi.mock('next/navigation', () => ({ usePathname: () => nav.pathname }));
vi.mock('@/lib/auth', () => ({
  useAuth: () => ({ user: auth.user, loading: false, logout: vi.fn() }),
}));
vi.mock('@/lib/pnl/usePnlAccess', () => ({ usePnlAccess: () => access.value }));

const USER = { id: 1, email: 'a@b.c', nickname: 'a' };
const OLD_PATHS = ['/box', '/pnl', '/trackings'];

/** 내비 링크 이름 — 로고(PREMIUM/SPREAD)·로그인 버튼을 빼고 nav 안의 링크만 */
function navLabels(container: HTMLElement): string[] {
  return Array.from(container.querySelectorAll('nav a')).map((a) => a.textContent ?? '');
}

function expectNoOldLinks(container: HTMLElement) {
  for (const path of OLD_PATHS) {
    expect(container.querySelectorAll(`a[href="${path}"]`)).toHaveLength(0);
  }
}

describe('헤더 메뉴 (#202 AC1)', () => {
  beforeEach(() => {
    auth.user = null;
    access.value = 'unknown';
    nav.pathname = '/';
  });

  it('비로그인이면 대시보드 하나만 보인다(판별 값과 무관)', () => {
    access.value = 'owner';
    const { container } = render(<Header />);
    expect(navLabels(container)).toEqual(['대시보드']);
    expect(screen.getByRole('link', { name: '대시보드' })).toHaveAttribute('href', '/');
    expectNoOldLinks(container);
  });

  it('로그인했어도 owner 가 아니면(denied·unknown) 대시보드 하나만 보인다', () => {
    auth.user = USER;
    for (const value of ['denied', 'unknown'] as const) {
      access.value = value;
      const { container, unmount } = render(<Header />);
      expect(navLabels(container)).toEqual(['대시보드']);
      expectNoOldLinks(container);
      unmount();
    }
  });

  it('로그인한 owner 에게는 대시보드·거래통계(/stats)가 보이고 옛 메뉴는 없다', () => {
    auth.user = USER;
    access.value = 'owner';
    const { container } = render(<Header />);
    expect(navLabels(container)).toEqual(['대시보드', '거래통계']);
    expect(screen.getByRole('link', { name: '거래통계' })).toHaveAttribute('href', '/stats');
    expectNoOldLinks(container);
  });

  it('거래통계 › 기록(/stats/history)에서도 거래통계가 현재 메뉴다', () => {
    auth.user = USER;
    access.value = 'owner';
    nav.pathname = '/stats/history';
    render(<Header />);
    expect(screen.getByRole('link', { name: '거래통계' })).toHaveAttribute('aria-current', 'page');
    expect(screen.getByRole('link', { name: '대시보드' })).not.toHaveAttribute('aria-current');
  });
});
