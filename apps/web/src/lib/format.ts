/** 숫자 표기 (design D9). 김프는 소수 2자리, 차이는 %p 에 부호, 원화는 천 단위. */

export type Tone = 'up' | 'down' | 'neutral';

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

/** 국내 관례: 양수(상승) 빨강 `--up`, 음수(하락) 파랑 `--down`. 표시값(소수 2자리) 기준이라 `0.00%` 는 중립이다. */
export function toneOf(v: number): Tone {
  const shown = Number(fixed2(v));
  if (shown > 0) return 'up';
  if (shown < 0) return 'down';
  return 'neutral';
}

export const TONE_TEXT_CLASS: Record<Tone, string> = {
  up: 'text-up',
  down: 'text-down',
  neutral: 'text-foreground',
};
