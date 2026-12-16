import { describe, it, expect } from 'vitest';
import type { Box, BoxPosition, BoxToday } from '@/lib/box/boxApi';
import type { CurrentPremium } from './premiumCardApi';
import { boxGauge, entryComparison, marketLine, positionBadge, premiumStatus } from './premiumCard';

const BOX: Box = {
  boxDate: '2026-12-15',
  windowFrom: '2026-11-14T15:00:00Z',
  windowTo: '2026-12-14T15:00:00Z',
  entry: { percentile: 0.3, value: 1.7183 },
  mid: { percentile: 0.5, value: 1.9723 },
  exit: { percentile: 0.8, value: 2.9266 },
  high: 7.9198,
  low: 0.7776,
  sampleCount: 42711,
  expectedCount: 43200,
  computedAt: '2026-12-15T00:47:36Z',
};

function today(rate: number | null, position: BoxPosition | null, opts: { box?: Box | null; fresh?: boolean } = {}): BoxToday {
  return {
    boxDate: '2026-12-15',
    box: opts.box === undefined ? BOX : opts.box,
    current: rate == null ? null : { rate, observedAt: '2026-12-15T05:42:22Z', fresh: opts.fresh ?? true },
    position,
    distanceToEntry: null,
    distanceToExit: null,
  };
}

const within = (percentile: number): BoxPosition => ({ kind: 'WITHIN', percentile });

describe('위치 배지', () => {
  it('P30 미만이면 진입 구간', () => {
    expect(positionBadge(today(1.58, within(25)), 1.58)).toEqual({ text: '약 P25 · 진입 구간', zone: 'entry' });
  });

  it('P30~P80 사이면 박스 안', () => {
    expect(positionBadge(today(2.2, within(60)), 2.2)).toEqual({ text: '약 P60 · 박스 안', zone: 'inside' });
  });

  it('P80 초과면 정리 구간', () => {
    expect(positionBadge(today(3.1, within(85)), 3.1)).toEqual({ text: '약 P85 · 정리 구간', zone: 'exit' });
  });

  it('P30·P80 과 같으면 박스 안이다(미만·초과만 구간)', () => {
    expect(positionBadge(today(1.7183, within(30)), 1.7183).zone).toBe('inside');
    expect(positionBadge(today(2.9266, within(80)), 2.9266).zone).toBe('inside');
  });

  it('30일 최고 위·최저 아래는 그 문구에 구역을 붙인다', () => {
    expect(positionBadge(today(8, { kind: 'ABOVE_HIGH', percentile: null }), 8)).toEqual({
      text: '30일 최고 위 · 정리 구간',
      zone: 'exit',
    });
    expect(positionBadge(today(0.5, { kind: 'BELOW_LOW', percentile: null }), 0.5)).toEqual({
      text: '30일 최저 아래 · 진입 구간',
      zone: 'entry',
    });
  });

  it('오늘 박스가 없으면 계산 시각 안내', () => {
    expect(positionBadge(today(1.58, null, { box: null }), 1.58)).toEqual({ text: '오늘 박스 없음 · 00:05 계산', zone: null });
  });

  it('위치가 없고 시세도 없으면 시세 없음', () => {
    expect(positionBadge(today(null, null), null)).toEqual({ text: '시세 없음', zone: null });
  });

  it('위치가 없고 시세가 오래됐으면 시세 지연', () => {
    expect(positionBadge(today(1.58, null, { fresh: false }), 1.58)).toEqual({ text: '시세 지연', zone: null });
  });

  it('구역은 카드의 현재값으로 정한다(박스 API 의 rate 가 아니라)', () => {
    expect(positionBadge(today(1.8, within(32)), 1.7).zone).toBe('entry');
  });
});

const LEVELS = { p30: 1, p50: 1.5, p80: 2 };

