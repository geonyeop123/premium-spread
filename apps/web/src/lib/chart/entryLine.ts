import type { LineData, UTCTimestamp } from 'lightweight-charts';

/**
 * 내 진입 김프 가로 점선의 점(#199 D7). 김프 시각마다 같은 값 점을 둔다.
 * - 가격 축 자동 범위는 보이는 구간 안의 점만 센다 — 첫·끝 두 점만 두면 가운데 구간을 볼 때 켜진 선이 축에서 빠진다
 * - 김프 시각만 써서 시간축에 새 시각을 만들지 않는다(환율 패널 앵커가 그대로다)
 * 진입 값이 없거나 유한수가 아니면 빈 선이다.
 */
export function entryLine(value: number | null | undefined, times: UTCTimestamp[]): LineData<UTCTimestamp>[] {
  if (value == null || !Number.isFinite(value)) return [];
  return times.map((time) => ({ time, value }));
}
