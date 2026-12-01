import { apiClient } from '@/lib/api';

/** `PremiumResponse` 정본과 같은 모양. 숫자는 JSON number, 날짜는 `YYYY-MM-DD`, 시각은 ISO 문자열. */
export interface BoxLevel {
  percentile: number;
  value: number;
}

export interface Box {
  boxDate: string;
  windowFrom: string;
  windowTo: string;
  entry: BoxLevel;
  mid: BoxLevel;
  exit: BoxLevel;
  high: number;
  low: number;
  sampleCount: number;
  expectedCount: number;
  computedAt: string;
}

export interface BoxRange {
  boxes: Box[];
  missingDates: string[];
}

export interface BoxPosition {
  kind: 'WITHIN' | 'ABOVE_HIGH' | 'BELOW_LOW';
  percentile: number | null;
}

export interface BoxCurrent {
  rate: number;
  observedAt: string;
  fresh: boolean;
}

export interface BoxToday {
  boxDate: string;
  box: Box | null;
  current: BoxCurrent | null;
  position: BoxPosition | null;
  distanceToEntry: number | null;
  distanceToExit: number | null;
}

/** 박스 레벨 percentile 은 0~1 소수(`0.300`). 표시는 `P30`. (BoxPosition.percentile 은 0~100 정수라 해당 없음) */
export function levelLabel(level: BoxLevel): string {
  return `P${Math.round(level.percentile * 100)}`;
}

export const KST_OFFSET_MS = 9 * 60 * 60 * 1000;
export const DAY_MS = 24 * 60 * 60 * 1000;

function utcDateString(epochMs: number): string {
  return new Date(epochMs).toISOString().slice(0, 10);
}

/** 순간의 KST `YYYY-MM-DD`. +9h 를 더한 뒤 UTC 필드만 읽으므로 시스템 시간대와 무관하다. */
export function kstDate(instant: Date): string {
  return utcDateString(instant.getTime() + KST_OFFSET_MS);
}

/** 반열림 `[from,to)` — to 는 end 의 KST 날짜 + 1일 (D1·D17). */
export function kstBoxDateRange(start: Date, end: Date): { from: string; to: string } {
  return {
    from: kstDate(start),
    to: utcDateString(end.getTime() + KST_OFFSET_MS + DAY_MS),
  };
}

export function fetchBoxRange(symbol: string, from: string, to: string): Promise<BoxRange> {
  const query = new URLSearchParams({ from, to });
  return apiClient<BoxRange>(`/premiums/box/${encodeURIComponent(symbol)}?${query}`);
}

export function fetchTodayBox(symbol: string): Promise<BoxToday> {
  return apiClient<BoxToday>(`/premiums/box/${encodeURIComponent(symbol)}/today`);
}
