'use client';

import { StatTile } from '@/components/StatTile';
import { fetchTodayBox } from '@/lib/box/boxApi';
import { dashboardBoxTile } from '@/lib/box/boxTiles';
import { usePolling } from '@/lib/usePolling';

/** 대시보드 지표 줄 5번째 칸: 박스 안 위치, `/box` 로 링크(design I12·D13). 5초 폴링. */
export function DashboardBoxTile() {
  const { data, error } = usePolling(() => fetchTodayBox('BTC'), 5000, 'dashboard-box');
  return <StatTile {...dashboardBoxTile(data, error)} />;
}
