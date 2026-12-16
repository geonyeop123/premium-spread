import { apiClient } from '@/lib/api';
import { mergeAggregationRows, type AggregationRow } from '@/lib/chart/premiumSeries';
import { fetchBoxRange, kstBoxDateRange, type BoxRange } from './boxApi';
import { DAY_MS, KST_OFFSET_MS, kstDay } from '@/lib/time';

const MINUTE_MS = 60_000;
const HOUR_MS = 60 * MINUTE_MS;

/**
 * 박스 차트 봉 간격(design I8·D17, #199 D9). 순서는 화면 버튼 순서(1분·1시간·1일), 기본은 1시간.
 * 1분봉 = 최근 24시간 한 번 + 10초마다 최근 10분, 1시간봉 = 최근 30일 한 번 + 60초마다 최근 3시간,
 * 1일봉 = 최근 56일 한 번 + 5분마다 최근 3일. 1일봉 창·덩어리 56일은 박스 API 한도(60일, 요청은 창 날짜 수 + 1일) 안이다.
 * 과거 구간(#181 H1): 왼쪽 끝으로 끌면 `chunkMs` 씩 `historyMaxMs` 전까지 더 받는다.
 * `unitMinutes` 는 봉 하나의 분 수 — 백필 판정(분당 평균 표본 수)의 분모다.
 */
export const BOX_INTERVALS = [
  {
    value: '1m',
    label: '1분',
    refreshMs: 10_000,
    windowMs: DAY_MS,
    tailMs: 10 * MINUTE_MS,
    unitMs: MINUTE_MS,
    unitMinutes: 1,
    chunkMs: DAY_MS,
    historyMaxMs: 7 * DAY_MS,
  },
  {
    value: '1h',
    label: '1시간',
    refreshMs: 60_000,
    windowMs: 30 * DAY_MS,
    tailMs: 3 * HOUR_MS,
    unitMs: HOUR_MS,
    unitMinutes: 60,
    chunkMs: 30 * DAY_MS,
    historyMaxMs: 365 * DAY_MS,
  },
  {
    value: '1d',
    label: '1일',
    refreshMs: 300_000,
    windowMs: 56 * DAY_MS,
    tailMs: 3 * DAY_MS,
    unitMs: DAY_MS,
    unitMinutes: 1440,
    chunkMs: 56 * DAY_MS,
    historyMaxMs: 365 * DAY_MS,
  },
] as const;

export type BoxInterval = (typeof BOX_INTERVALS)[number]['value'];

/** 차트가 그리는 한 시점의 데이터. `range` 는 마지막으로 성공한 박스 조회(없으면 null). */
export interface BoxChartData {
  rows: AggregationRow[];
  range: BoxRange | null;
  /** 이번 박스 조회가 실패했다(이전 박스는 `range` 에 남는다) */
  boxError: boolean;
  /** 이번 집계 조회가 실패해 `rows` 가 이전 데이터다. 다음 조회가 성공하면 꺼진다 (D20) */
  aggregationError: boolean;
  /** 행이 덮는 구간 시작(ISO). 폴링이 이보다 이른 행을 버리고, 과거 조회는 여기서부터 앞으로 받는다(#181 H4) */
  windowFrom: string;
  /** 과거 구간을 한 번이라도 붙였다 — 폴링이 `windowFrom` 을 창 시작으로 밀지 않는다 */
  historyLoaded: boolean;
  /** 과거 끝(집계 0행·상한 도달). 이 간격에서는 더 조회하지 않는다(H3) */
  historyEnd: boolean;
  /** 마지막 과거 조회가 실패했다. 다음 과거 조회가 성공하면 꺼진다(H2) */
  historyError: boolean;
}

export interface BoxChartDeps {
  fetchAggregation(interval: BoxInterval, from: Date, to: Date): Promise<AggregationRow[]>;
  fetchBoxRange(from: string, to: string): Promise<BoxRange>;
}

/**
 * 봉 단위로 내린다(KST 기준). 1분·1시간은 KST 오프셋(9시간)이 단위의 배수라 UTC 내림과 같고, 1일만 KST 자정으로 내려간다
 * — 1일봉 시각(집계 KST 날짜)과 박스 날 시작이 KST 자정이다(#199 D9).
 */
const floorTo = (epochMs: number, unitMs: number) =>
  new Date(Math.floor((epochMs + KST_OFFSET_MS) / unitMs) * unitMs - KST_OFFSET_MS);

/** 간격 설정. 화면이 갱신 주기·백필 판정 분모를 읽는다. */
export const intervalConfig = (interval: BoxInterval) => BOX_INTERVALS.find((i) => i.value === interval)!;


/**
 * 과거 덩어리를 앞에 붙인다(H6). 기존 첫 행보다 이른 행만 붙인다 — 요청 `to` 가 기존 첫 행 시각과 같아 API 가
 * 경계 행을 같이 돌려줘도 중복이 생기지 않는다. 두 입력 모두 시각 오름차순이다.
 */
