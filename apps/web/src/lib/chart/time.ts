import type { UTCTimestamp } from 'lightweight-charts';

/**
 * lightweight-charts 는 시각을 UTC 로 그린다. 축과 툴팁을 KST 로 보이려고 epoch 초에 9시간을 더한다.
 * 김프 점·박스선 등 차트에 들어가는 모든 시각은 이 함수 하나를 거친다(같은 보정이 아니면 9시간 어긋난다).
 */
export const KST_OFFSET_SEC = 9 * 60 * 60;

export function toKstChartTime(iso: string): UTCTimestamp {
  return (Math.floor(Date.parse(iso) / 1000) + KST_OFFSET_SEC) as UTCTimestamp;
}

/** 차트 시각(KST 보정된 가짜 UTC)을 `MM-DD HH:mm` 로 쓴다. */
export function formatChartTime(time: number): string {
  const d = new Date(time * 1000);
  const p = (n: number) => String(n).padStart(2, '0');
  return `${p(d.getUTCMonth() + 1)}-${p(d.getUTCDate())} ${p(d.getUTCHours())}:${p(d.getUTCMinutes())}`;
}
