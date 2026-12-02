'use client';
import Link from 'next/link';
import { usePathname } from 'next/navigation';
import { useAuth } from '@/lib/auth';
import { cn } from '@/lib/utils';
import { Button } from '@/components/ui/button';
import { ThemeToggle } from '@/components/ThemeToggle';
import { usePnlAccess } from '@/lib/pnl/usePnlAccess';

/** 상단 내비 항목. `auth: true` 는 로그인했을 때만, `owner: true` 는 손익 장부 owner 로 판별됐을 때만 보인다(#183). 박스 화면(`/box`)은 공개다(#174 I13). */
export const NAV_ITEMS: ReadonlyArray<{ href: string; label: string; auth?: boolean; owner?: boolean }> = [
  { href: '/', label: '대시보드' },
  { href: '/box', label: '박스' },
  { href: '/trackings', label: '포지션', auth: true },
  { href: '/pnl', label: '손익', auth: true, owner: true },
];

function isActive(pathname: string, href: string) {
  return href === '/' ? pathname === '/' : pathname === href || pathname.startsWith(`${href}/`);
}

export function Header() {
  const { user, loading, logout } = useAuth();
  const pathname = usePathname() ?? '/';
  const pnlAccess = usePnlAccess();

  return (
    <header className="sticky top-0 z-40 border-b bg-background/90 backdrop-blur">
      <div className="mx-auto flex h-12 max-w-6xl items-center justify-between px-4">
        <div className="flex items-center gap-6">
          <Link href="/" className="font-mono text-sm font-semibold tracking-tight">
            PREMIUM<span className="text-muted-foreground">/</span>SPREAD
          </Link>
          <nav className="flex items-center gap-1 text-sm">
            {NAV_ITEMS.filter((item) => (!item.auth || user) && (!item.owner || (user && pnlAccess === 'owner'))).map((item) => {
              const active = isActive(pathname, item.href);
              return (
                <Link
                  key={item.href}
                  href={item.href}
                  aria-current={active ? 'page' : undefined}
                  className={cn(
                    'rounded-sm px-2 py-1 transition-colors',
                    active ? 'bg-accent text-foreground' : 'text-muted-foreground hover:text-foreground',
                  )}
                >
                  {item.label}
                </Link>
              );
            })}
          </nav>
        </div>
        <div className="flex items-center gap-2">
          <ThemeToggle />
          {loading ? null : user ? (
            <>
              <span className="hidden text-xs text-muted-foreground sm:inline">{user.email}</span>
              <Button variant="outline" size="sm" onClick={() => logout()}>
                로그아웃
              </Button>
            </>
          ) : (
            <Button variant="outline" size="sm" asChild>
              <Link href="/login">로그인</Link>
            </Button>
          )}
        </div>
      </div>
    </header>
  );
}