export function prependRows(existing: AggregationRow[], incoming: AggregationRow[]): AggregationRow[] {
  if (existing.length === 0) return incoming;
  const first = Date.parse(existing[0].observedAt);
  const older = incoming.filter((row) => Date.parse(row.observedAt) < first);
  return older.length === 0 ? existing : [...older, ...existing];
}

/**
 * 박스 구간 합치기(H5). 요청한 날짜 구간 `[from, to)` 안의 날짜는 새 응답(박스 또는 결손)으로 갈아 끼우고, 밖의 날짜는
 * 이전 것을 둔다. `boxes`·`missingDates` 를 날짜 오름차순·중복 없이 다시 만든다(`YYYY-MM-DD` 는 사전순 = 날짜순).
 */
export function mergeBoxRange(prev: BoxRange | null, incoming: BoxRange, from: string, to: string): BoxRange {
  const inRequest = (date: string) => date >= from && date < to;
  const byDate = new Map<string, BoxRange['boxes'][number] | null>();
  for (const date of prev?.missingDates ?? []) if (!inRequest(date)) byDate.set(date, null);
  for (const box of prev?.boxes ?? []) if (!inRequest(box.boxDate)) byDate.set(box.boxDate, box);
  for (const date of incoming.missingDates) byDate.set(date, null);
  for (const box of incoming.boxes) byDate.set(box.boxDate, box);

  const boxes: BoxRange['boxes'] = [];
  const missingDates: string[] = [];
  for (const date of [...byDate.keys()].sort()) {
    const box = byDate.get(date);
    if (box) boxes.push(box);
    else missingDates.push(date);
  }
  return { boxes, missingDates };
}

/** 자르는 시각의 KST 날짜보다 이른 박스 날짜를 버린다(그 날짜 자체는 창 시작 날 박스라 남긴다). */
function dropBoxDatesBefore(range: BoxRange, date: string): BoxRange {
  return {
    boxes: range.boxes.filter((box) => box.boxDate >= date),
    missingDates: range.missingDates.filter((d) => d >= date),
  };
}

/**
 * 한 번의 폴링(design I8). 집계와 박스 구간을 함께 받는다 — 박스는 하루 한 번 바뀌므로 매 조회마다 다시 받아 날짜
 * 경계·00:05 계산을 따라잡는다. 이전 행이 없으면 창 전체, 있으면 최근 구간만 받아 `mergeAggregationRows` 로 합친다.
 * 탭이 잠들어 마지막 행이 최근 구간보다 오래면 그 사이가 비지 않게 마지막 행 시각(창 시작보다 앞서면 창 시작)부터 받는다.
 *
 * 자르기(#181 H4): 과거를 안 불렀으면 창 시작 이전 행·박스 날짜를 버려 창이 지금과 함께 밀린다. 과거를 불렀으면
 * `windowFrom` 으로 잘라 사용자가 불러온 과거를 지킨다. 박스 요청은 어느 쪽이든 최근 창(60일 한도 안)이고
 * `mergeBoxRange` 로 이전 구간에 합친다. 과거 필드는 그대로 넘긴다. 과거를 불렀어도 마지막 행이 창 시작보다 이르면
 * (창보다 오래 잠듦) 과거를 버리고 창 전체를 다시 받는다.
 *
 * - 집계 실패: 이전 행이 없으면 거부(패널 오류, 다음 주기 재시도), 있으면 이전 행 유지 + `aggregationError`
 * - 박스 실패: 이전 박스 유지 + `boxError`
 */
export async function loadBoxChart(
  interval: BoxInterval,
  now: Date,
  previous: BoxChartData | null,
  deps: BoxChartDeps,
): Promise<BoxChartData> {
  const config = intervalConfig(interval);
  const windowStart = floorTo(now.getTime() - config.windowMs, config.unitMs);
  // 과거를 불렀는데 창보다 오래 잠들었다 깨면 최근 구간만 받아서는 중간이 영영 빈다 — 과거를 버리고 처음부터 받는다
  const prev = asleepWithHistory(previous, windowStart) ? null : previous;
  const full = prev == null || prev.rows.length === 0;
  const from = full ? windowStart : tailFrom(prev.rows, now, windowStart, config);
  const boxDates = kstBoxDateRange(windowStart, now);

  const [agg, box] = await Promise.allSettled([
    deps.fetchAggregation(interval, from, now),
    deps.fetchBoxRange(boxDates.from, boxDates.to),
  ]);

  if (agg.status === 'rejected' && full) throw agg.reason;
  const merged =
    agg.status === 'fulfilled'
      ? full
        ? agg.value
        : mergeAggregationRows(prev!.rows, agg.value, 'append')
      : prev!.rows;
  const historyLoaded = prev?.historyLoaded ?? false;
  const cutoff = historyLoaded ? new Date(prev!.windowFrom) : windowStart;
  const range =
    box.status === 'fulfilled'
      ? dropBoxDatesBefore(mergeBoxRange(prev?.range ?? null, box.value, boxDates.from, boxDates.to), kstDay(cutoff))
      : (prev?.range ?? null);

  return {
    rows: merged.filter((row) => Date.parse(row.observedAt) >= cutoff.getTime()),
    range,
    boxError: box.status === 'rejected',
    aggregationError: agg.status === 'rejected',
    windowFrom: cutoff.toISOString(),
    historyLoaded,
    historyEnd: prev?.historyEnd ?? false,
    historyError: prev?.historyError ?? false,
  };
}

