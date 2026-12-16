import type { UTCTimestamp } from 'lightweight-charts';
import { EMPTY_AMOUNT } from './format';

/**
 * KST 시각 처리 한 곳(#223 D12). 모든 KST 변환은 UTC epoch 에 9시간을 더한 뒤 UTC getter 로만 읽는다 — 시스템 시간대와 무관하다.
 */
export const KST_OFFSET_MS = 9 * 60 * 60 * 1000;
export const KST_OFFSET_SEC = KST_OFFSET_MS / 1000;
export const DAY_MS = 24 * 60 * 60 * 1000;

const p2 = (n: number) => String(n).padStart(2, '0');

/** epoch ms 를 KST 로 보정한 Date — UTC getter 로만 읽는다. */
function kstShifted(epochMs: number): Date {
  return new Date(epochMs + KST_OFFSET_MS);
}

/**
 * lightweight-charts 는 시각을 UTC 로 그린다. 축과 툴팁을 KST 로 보이려고 epoch 초에 9시간을 더한다.
 * 김프 점·박스선 등 차트에 들어가는 모든 시각은 이 함수 하나를 거친다(같은 보정이 아니면 9시간 어긋난다).
 */
export function toKstChartTime(iso: string): UTCTimestamp {
  return (Math.floor(Date.parse(iso) / 1000) + KST_OFFSET_SEC) as UTCTimestamp;
}

/** 차트 시각(KST 보정된 가짜 UTC)을 `MM-DD HH:mm` 로 쓴다. */
export function formatChartTime(time: number): string {
  const d = new Date(time * 1000);
  return `${p2(d.getUTCMonth() + 1)}-${p2(d.getUTCDate())} ${p2(d.getUTCHours())}:${p2(d.getUTCMinutes())}`;
}

/** UTC epoch ms 의 날짜 문자열 `YYYY-MM-DD`(보정 없음). */
export function utcDay(epochMs: number): string {
  return new Date(epochMs).toISOString().slice(0, 10);
}

/** 순간의 KST 날짜 `YYYY-MM-DD` — 박스 날짜·API 범위에 쓴다. */
export function kstDay(instant: Date): string {
  return utcDay(instant.getTime() + KST_OFFSET_MS);
}

/** 순간의 KST 달력 월 `YYYY-MM`. */
export function kstMonthOf(instant: Date): string {
  const d = kstShifted(instant.getTime());
  return `${d.getUTCFullYear()}-${p2(d.getUTCMonth() + 1)}`;
}

/** ISO(UTC) 의 KST `MM/DD` — 화면 표시용. */
export function kstMonthDay(iso: string): string {
  const d = kstShifted(Date.parse(iso));
  return `${p2(d.getUTCMonth() + 1)}/${p2(d.getUTCDate())}`;
}

/** ISO(UTC) 의 KST `HH:mm:ss`. */
export function kstClock(iso: string): string {
  const d = kstShifted(Date.parse(iso));
  return `${p2(d.getUTCHours())}:${p2(d.getUTCMinutes())}:${p2(d.getUTCSeconds())}`;
}

/** ISO(UTC) 의 KST `MM/DD HH:mm`. */
export function kstShort(iso: string): string {
  const d = kstShifted(Date.parse(iso));
  return `${kstMonthDay(iso)} ${p2(d.getUTCHours())}:${p2(d.getUTCMinutes())}`;
}

/** ISO(UTC) 의 KST `YYYY-MM-DD HH:mm`. 없으면 "—". */
export function formatKstDateTime(iso: string | null): string {
  if (!iso) return EMPTY_AMOUNT;
  const d = kstShifted(Date.parse(iso));
  return `${d.getUTCFullYear()}-${p2(d.getUTCMonth() + 1)}-${p2(d.getUTCDate())} ${p2(d.getUTCHours())}:${p2(d.getUTCMinutes())}`;
}
