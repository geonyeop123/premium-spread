import type { StatusKind } from '@/components/StatTile';
import type { Box, BoxToday } from '@/lib/box/boxApi';
import { positionText } from '@/lib/box/boxTiles';
import { formatKrw, formatPercent, formatSignedPercentPoint, formatUsd, toneOf, type Tone } from '@/lib/format';
import type { CurrentPremium } from './premiumCardApi';

/** 김프 카드 계산 (docs/work/issue-200-premium-card/design.md D2~D9). 화면과 무관한 순수 함수만 둔다. */

/** 현재값 신선도 기준 — `PremiumDisplay`·박스 설계 D2 와 같다. */
export const FRESH_MS = 10_000;

export interface CardStatus {
  kind: StatusKind;
  label: string;
}

/** 숫자 줄 끝 상태 점 (D7). 첫 응답 전에는 null. */
export function premiumStatus(premium: CurrentPremium | null, error: boolean, now: number): CardStatus | null {
  if (premium == null) return error ? { kind: 'crit', label: '불러올 수 없음' } : null;
  if (error) return { kind: 'crit', label: '갱신 실패' };
  return now - Date.parse(premium.observedAt) <= FRESH_MS
    ? { kind: 'ok', label: '실시간' }
    : { kind: 'warn', label: '지연' };
}

export type Zone = 'entry' | 'inside' | 'exit';

const ZONE_TEXT: Record<Zone, string> = { entry: '진입 구간', inside: '박스 안', exit: '정리 구간' };

/** 진입선 미만 = 진입 구간, 정리선 초과 = 정리 구간. 경계값은 박스 안이다 (D3). */
export function zoneOf(rate: number, box: Pick<Box, 'entry' | 'exit'>): Zone {
  if (rate < box.entry.value) return 'entry';
  if (rate > box.exit.value) return 'exit';
  return 'inside';
}

export const NO_BOX_TEXT = '오늘 박스 없음 · 00:05 계산';

export interface PositionBadge {
  text: string;
  /** 문구 색을 정할 구역. 박스 없음·사유 문구는 null */
  zone: Zone | null;
}

/**
 * 위치 배지 "{위치} · {구역}" (D3). 위치 백분위는 박스 API 의 것, 구역은 카드의 현재값(`rate`)으로 정한다.
 * `rate` 가 없으면 박스 API 의 현재값으로 대신한다.
 */
export function positionBadge(today: BoxToday, rate: number | null): PositionBadge {
  const { box, position, current } = today;
  if (box == null) return { text: NO_BOX_TEXT, zone: null };
  if (position == null) {
    if (current == null) return { text: '시세 없음', zone: null };
    if (!current.fresh) return { text: '시세 지연', zone: null };
    return { text: '—', zone: null };
  }
  const shown = rate ?? current?.rate;
  if (shown == null) return { text: positionText(position), zone: null };
  const zone = zoneOf(shown, box);
  return { text: `${positionText(position)} · ${ZONE_TEXT[zone]}`, zone };
}

export interface GaugeLevels {
  p30: number;
  p50: number;
  p80: number;
  /** 눈금 이름. 기본은 P30·P50·P80 — 실제 박스는 `levelLabel` 로 넘긴다 */
  names?: { p30: string; p50: string; p80: string };
}

export type LabelAlign = 'start' | 'center' | 'end';

export interface GaugeMarker {
  value: number;
  /** 막대 왼쪽 끝 기준 백분율(0~100) */
  pct: number;
  /** 막대 범위 밖이라 끝에 붙였는지 */
  clamped: boolean;
  /** 라벨을 삼각형 기준 어느 쪽에 둘지 (D5) */
  align: LabelAlign;
}

export interface GaugeTick {
  kind: 'p30' | 'p50' | 'p80';
  label: string;
  pct: number;
}

export interface BoxGauge {
  ticks: GaugeTick[];
  zones: { entryPct: number; exitPct: number };
  current?: GaugeMarker;
  entry?: GaugeMarker;
  /** "진입선까지" = P30 − 현재 */
  toEntry: string | null;
  /** "정리선까지" = P80 − 현재 */
  toExit: string | null;
}

const MIN_SPAN = 0.1;
const BASE_PAD = 0.3;
const MARKER_PAD = 0.1;
const MAX_EXTEND = 1;
const CLOSE_PCT = 12;
const EDGE_PCT = 6;