describe('막대 배치', () => {
  it('기본 범위는 [P30 − 0.3·span, P80 + 0.3·span]', () => {
    const g = boxGauge(LEVELS, 1.5);
    expect(g.ticks.map((t) => [t.kind, t.pct])).toEqual([
      ['p30', 18.75],
      ['p50', 50],
      ['p80', 81.25],
    ]);
    expect(g.ticks.map((t) => t.label)).toEqual(['P30 1.00', 'P50 1.50', 'P80 2.00']);
    expect(g.zones).toEqual({ entryPct: 18.75, exitPct: 81.25 });
    expect(g.current).toMatchObject({ value: 1.5, pct: 50, clamped: false });
    expect(g.entry).toBeUndefined();
  });

  it('현재·진입이 기본 범위 안이면 범위가 그대로다', () => {
    const g = boxGauge(LEVELS, 1.6, 1.3);
    expect(g.ticks[0].pct).toBe(18.75);
    expect(g.current?.pct).toBeCloseTo(56.25);
    expect(g.entry?.pct).toBeCloseTo(37.5);
  });

  it('현재가 아래로 나가면 그 값 − 0.1·span 까지 넓힌다', () => {
    const g = boxGauge(LEVELS, 0.5);
    // 범위 [0.4, 2.3]
    expect(g.current?.pct).toBeCloseTo((0.1 / 1.9) * 100);
    expect(g.ticks[0].pct).toBeCloseTo((0.6 / 1.9) * 100);
    expect(g.current?.clamped).toBe(false);
  });

  it('한쪽으로 span 넘게 넓히지 않고, 그 너머 표식은 끝에 붙인다', () => {
    const g = boxGauge(LEVELS, 10);
    // 범위 [0.7, 3] — 상한 = P80 + span
    expect(g.ticks[2].pct).toBeCloseTo((1.3 / 2.3) * 100);
    expect(g.current).toMatchObject({ value: 10, pct: 100, clamped: true });

    const low = boxGauge(LEVELS, 1.5, -5);
    expect(low.entry).toMatchObject({ value: -5, pct: 0, clamped: true });
  });

  it('P30 = P80 이면 span 0.1 로 그린다', () => {
    const g = boxGauge({ p30: 2, p50: 2, p80: 2 }, 2);
    expect(g.ticks.map((t) => t.pct)).toEqual([50, 50, 50]);
    expect(g.current?.pct).toBe(50);
    // 세 눈금이 한 자리 — 라벨은 하나만 남긴다
    expect(g.ticks.map((t) => t.label)).toEqual([null, null, 'P80']);
  });

  it('양 끝 거리는 레벨 − 현재', () => {
    const g = boxGauge({ p30: 1.7183, p50: 1.9723, p80: 2.9266 }, 1.58);
    expect(g.toEntry).toBe('+0.14%p');
    expect(g.toExit).toBe('+1.35%p');
    const none = boxGauge(LEVELS, null);
    expect(none.current).toBeUndefined();
    expect(none.toEntry).toBeNull();
    expect(none.toExit).toBeNull();
  });

  it('두 표식 라벨이 막대 폭에서 겹치면 ▼진입 라벨을 한 줄 위로', () => {
    // 현재 50%, 진입 37.5% — 폭 600 에서 75px, 폭 300 에서 37.5px 떨어진다. 라벨 "현재 1.50" ≈ 57px
    const wide = boxGauge(LEVELS, 1.5, 1.3, 600);
    expect(wide.current?.row).toBe(0);
    expect(wide.entry?.row).toBe(0);

    const narrow = boxGauge(LEVELS, 1.5, 1.3, 300);
    expect(narrow.current?.row).toBe(0);
    expect(narrow.entry?.row).toBe(1);
  });

  it('끝에 붙은 두 표식도 겹치면 줄을 나눈다', () => {
    const g = boxGauge(LEVELS, 10, 9, 600);
    expect(g.current).toMatchObject({ pct: 100, row: 0 });
    expect(g.entry).toMatchObject({ pct: 100, row: 1 });
  });

  it('막대 밖으로 나갈 라벨은 안쪽으로 뻗는다', () => {
    expect(boxGauge(LEVELS, 1.5).current?.align).toBe('center');
    expect(boxGauge(LEVELS, 10).current?.align).toBe('end');
    expect(boxGauge(LEVELS, 1.5, -5).entry?.align).toBe('start');
    expect(boxGauge(LEVELS, 1.5).current?.label).toBe('현재 1.50');
  });

  it('눈금 라벨이 겹치면 이름만, 그래도 겹치면 P50 라벨을 뺀다', () => {
    expect(boxGauge(LEVELS, 1.5, undefined, 600).ticks.map((t) => t.label)).toEqual(['P30 1.00', 'P50 1.50', 'P80 2.00']);
    expect(boxGauge(LEVELS, 1.5, undefined, 120).ticks.map((t) => t.label)).toEqual(['P30', 'P50', 'P80']);
    expect(boxGauge(LEVELS, 1.5, undefined, 60).ticks.map((t) => t.label)).toEqual(['P30', null, 'P80']);
  });
});

const PREMIUM: CurrentPremium = {
  symbol: 'BTC',
  premiumRate: 1.31,
  koreaPrice: 60297000,
  foreignPrice: 44429.15,
  foreignPriceInKrw: 59518899.9,
  fxRate: 1339.63625,
  observedAt: '2026-12-15T05:42:22.000Z',
};
const OBSERVED = Date.parse(PREMIUM.observedAt);

describe('시세 상태', () => {
  it('10초 이내면 실시간, 넘으면 지연', () => {
    expect(premiumStatus(PREMIUM, false, OBSERVED + 10_000)).toEqual({ kind: 'ok', label: '실시간' });
    expect(premiumStatus(PREMIUM, false, OBSERVED + 10_001)).toEqual({ kind: 'warn', label: '지연' });
  });

  it('마지막 조회가 실패하면 데이터 유무에 따라 갱신 실패 / 불러올 수 없음', () => {
    expect(premiumStatus(PREMIUM, true, OBSERVED)).toEqual({ kind: 'crit', label: '갱신 실패' });
    expect(premiumStatus(null, true, OBSERVED)).toEqual({ kind: 'crit', label: '불러올 수 없음' });
  });

  it('첫 응답 전에는 상태가 없다', () => {
    expect(premiumStatus(null, false, OBSERVED)).toBeNull();
  });
});

describe('진입 대비·시세 한 줄', () => {
  it('진입 대비 = 현재 − 진입, 부호 색', () => {
    expect(entryComparison(1.58, 1.3)).toEqual({ entryText: '1.30%', diffText: '+0.28%p', tone: 'up' });
    expect(entryComparison(1.1, 1.3)).toEqual({ entryText: '1.30%', diffText: '-0.20%p', tone: 'down' });
    expect(entryComparison(1.58, undefined)).toBeNull();
    expect(entryComparison(null, 1.3)).toBeNull();
  });

  it('빗썸 · 바이낸스(USDT) · 환율', () => {
    expect(marketLine(PREMIUM)).toEqual(['빗썸 60,297,000', '바이낸스 44,429.15 USDT', '환율 1,339.64']);
  });

  it('환율 줄은 원/달러 환율을 소수 둘째 자리 원 단위로 보인다', () => {
    expect(marketLine({ ...PREMIUM, fxRate: 1380.5 })[2]).toBe('환율 1,380.50');
    expect(marketLine({ ...PREMIUM, fxRate: 1400 })[2]).toBe('환율 1,400.00');
    expect(marketLine({ ...PREMIUM, fxRate: 1339.63625 })[2]).toBe('환율 1,339.64');
  });
});
