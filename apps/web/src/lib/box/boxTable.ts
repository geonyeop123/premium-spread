import { formatKrw, formatPercent } from '@/lib/format';
import type { Box, BoxRange } from './boxApi';

export interface BoxTableRow {
  date: string;
  today: boolean;
  missing: boolean;
  entry?: string;
  mid?: string;
  exit?: string;
  high?: string;
  low?: string;
  samples?: string;
  window?: string;
  computedAt?: string;
}

const KST_OFFSET_MS = 9 * 60 * 60 * 1000;
const DAY_MS = 24 * 60 * 60 * 1000;

/** KST 로 환산한 ISO 문자열(`YYYY-MM-DDTHH:mm:ss`). UTC 필드만 읽어 시스템 시간대와 무관하다. */
function kstIso(instant: string): string {
  return new Date(Date.parse(instant) + KST_OFFSET_MS).toISOString().slice(0, 19);
}

function kstMinute(instant: string): string {
  const s = kstIso(instant);
  return `${s.slice(5, 10)} ${s.slice(11, 16)}`;
}

function kstSecond(instant: string): string {
  const s = kstIso(instant);
  return `${s.slice(5, 10)} ${s.slice(11, 19)}`;
}

function toRow(box: Box, date: string, today: boolean): BoxTableRow {
  return {
    date,
    today,
    missing: false,
    entry: formatPercent(box.entry.value),
    mid: formatPercent(box.mid.value),
    exit: formatPercent(box.exit.value),
    high: formatPercent(box.high),
    low: formatPercent(box.low),
    samples: `${formatKrw(box.sampleCount)} / ${formatKrw(box.expectedCount)}`,
    window: `${kstMinute(box.windowFrom)} ~ ${kstMinute(box.windowTo)}`,
    computedAt: kstSecond(box.computedAt),
  };
}

/** `today` 부터 `count - 1` 일 전까지 날짜 내림차순. 박스가 없는 날은 `missing: true`. */
export function toBoxTableRows(range: BoxRange, today: string, count = 7): BoxTableRow[] {
  const byDate = new Map(range.boxes.map((b) => [b.boxDate, b]));
  const base = Date.parse(`${today}T00:00:00Z`);
  return Array.from({ length: count }, (_, i) => {
    const date = new Date(base - i * DAY_MS).toISOString().slice(0, 10);
    const box = byDate.get(date);
    return box ? toRow(box, date, i === 0) : { date, today: i === 0, missing: true };
  });
}
