import { describe, expect, it, vi } from 'vitest';
import type { AggregationRow } from '@/lib/chart/premiumSeries';
import type { BoxRange } from './boxApi';
import { BOX_INTERVALS, loadBoxChart, loadBoxHistory, type BoxChartData, type BoxChartDeps } from './boxChartData';

const NOW = new Date('2026-12-15T05:37:12Z'); // KST 12-15 14:37:12
const DAY_MS = 86_400_000;
const RANGE: BoxRange = { boxes: [], missingDates: [] };
const row = (iso: string): AggregationRow => ({ observedAt: iso, close: 1, fxRate: 1400 });

function deps(rows: AggregationRow[] = [row('2026-10-19T15:00:00Z')]) {
  return {
    fetchAggregation: vi.fn<BoxChartDeps['fetchAggregation']>(() => Promise.resolve(rows)),
    fetchBoxRange: vi.fn<BoxChartDeps['fetchBoxRange']>(() => Promise.resolve(RANGE)),
  };
}

/** 박스 API 는 `DAYS.between(from, to) > 60` 을 거부한다(PremiumFacade.MAX_BOX_RANGE_DAYS) */
const boxSpanDays = (from: string, to: string) => (Date.parse(to) - Date.parse(from)) / DAY_MS;

describe('1일봉 (#199 D9)', () => {
  it('첫 조회는 KST 자정으로 내린 최근 56일과 그 창의 박스 날짜', async () => {
    const d = deps();
    await loadBoxChart('1d', NOW, null, d);
    // now − 56일 = 10-20 14:37 KST → KST 10-20 00:00 = 10-19T15:00Z (UTC 자정 10-20T00:00Z 가 아니다)
    expect(d.fetchAggregation).toHaveBeenCalledWith('1d', new Date('2026-10-19T15:00:00Z'), NOW);
    expect(d.fetchBoxRange).toHaveBeenCalledWith('2026-10-20', '2026-12-16');
  });

  it('1분·1시간 첫 조회 시작은 KST 내림으로 바뀌지 않는다', async () => {
    const hour = deps();
    await loadBoxChart('1h', NOW, null, hour);
    expect(hour.fetchAggregation).toHaveBeenCalledWith('1h', new Date('2026-11-15T05:00:00Z'), NOW);
    const minute = deps();
    await loadBoxChart('1m', NOW, null, minute);
    expect(minute.fetchAggregation).toHaveBeenCalledWith('1m', new Date('2026-12-14T05:37:00Z'), NOW);
  });

  it('과거 한 덩어리는 windowFrom 앞 56일', async () => {
    const prev: BoxChartData = {
      rows: [row('2026-10-19T15:00:00Z')],
      range: RANGE,
      boxError: false,
      aggregationError: false,
      windowFrom: '2026-10-19T15:00:00.000Z',
      historyLoaded: false,
      historyEnd: false,
      historyError: false,
    };
    const d = deps([row('2026-08-24T15:00:00Z')]);
    const next = await loadBoxHistory('1d', NOW, prev, d);
    expect(d.fetchAggregation).toHaveBeenCalledWith(
      '1d',
      new Date('2026-08-24T15:00:00Z'),
      new Date('2026-10-19T15:00:00Z'),
    );
    expect(next.windowFrom).toBe('2026-08-24T15:00:00.000Z');
  });

  it.each(BOX_INTERVALS.map((i) => [i.value] as const))('%s: 첫 조회·과거 덩어리의 박스 요청이 60일 이하', async (interval) => {
    const first = deps();
    const loaded = await loadBoxChart(interval, NOW, null, first);
    const [from, to] = first.fetchBoxRange.mock.calls[0];
    expect(boxSpanDays(from, to)).toBeLessThanOrEqual(60);

    const older = deps([row('2020-01-01T00:00:00Z')]);
    await loadBoxHistory(interval, NOW, loaded, older);
    const [hFrom, hTo] = older.fetchBoxRange.mock.calls[0];
    expect(boxSpanDays(hFrom, hTo)).toBeLessThanOrEqual(60);
  });
});
