import { describe, expect, it } from 'vitest';
import type { AggregationRow } from './premiumSeries';
import { paintHollowCandles, toPremiumCandles } from './premiumCandles';
import { toKstChartTime } from '@/lib/time';

const HOUR = 3600;
const iso = (h: number) => new Date(Date.UTC(2026, 11, 9, h)).toISOString();
const t = (h: number) => toKstChartTime(iso(h));
const row = (h: number, count: number | null, ohlc?: Partial<AggregationRow>): AggregationRow => ({
  observedAt: iso(h),
  open: 1,
  high: 3,
  low: 0.5,
  close: 2,
  fxRate: 1400,
  count,
  ...ohlc,
});

describe('toPremiumCandles (#199 D4·D6)', () => {
  it('행을 KST 차트 시각 오름차순 봉으로 바꾸고 같은 시각은 뒤 행, close 가 없는 행은 뺀다', () => {
    const { candles } = toPremiumCandles(
      [row(2, 1800), row(0, 1800, { close: 5 }), row(1, 1800, { close: null }), row(0, 1800, { close: 7 })],
      60,
    );
    expect(candles).toEqual([
      { time: t(0), open: 1, high: 3, low: 0.5, close: 7 },
      { time: t(2), open: 1, high: 3, low: 0.5, close: 2 },
    ]);
    expect(t(2) - t(0)).toBe(2 * HOUR);
  });

  it('open·high·low 가 없으면 close 로 채운다', () => {
    const { candles } = toPremiumCandles(
      [{ observedAt: iso(0), close: 1.5, fxRate: null }, row(1, 1800, { open: null, high: undefined, low: null })],
      60,
    );
    expect(candles).toEqual([
      { time: t(0), open: 1.5, high: 1.5, low: 1.5, close: 1.5 },
      { time: t(1), open: 2, high: 2, low: 2, close: 2 },
    ]);
  });

  it('백필 봉에만 몸통 투명(color: transparent), 실시간 봉에는 color 키가 없다', () => {
    const { candles } = toPremiumCandles([row(0, 240), row(1, 1800)], 60);
    expect(candles[0]).toMatchObject({ color: 'transparent' });
    expect('color' in candles[1]).toBe(false);
  });

  it('봉 순서상 연속한 백필 봉을 구간으로 묶는다(백필 3·실시간 1·백필 1 → 구간 2개)', () => {
    const { backfillRuns } = toPremiumCandles(
      [row(0, 240), row(1, 240), row(2, 0), row(3, 1800), row(4, 100)],
      60,
    );
    expect(backfillRuns).toEqual([
      { from: t(0), to: t(2) },
      { from: t(4), to: t(4) },
    ]);
  });

  it('시간 공백이 있어도 봉 순서상 붙어 있으면 한 구간이다', () => {
    const { backfillRuns } = toPremiumCandles([row(0, 240), row(5, 240)], 60);
    expect(backfillRuns).toEqual([{ from: t(0), to: t(5) }]);
  });

  it('isBackfillAt 은 백필 봉 시각에서만 true', () => {
    const { isBackfillAt } = toPremiumCandles([row(0, 240), row(1, 1800), row(2, null)], 60);
    expect(isBackfillAt(t(0))).toBe(true);
    expect(isBackfillAt(t(1))).toBe(false);
    expect(isBackfillAt(t(2))).toBe(false);
    expect(isBackfillAt(t(0) + 1)).toBe(false);
  });

  it('행이 없으면 봉·구간이 비어 있다', () => {
    expect(toPremiumCandles([], 1)).toMatchObject({ candles: [], backfillRuns: [] });
  });
});

describe('paintHollowCandles — 속 빈 봉에 방향 색(알파 0)을 넣는다', () => {
  // lightweight-charts 는 가격 축 라벨 배경을 봉 몸통 색에서 알파를 버리고 만든다 — 'transparent' 는 검정 라벨이 된다.
  // 알파 0 의 상승/하락 색이면 몸통은 비고 라벨은 상승/하락 색이다.
  it('백필 봉만 상승(close ≥ open)은 up, 하락은 down 색의 알파 0 으로 바꾸고 실시간 봉은 그대로 둔다', () => {
    const { candles } = toPremiumCandles(
      [row(0, 240, { open: 1, close: 2 }), row(1, 240, { open: 2, close: 2 }), row(2, 240, { open: 3, close: 2 }), row(3, 1800)],
      60,
    );
    const painted = paintHollowCandles(candles, '#c8312f', '#1f5fc9');
    expect(painted.map((c) => c.color)).toEqual([
      'rgba(200, 49, 47, 0)',
      'rgba(200, 49, 47, 0)',
      'rgba(31, 95, 201, 0)',
      undefined,
    ]);
    expect(candles[0].color).toBe('transparent');
  });

  it('해석할 수 없는 토큰 색이면 transparent 를 그대로 둔다', () => {
    const { candles } = toPremiumCandles([row(0, 240)], 60);
    expect(paintHollowCandles(candles, '', 'oklch(0.6 0.1 250)')[0].color).toBe('transparent');
  });
});