/**
 * 과거 한 덩어리(#181 H1~H3). `[windowFrom - chunkMs, windowFrom)` 집계와 그 구간에 걸치는 박스 날짜를 함께 받아
 * 앞에 붙인다. `from` 은 상한(`now - historyMaxMs`, 봉 단위 내림)보다 앞서지 않는다.
 *
 * - 상한에 이미 닿았거나 기존 첫 행보다 이른 행이 없음: `historyEnd` 만 켠다(행·박스·`windowFrom` 그대로)
 * - 박스 구간이 없음(박스 조회 실패 상태): 조회하지 않고 `historyError` — 박스가 돌아온 뒤 다시 받는다
 * - 집계·박스 중 하나라도 실패: 아무것도 붙이지 않고 `historyError` — 다음 트리거가 같은 구간을 다시 받는다
 * - 성공: `windowFrom` 을 앞으로 옮기고 `historyLoaded`. 상한까지 받았으면 `historyEnd`
 */
export async function loadBoxHistory(
  interval: BoxInterval,
  now: Date,
  prev: BoxChartData,
  deps: BoxChartDeps,
): Promise<BoxChartData> {
  const config = intervalConfig(interval);
  const to = new Date(prev.windowFrom);
  const limit = floorTo(now.getTime() - config.historyMaxMs, config.unitMs);
  if (to.getTime() <= limit.getTime()) return { ...prev, historyEnd: true, historyError: false };
  // 박스 구간이 아예 없으면(박스 조회 실패 상태) 과거 박스만 붙어 마지막 과거 날 박스가 최근까지 늘어난다 — 붙이지 않는다
  if (prev.range == null) return { ...prev, historyError: true };

  const from = new Date(Math.max(to.getTime() - config.chunkMs, limit.getTime()));
  const boxDates = kstBoxDateRange(from, to);
  const [agg, box] = await Promise.allSettled([
    deps.fetchAggregation(interval, from, to),
    deps.fetchBoxRange(boxDates.from, boxDates.to),
  ]);

  if (agg.status === 'rejected' || box.status === 'rejected') return { ...prev, historyError: true };
  // 서버는 `to` 버킷(기존 첫 행)도 돌려준다 — 그보다 이른 행이 없으면 끝이다
  const rows = prependRows(prev.rows, agg.value);
  if (rows.length === prev.rows.length) return { ...prev, historyEnd: true, historyError: false };

  return {
    ...prev,
    rows,
    range: mergeBoxRange(prev.range, box.value, boxDates.from, boxDates.to),
    windowFrom: from.toISOString(),
    historyLoaded: true,
    historyEnd: from.getTime() === limit.getTime(),
    historyError: false,
  };
}

function asleepWithHistory(prev: BoxChartData | null, windowStart: Date): boolean {
  if (prev == null || !prev.historyLoaded || prev.rows.length === 0) return false;
  return Date.parse(prev.rows[prev.rows.length - 1].observedAt) < windowStart.getTime();
}

/** 최근 구간 시작. 마지막 행이 그보다 오래면 마지막 행 시각부터(공백 재조회), 창 시작보다 앞서지는 않는다. */
function tailFrom(
  rows: AggregationRow[],
  now: Date,
  windowStart: Date,
  config: { tailMs: number; unitMs: number },
): Date {
  const tail = floorTo(now.getTime() - config.tailMs, config.unitMs);
  const last = floorTo(Date.parse(rows[rows.length - 1].observedAt), config.unitMs);
  if (last >= tail) return tail;
  return last > windowStart ? last : windowStart;
}

interface AggregationResponse {
  data: AggregationRow[];
  hasMore: boolean;
}

/** 실제 API 로 묶은 의존성. 심볼은 BTC 하나(대시보드 차트와 같다). */
export function boxChartApi(symbol: string): BoxChartDeps {
  return {
    fetchAggregation: async (interval, from, to) => {
      const query = new URLSearchParams({ interval, from: from.toISOString(), to: to.toISOString() });
      const res = await apiClient<AggregationResponse>(
        `/premiums/aggregation/${encodeURIComponent(symbol)}?${query}`,
      );
      return res.data ?? [];
    },
    fetchBoxRange: (from, to) => fetchBoxRange(symbol, from, to),
  };
}

