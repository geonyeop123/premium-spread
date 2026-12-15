'use client';

import Link from 'next/link';
import { usePathname } from 'next/navigation';
import { Tabs, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { usePnlAccess } from '@/lib/pnl/usePnlAccess';

/**
 * 거래통계 탭 — 현재(`/stats`) · 기록(`/stats/history`) (design D8). 선택은 경로가 정하고 탭은 링크다.
 * owner 가 아니면(비로그인·404·판정 전) 그리지 않는다 — 각 탭 화면이 로그인 안내나 "볼 수 없는 화면"을 보인다.
 */
export function StatsTabs() {
  const pathname = usePathname();
  const access = usePnlAccess();
  if (access !== 'owner') return null;
  const value = pathname?.startsWith('/stats/history') ? 'history' : 'current';
  return (
    <div className="mx-auto max-w-6xl px-4 pt-4">
      <Tabs value={value}>
        <TabsList variant="line" aria-label="거래통계">
          <TabsTrigger value="current" asChild>
            <Link href="/stats">현재</Link>
          </TabsTrigger>
          <TabsTrigger value="history" asChild>
            <Link href="/stats/history">기록</Link>
          </TabsTrigger>
        </TabsList>
      </Tabs>
    </div>
  );
}
