import type { LineData, UTCTimestamp, WhitespaceData } from 'lightweight-charts';
import type { Box, BoxRange } from '@/lib/box/boxApi';
import { toKstChartTime } from './time';

/** 박스선 한 줄. 결손 날은 값 없는 whitespace 점(선이 끊긴다). */
export type BoxLine = (LineData<UTCTimestamp> | WhitespaceData<UTCTimestamp>)[];

/**
 * 구역 음영·툴팁용 박스 날 구간 `[from, to)`. 창의 마지막 남은 날로 만든 구간만 `toInclusive` 이고 `[from, to]` 다
 * (창 끝 시각 = 최신 봉도 그 날 박스). 이 구간은 폭 0(`from === to`, 창 끝이 그 날 00:00)일 수 있으므로
 * 음영을 그리는 쪽은 폭 0 구간을 건너뛴다.
 */
export interface BoxSegment {
  from: UTCTimestamp;
  to: UTCTimestamp;
  box: Box;
  toInclusive: boolean;
}

export interface BoxOverlay {
  /** P30·P50·P80·30일 최고·최저 계단선 */
  lines: { entry: BoxLine; mid: BoxLine; exit: BoxLine; high: BoxLine; low: BoxLine };
  segments: BoxSegment[];
}

const LINE_KEYS = ['entry', 'mid', 'exit', 'high', 'low'] as const;
type LineKey = (typeof LINE_KEYS)[number];

function lineValues(box: Box): Record<LineKey, number> {
  return { entry: box.entry.value, mid: box.mid.value, exit: box.exit.value, high: box.high, low: box.low };
}

/** 박스 날짜 `YYYY-MM-DD` 의 KST 00:00 차트 시각 — 김프 점과 같은 보정(D19). */
export function boxDayStart(date: string): UTCTimestamp {
  return toKstChartTime(`${date}T00:00:00+09:00`);
}

/** 오름차순 `times` 에서 열린 구간 `(lo, hi)` 안의 마지막 시각. 없으면 null. */
function lastTimeBetween(times: UTCTimestamp[], lo: number, hi: number): UTCTimestamp | null {
  let left = 0;
  let right = times.length; // 첫 `>= hi` 위치를 찾는다
  while (left < right) {
    const mid = (left + right) >> 1;
    if (times[mid] < hi) left = mid + 1;
    else right = mid;
  }
  const candidate = left > 0 ? times[left - 1] : null;
  return candidate != null && candidate > lo ? candidate : null;
}

interface Day {
  time: UTCTimestamp;
  box: Box | null;
}

/**
 * 박스 조회 결과를 계단선 다섯 줄과 음영 구간으로 바꾼다(design I2·I2a).
 * `premiumTimes` 는 김프 점 시각(오름차순·중복 없음, `toPremiumSeries` 결과)이며 창은 그 첫·끝 시각이다.
 *
 * 시각 중복이 생기지 않는 이유: 남은 날의 시각은 창 시작(당긴 하나)과 그보다 큰 서로 다른 자정들이라
 * 엄격히 오름차순이다. 닫기 점은 두 날 시각 사이 열린 구간 안에서만, 창 끝 점은 마지막 날 시각보다
 * 클 때만 더한다.
 */
export function toBoxOverlay(range: BoxRange, premiumTimes: UTCTimestamp[]): BoxOverlay {
  const lines: BoxOverlay['lines'] = { entry: [], mid: [], exit: [], high: [], low: [] };
  const segments: BoxSegment[] = [];
  if (premiumTimes.length === 0) return { lines, segments };

  const start = premiumTimes[0];
  const end = premiumTimes[premiumTimes.length - 1];

  // 같은 날짜가 박스와 결손 양쪽에 있으면 박스가 이긴다. `YYYY-MM-DD` 는 사전순 = 날짜순.
  const byDate = new Map<string, Box | null>();
  for (const date of range.missingDates) byDate.set(date, null);
  for (const box of range.boxes) byDate.set(box.boxDate, box);

  const days: Day[] = [];
  for (const date of [...byDate.keys()].sort()) {
    const time = boxDayStart(date);
    if (time > end) continue;
    const box = byDate.get(date) ?? null;
    // 날짜순이라 `time <= start` 인 날은 모두 앞에 온다 — 마지막 하나만 창 시작으로 당겨 남긴다
    if (time <= start) days.splice(0, days.length, { time: start, box });
    else days.push({ time, box });
  }

  const pushValues = (time: UTCTimestamp, values: Record<LineKey, number>) => {
    for (const key of LINE_KEYS) lines[key].push({ time, value: values[key] });
  };

  days.forEach((day, i) => {
    const next = days[i + 1];
    if (day.box == null) {
      for (const key of LINE_KEYS) lines[key].push({ time: day.time });
      return;
    }

    const values = lineValues(day.box);
    pushValues(day.time, values);

    if (next == null) {
      if (end > day.time) pushValues(end, values);
    } else if (next.box == null) {
      // I2a: 결손 날 whitespace 뒤로는 선이 이어지지 않아 그 날 마지막 김프 시각에서 가로선을 닫는다
      const close = lastTimeBetween(premiumTimes, day.time, next.time);
      if (close != null) pushValues(close, values);
    }

    const to = next == null ? end : next.time;
    if (to > day.time || next == null) segments.push({ from: day.time, to, box: day.box, toInclusive: next == null });
  });

  return { lines, segments };
}

/**
 * 환율 패널의 보이지 않는 계열에 넣을 시각 앵커(design I3, CR1). 김프 점 ∪ 박스선 점 시각을 오름차순·중복 없이
 * 전부 whitespace 점으로 낸다 — 두 패널 시간축 점 집합을 같게 두되 김프·환율 선은 끊지 않는다.
 */
export function timeAnchor(premiumTimes: UTCTimestamp[], overlay: BoxOverlay): WhitespaceData<UTCTimestamp>[] {
  const times = new Set<number>(premiumTimes);
  for (const key of LINE_KEYS) for (const point of overlay.lines[key]) times.add(point.time);
  return [...times].sort((a, b) => a - b).map((time) => ({ time: time as UTCTimestamp }));
}

/** 툴팁용: 시각이 속한 박스 날의 박스. `from ≤ time < to`, `toInclusive` 구간은 `time ≤ to`. 결손 날·구간 밖은 null. */
export function boxAt(segments: BoxSegment[], time: number): Box | null {
  for (const { from, to, box, toInclusive } of segments) {
    if (time >= from && (time < to || (toInclusive && time === to))) return box;
  }
  return null;
}
