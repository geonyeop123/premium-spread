'use client';

import { useState, type ReactNode } from 'react';
import { BoxChart } from '@/components/BoxChart';
import { PremiumCard } from '@/components/dashboard/PremiumCard';
import { PositionCard } from '@/components/position/PositionCard';

/**
 * 대시보드 배치(#202 design D3, 시안 A안): [김프 카드 2 : 내 포지션 카드 1] 한 줄 + 박스 차트. 좁은 화면(md 미만)에서는 카드가 세로로 쌓이고, 넓은 화면에서는 두 카드 높이를 맞춘다(`*:h-full`).
 * 내 포지션 칸은 비면(`PositionCard` 가 비로그인·비 owner·첫 응답 전이라 아무것도 그리지 않으면) `empty:hidden` 으로 숨어
 * 김프 카드가 전체 폭이 된다 — owner 판정을 여기서 다시 하지 않는다. `position` 을 받는 것은 화면 확인용 fixture 가 카드 View 를 꽂을 수 있게.
 */
export function DashboardView({ position, entryPremium }: { position: ReactNode; entryPremium?: number }) {
  return (
    <div className="mx-auto max-w-6xl space-y-3 px-4 py-4">
      <div className="flex flex-col gap-2 md:flex-row">
        <div data-testid="premium-slot" className="min-w-0 md:flex-[2] md:*:h-full">
          <PremiumCard entryPremium={entryPremium} />
        </div>
        <div data-testid="position-slot" className="min-w-0 empty:hidden md:flex-1 md:*:h-full">
          {position}
        </div>
      </div>
      <BoxChart entryPremium={entryPremium} />
    </div>
  );
}

/** 대시보드 `/`. 보유 중이면 내 포지션 카드가 읽은 진입 김프를 김프 카드·차트에 넘긴다(design D2). */
export function Dashboard() {
  const [entryPremium, setEntryPremium] = useState<number | undefined>(undefined);
  return <DashboardView position={<PositionCard onEntryPremium={setEntryPremium} />} entryPremium={entryPremium} />;
}
