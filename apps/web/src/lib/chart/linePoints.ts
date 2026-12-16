import type { UTCTimestamp } from 'lightweight-charts';
import { toKstChartTime } from '@/lib/time';

export interface LinePoint {
  time: UTCTimestamp;
  value: number;
}

/**
 * 선 차트 점. 시각은 KST 보정 초(`toKstChartTime`)다. lightweight-charts 는 시각이 엄격 오름차순이어야 하므로
 * 밀리초 시각으로 안정 정렬한 뒤 초 단위로 묶고, 같은 초에 여러 점이 있으면 뒤 점이 이긴다.
 */
export function toLinePoints<T>(items: readonly T[], at: (item: T) => string, value: (item: T) => number): LinePoint[] {
  const sorted = [...items].sort((a, b) => Date.parse(at(a)) - Date.parse(at(b)));
  const byTime = new Map<UTCTimestamp, number>();
  for (const item of sorted) byTime.set(toKstChartTime(at(item)), value(item));
  return [...byTime].map(([time, v]) => ({ time, value: v }));
}
