import type { LineData, UTCTimestamp, WhitespaceData } from 'lightweight-charts';
import type { Box, BoxRange } from '@/lib/box/boxApi';
import { toKstChartTime } from '@/lib/time';

/**
 * 박스선 한 줄. 결손 날은 `color: 'transparent'` 값 점이다 — lightweight-charts 는 whitespace 로 선을 끊지 않고
 * 점마다 "그 점에서 시작하는 가로선" 을 그 점 `color` 로 그리므로 투명 점이 결손 구간만 숨긴다(CR2).
 * 창 안에 박스 날이 하나도 없을 때만 결손 날이 whitespace 점이다.
 */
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
  /** 창의 마지막 남은 날이 결손 날 — 차트는 박스선 가격 축 라벨(`lastValueVisible`)을 끈다(투명 점 값이 보이지 않게) */
  lastIsMissing: boolean;
}

/** 결손 날 점 색. 가로선을 그리지 않는다. */
const MISSING_COLOR = 'transparent';

const LINE_KEYS = ['entry', 'mid', 'exit', 'high', 'low'] as const;
type LineKey = (typeof LINE_KEYS)[number];

function lineValues(box: Box): Record<LineKey, number> {
  return { entry: box.entry.value, mid: box.mid.value, exit: box.exit.value, high: box.high, low: box.low };
}

/** 박스 날짜 `YYYY-MM-DD` 의 KST 00:00 차트 시각 — 김프 점과 같은 보정(D19). */
export function boxDayStart(date: string): UTCTimestamp {
  return toKstChartTime(`${date}T00:00:00+09:00`);
}

interface Day {
  time: UTCTimestamp;
  box: Box | null;
}

/**
 * 박스 조회 결과를 계단선 다섯 줄과 음영 구간으로 바꾼다(design I2·I2a CR2).
 * `premiumTimes` 는 김프 점 시각(오름차순·중복 없음, `toPremiumSeries` 결과)이며 창은 그 첫·끝 시각이다.
 *
 * 결손 날 투명 점 값은 창 안 다음 박스 날 값(세로 이동이 투명 구간 안에서 끝난다), 없으면 앞 박스 날 값이다.
 *
 * 시각 중복이 생기지 않는 이유: 남은 날의 시각은 창 시작(당긴 하나)과 그보다 큰 서로 다른 자정들이라
 * 엄격히 오름차순이고, 날마다 점은 하나다. 창 끝 점만 마지막 날 시각보다 클 때 더한다.
 */
export function toBoxOverlay(range: BoxRange, premiumTimes: UTCTimestamp[]): BoxOverlay {
  const lines: BoxOverlay['lines'] = { entry: [], mid: [], exit: [], high: [], low: [] };
  const segments: BoxSegment[] = [];
  if (premiumTimes.length === 0) return { lines, segments, lastIsMissing: false };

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

  // 결손 날마다 투명 점 값으로 쓸 박스: 창 안 다음 박스 날, 없으면 앞 박스 날
  const fill: (Box | null)[] = new Array(days.length).fill(null);
  let after: Box | null = null;
  for (let i = days.length - 1; i >= 0; i--) {
    fill[i] = after;
    after = days[i].box ?? after;
  }
  let before: Box | null = null;
  days.forEach((day, i) => {
    fill[i] ??= before;
    before = day.box ?? before;
  });

  const pushValues = (time: UTCTimestamp, values: Record<LineKey, number>, color?: string) => {
    for (const key of LINE_KEYS) lines[key].push(color == null ? { time, value: values[key] } : { time, value: values[key], color });
  };

  days.forEach((day, i) => {
    const next = days[i + 1];
    if (day.box == null) {
      const source = fill[i];
      if (source == null) for (const key of LINE_KEYS) lines[key].push({ time: day.time });
      else pushValues(day.time, lineValues(source), MISSING_COLOR);
      return;
    }

    const values = lineValues(day.box);
    pushValues(day.time, values);
    if (next == null && end > day.time) pushValues(end, values);

    const to = next == null ? end : next.time;
    if (to > day.time || next == null) segments.push({ from: day.time, to, box: day.box, toInclusive: next == null });
  });

  return { lines, segments, lastIsMissing: days.length > 0 && days[days.length - 1].box == null };
}

/**
 * 환율 패널의 보이지 않는 계열에 넣을 시각 앵커(design I3, CR1). 김프 점 ∪ 박스선 점 시각을 오름차순·중복 없이
 * 전부 whitespace 점으로 낸다 — 두 패널 시간축 점 집합을 같게 두되 김프·환율 계열에는 점을 끼우지 않는다.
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

/**
 * 박스선 축 라벨용(#181, CR2 확장): `time` 이 속한 날이 결손인가. `time` 이하의 마지막 점이 투명 점·whitespace 이거나
 * 그런 점이 없으면 true. lightweight-charts 는 축 라벨에 **보이는 마지막 점** 값을 쓰므로 과거 결손 구간(9월 등)만
 * 보이면 투명 점에 넣어 둔 다음 박스 날 값이 라벨로 나온다 — 차트는 보이는 오른쪽 끝 시각으로 이 값을 보고 라벨을 끈다.
 * 창 끝 시각에서는 `BoxOverlay.lastIsMissing` 과 같다.
 */
export function missingAt(line: BoxLine, time: number): boolean {
  let lo = 0;
  let hi = line.length - 1;
  let found = -1;
  while (lo <= hi) {
    const mid = (lo + hi) >> 1;
    if (line[mid].time <= time) {
      found = mid;
      lo = mid + 1;
    } else {
      hi = mid - 1;
    }
  }
  if (found < 0) return true;
  const point = line[found];
  return !('value' in point) || ('color' in point && point.color === MISSING_COLOR);
}