const round4 = (v: number) => Math.round(v * 10_000) / 10_000;
const num2 = (v: number) => formatPercent(v).slice(0, -1);

/**
 * 박스 위치 막대 배치 (D4·D5). 범위는 [P30 − 0.3·span, P80 + 0.3·span] 이고, 현재·진입이 밖이면 그 값 ± 0.1·span 까지
 * 넓히되 한쪽으로 span 을 넘지 않는다. 그 너머 표식은 막대 끝에 붙인다.
 */
export function boxGauge(levels: GaugeLevels, rate: number | null, entry?: number): BoxGauge {
  const { p30, p50, p80 } = levels;
  const names = levels.names ?? { p30: 'P30', p50: 'P50', p80: 'P80' };
  const wide = p80 - p30 >= MIN_SPAN;
  const span = wide ? p80 - p30 : MIN_SPAN;
  // P30 = P80 처럼 폭이 거의 없으면 가운데를 기준으로 MIN_SPAN 폭을 만든다
  const left = wide ? p30 : (p30 + p80) / 2 - MIN_SPAN / 2;
  const right = wide ? p80 : (p30 + p80) / 2 + MIN_SPAN / 2;
  let lo = left - BASE_PAD * span;
  let hi = right + BASE_PAD * span;
  for (const v of [rate, entry]) {
    if (v == null) continue;
    if (v - MARKER_PAD * span < lo) lo = Math.max(v - MARKER_PAD * span, left - MAX_EXTEND * span);
    if (v + MARKER_PAD * span > hi) hi = Math.min(v + MARKER_PAD * span, right + MAX_EXTEND * span);
  }
  const pct = (v: number) => round4(Math.min(100, Math.max(0, ((v - lo) / (hi - lo)) * 100)));
  const marker = (v: number): GaugeMarker => ({ value: v, pct: pct(v), clamped: v < lo || v > hi, align: 'center' });

  const current = rate == null ? undefined : marker(rate);
  const entryMarker = entry == null ? undefined : marker(entry);
  if (current && entryMarker && Math.abs(current.pct - entryMarker.pct) < CLOSE_PCT) {
    // 같은 위치면 현재를 오른쪽으로 본다
    const currentIsRight = current.pct >= entryMarker.pct;
    current.align = currentIsRight ? 'start' : 'end';
    entryMarker.align = currentIsRight ? 'end' : 'start';
  }
  // 막대 끝 가까이에서는 라벨이 카드 밖으로 나가지 않게 안쪽으로 뻗는다
  for (const m of [current, entryMarker]) {
    if (m == null) continue;
    if (m.pct < EDGE_PCT && m.align !== 'start') m.align = 'start';
    else if (m.pct > 100 - EDGE_PCT && m.align !== 'end') m.align = 'end';
  }

  return {
    ticks: [
      { kind: 'p30', label: `${names.p30} ${num2(p30)}`, pct: pct(p30) },
      { kind: 'p50', label: `${names.p50} ${num2(p50)}`, pct: pct(p50) },
      { kind: 'p80', label: `${names.p80} ${num2(p80)}`, pct: pct(p80) },
    ],
    zones: { entryPct: pct(p30), exitPct: pct(p80) },
    current,
    entry: entryMarker,
    toEntry: rate == null ? null : formatSignedPercentPoint(p30 - rate),
    toExit: rate == null ? null : formatSignedPercentPoint(p80 - rate),
  };
}

/** 표식 라벨 숫자 — 소수 2자리, % 없이 (시안 "현재 1.58") */
export const markerNumber = num2;

export interface EntryComparison {
  entryText: string;
  diffText: string;
  tone: Tone;
}

/** "진입 {x}% 대비 ±{y}%p", y = 현재 − 진입 (D8). 진입·현재 중 하나라도 없으면 null. */
export function entryComparison(rate: number | null, entry?: number): EntryComparison | null {
  if (rate == null || entry == null) return null;
  const diff = rate - entry;
  return { entryText: formatPercent(entry), diffText: formatSignedPercentPoint(diff), tone: toneOf(diff) };
}

/** 아래 작은 한 줄 (D9). 구분점은 화면이 넣는다. */
export function marketLine(premium: CurrentPremium): string[] {
  return [
    `빗썸 ${formatKrw(premium.koreaPrice)}`,
    `바이낸스 ${formatUsd(premium.foreignPrice)} USDT`,
    `환율 ${formatUsd(premium.fxRate)}`,
  ];
}
