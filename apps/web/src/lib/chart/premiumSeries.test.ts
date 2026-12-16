import { describe, it, expect } from 'vitest';
import { mergeAggregationRows, toPremiumSeries, type AggregationRow } from './premiumSeries';
import { KST_OFFSET_SEC, toKstChartTime } from '@/lib/time';

function row(observedAt: string, close: number, fxRate: number | null): AggregationRow {
  return { observedAt, close, fxRate };
}

const epoch = (iso: string) => Date.parse(iso) / 1000;

describe('toPremiumSeries', () => {
  it('환율 결손 시각은 whitespace 점으로 두어 두 계열의 시각 배열을 같게 한다', () => {
    const rows = [
      row('2026-12-02T00:00:00Z', 1.1, 1400),
      row('2026-12-02T00:01:00Z', 1.2, null),
      row('2026-12-02T00:02:00Z', 1.3, 1401),
    ];

    const { premium, fx } = toPremiumSeries(rows);

    expect(premium).toHaveLength(3);
    expect(fx).toHaveLength(3);
    expect(fx[1]).not.toHaveProperty('value');
    expect(fx.map((p) => p.time)).toEqual(premium.map((p) => p.time));
    expect(premium.map((p) => p.value)).toEqual([1.1, 1.2, 1.3]);
    expect(fx[0]).toEqual({ time: epoch('2026-12-02T00:00:00Z') + 32400, value: 1400 });
  });

  it('시각은 observedAt epoch 초에 KST 9시간을 더한 값이다', () => {
    expect(KST_OFFSET_SEC).toBe(32400);
    expect(toKstChartTime('2026-12-02T15:00:00Z')).toBe(epoch('2026-12-02T15:00:00Z') + 32400);
    expect(toKstChartTime('2026-12-03T00:00:00+09:00')).toBe(epoch('2026-12-02T15:00:00Z') + 32400);
  });

  it('역순·중복 입력은 시각 오름차순으로 정리하고 같은 시각은 뒤 행이 이긴다', () => {
    const rows = [
      row('2026-12-02T00:02:00Z', 1.3, 1401),
      row('2026-12-02T00:00:00Z', 1.1, 1400),
      row('2026-12-02T00:02:00Z', 1.4, 1402),
    ];

    const { premium, fx } = toPremiumSeries(rows);

    expect(premium.map((p) => p.value)).toEqual([1.1, 1.4]);
    expect(fx.map((p) => ('value' in p ? p.value : null))).toEqual([1400, 1402]);
  });
});

describe('mergeAggregationRows → toPremiumSeries (폴링·과거 구간 경로, CR2)', () => {
  const base = [
    row('2026-12-02T00:00:00Z', 1.1, 1400),
    row('2026-12-02T00:01:00Z', 1.2, null),
    row('2026-12-02T00:02:00Z', 1.3, 1401),
  ];

  it('폴링 append 로 환율만 없는 새 시각이 들어와도 두 계열 시각 배열이 같고 그 점은 whitespace 다', () => {
    // 폴링은 최근 구간을 다시 받는다: 00:02 는 갱신값, 00:03 은 환율이 아직 없는 새 분봉
    const polled = [row('2026-12-02T00:02:00Z', 1.35, 1401.5), row('2026-12-02T00:03:00Z', 1.4, null)];

    const { premium, fx } = toPremiumSeries(mergeAggregationRows(base, polled, 'append'));

    expect(premium.map((p) => p.value)).toEqual([1.1, 1.2, 1.35, 1.4]);
    expect(fx.map((p) => p.time)).toEqual(premium.map((p) => p.time));
    expect(fx[3]).toEqual({ time: epoch('2026-12-02T00:03:00Z') + 32400 });
    expect(fx[2]).toEqual({ time: epoch('2026-12-02T00:02:00Z') + 32400, value: 1401.5 });
  });

  it('과거 구간 prepend 도 두 계열에 같은 시각 집합으로 들어간다', () => {
    const past = [row('2026-12-01T23:58:00Z', 1.0, null), row('2026-12-01T23:59:00Z', 1.05, 1399)];

    const { premium, fx } = toPremiumSeries(mergeAggregationRows(base, past, 'prepend'));

    expect(premium).toHaveLength(5);
    expect(fx.map((p) => p.time)).toEqual(premium.map((p) => p.time));
    expect(fx[0]).not.toHaveProperty('value');
  });

  it('빈 폴링 응답은 기존 행을 그대로 둔다', () => {
    expect(mergeAggregationRows(base, [], 'append')).toEqual(base);
  });
});
