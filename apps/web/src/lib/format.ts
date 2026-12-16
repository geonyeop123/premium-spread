/**
 * 숫자 표기 (design D9, #223 D10·D11). 김프는 소수 2자리, 차이는 %p 에 부호, 원화는 천 단위 정수.
 * 부호와 색은 "보이는 값"으로 정한다 — 보이는 자릿수로 반올림해 0 이면 부호도 색도 없다.
 */

export type Tone = 'up' | 'down' | 'neutral';

/** 금액이 없을 때(null) 0 대신 보이는 표식. */
export const EMPTY_AMOUNT = '—';

/** 보이는 자릿수로 반올림한 값. `-0` 은 0 으로 본다. */
function shownValue(v: number, digits: number): number {
  return Number(v.toFixed(digits)) || 0;
}

/** 보이는 값으로 부호를 붙인다. `body` 는 절댓값을 받는다. */
function withSign(v: number, digits: number, body: (abs: number) => string): string {
  const shown = shownValue(v, digits);
  if (shown > 0) return `+${body(shown)}`;
  if (shown < 0) return `-${body(-shown)}`;
  return body(0);
}

function fixed2(v: number): string {
  const s = v.toFixed(2);
  // -0.00 처럼 0 으로 반올림된 음수는 부호를 떼어 0.00 으로 쓴다
  return Number(s) === 0 ? (0).toFixed(2) : s;
}

function signed(v: number): string {
  const s = fixed2(v);
  return Number(s) > 0 ? `+${s}` : s;
}

export function formatPercent(v: number): string {
  return `${fixed2(v)}%`;
}

export function formatSignedPercent(v: number): string {
  return `${signed(v)}%`;
}

export function formatSignedPercentPoint(v: number): string {
  return `${signed(v)}%p`;
}

export function formatKrw(v: number): string {
  return v.toLocaleString('ko-KR', { maximumFractionDigits: 0 });
}

export function formatUsd(v: number): string {
  return v.toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
}

/** 부호 있는 원화. 정수로 반올림한 뒤 부호를 붙인다(0.4 → `0원`). */
export function formatSignedKrw(v: number): string {
  return `${withSign(v, 0, formatKrw)}원`;
}

/** 원 없이 부호와 천 단위(`+86,163`). 표 제목에 단위를 쓰는 칸에 쓴다. */
export function formatSignedAmount(v: number): string {
  return withSign(v, 0, formatKrw);
}

/**
 * 부호 있는 USDT 금액. 센트로 반올림해 0 이면 부호 없이 `0.00 USDT`.
 * 반올림은 옛 다리 패널과 같은 `Math.round(v*100)` 이다 — `toFixed` 는 이진 표현 탓에 2.675 를 2.67 로 내린다.
 */
export function formatSignedUsdt(v: number): string {
  return `${withSign(Math.round(v * 100) / 100, 2, formatUsd)} USDT`;
}

/** USDT 가격: 소수 최대 2자리. */
export function formatUsdtPrice(v: number): string {
  return v.toLocaleString('en-US', { maximumFractionDigits: 2 });
}

/** 원/달러 환율(원 단위): 소수 2자리. */
export function formatFxRate(v: number): string {
  return v.toLocaleString('ko-KR', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
}

/** 값이 없으면 `EMPTY_AMOUNT`, 있으면 `format` 결과. */
export function orDash<T>(value: T | null | undefined, format: (v: T) => string): string {
  return value == null ? EMPTY_AMOUNT : format(value);
}

/**
 * 국내 관례: 양수(상승) 빨강 `--up`, 음수(하락) 파랑 `--down`. 보이는 값 기준이라 `0.00%`·`0원` 은 중립이다.
 * `digits` 는 화면에 보이는 소수 자리 — 김프·USDT 는 2, 원화는 0.
 */
export function toneOf(v: number | null | undefined, digits = 2): Tone {
  if (v == null || Number.isNaN(v)) return 'neutral';
  const shown = shownValue(v, digits);
  if (shown > 0) return 'up';
  if (shown < 0) return 'down';
  return 'neutral';
}

export const TONE_TEXT_CLASS: Record<Tone, string> = {
  up: 'text-up',
  down: 'text-down',
  neutral: 'text-foreground',
};
