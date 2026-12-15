import { StatsTabs } from '@/components/stats/StatsTabs';

/** 거래통계 — 탭(현재·기록) 아래에 각 탭 화면 (#201 design D8). 헤더 메뉴 연결은 #202. */
export default function StatsLayout({ children }: { children: React.ReactNode }) {
  return (
    <>
      <StatsTabs />
      {children}
    </>
  );
}
