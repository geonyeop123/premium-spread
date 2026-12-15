import { describe, expect, it, vi } from 'vitest';
import type { AggregationRow } from '@/lib/chart/premiumSeries';
import type { BoxRange } from './boxApi';
import { BOX_INTERVALS, loadBoxChart, type BoxChartDeps } from './boxChartData';

const NOW = new Date('2026-12-02T05:37:12Z'); // KST 12-02 14:37:12
const row = (iso: string, close = 1): AggregationRow => ({ observedAt: iso, close, fxRate: 1400 });
const RANGE: BoxRange = { boxes: [], missingDates: ['2026-12-01'] };
/** 과거 구간을 안 부른 스냅숏의 과거 필드(#181) — 이 파일의 기대는 모두 과거 미로딩 동작이다 */
const NO_HISTORY = { windowFrom: '2026-11-02T05:00:00.000Z', historyLoaded: false, historyEnd: false, historyError: false };

function deps(agg: AggregationRow[] | Error, range: BoxRange | Error = RANGE) {
  const fetchAggregation = vi.fn<BoxChartDeps['fetchAggregation']>(() =>
    agg instanceof Error ? Promise.reject(agg) : Promise.resolve(agg),
  );
  const fetchBoxRange = vi.fn<BoxChartDeps['fetchBoxRange']>(() =>
    range instanceof Error ? Promise.reject(range) : Promise.resolve(range),
  );
  return { fetchAggregation, fetchBoxRange };
}

describe('BOX_INTERVALS (design I8, D17)', () => {
  it('1분·1시간·1일 순서(#199, 시안 순서). 1일은 5분마다 갱신', () => {
    expect(BOX_INTERVALS.map((i) => [i.value, i.label, i.refreshMs, i.unitMinutes])).toEqual([
      ['1m', '1분', 10_000, 1],
      ['1h', '1시간', 60_000, 60],
      ['1d', '1일', 300_000, 1440],
    ]);
  });
});

describe('loadBoxChart — 첫 조회는 창 전체', () => {
  it('1시간봉은 최근 30일(정시로 내림)과 그 창의 박스 날짜 범위를 함께 받는다', async () => {
    const d = deps([row('2026-11-02T06:00:00Z')]);
    const result = await loadBoxChart('1h', NOW, null, d);
    expect(d.fetchAggregation).toHaveBeenCalledWith('1h', new Date('2026-11-02T05:00:00Z'), NOW);
    expect(d.fetchBoxRange).toHaveBeenCalledWith('2026-11-02', '2026-12-03');
    expect(result).toEqual({
      rows: [row('2026-11-02T06:00:00Z')],
      range: RANGE,
      boxError: false,
      aggregationError: false,
      windowFrom: '2026-11-02T05:00:00.000Z',
      historyLoaded: false,
      historyEnd: false,
      historyError: false,
    });
  });

  it('1분봉은 최근 24시간(분으로 내림)', async () => {
    const d = deps([]);
    await loadBoxChart('1m', NOW, null, d);
    expect(d.fetchAggregation).toHaveBeenCalledWith('1m', new Date('2026-12-01T05:37:00Z'), NOW);
    expect(d.fetchBoxRange).toHaveBeenCalledWith('2026-12-01', '2026-12-03');
  });

  it('이전 결과가 있어도 행이 비어 있으면 다시 창 전체를 받는다', async () => {
    const d = deps([]);
    await loadBoxChart('1h', NOW, { ...NO_HISTORY, rows: [], range: RANGE, boxError: false, aggregationError: false }, d);
    expect(d.fetchAggregation).toHaveBeenCalledWith('1h', new Date('2026-11-02T05:00:00Z'), NOW);
  });

  it('집계가 실패하고 이전 행이 없으면 거부한다(패널 오류 → 다음 주기 재시도)', async () => {
    await expect(loadBoxChart('1h', NOW, null, deps(new Error('boom')))).rejects.toThrow('boom');
  });
});

describe('loadBoxChart — 이후 조회는 최근 구간만 받아 합친다', () => {
  const prev = {
    ...NO_HISTORY,
    rows: [
      row('2026-11-02T04:00:00Z'),
      row('2026-11-02T05:00:00Z'),
      row('2026-12-02T02:00:00Z'),
      row('2026-12-02T03:00:00Z', 9),
    ],
    range: RANGE,
    boxError: false,
    aggregationError: false,
  };

  it('1시간봉은 최근 3시간을 append 로 합치고 30일 창 밖 행은 버린다', async () => {
    const d = deps([row('2026-12-02T03:00:00Z', 2), row('2026-12-02T04:00:00Z'), row('2026-12-02T05:00:00Z')]);
    const result = await loadBoxChart('1h', NOW, prev, d);
    expect(d.fetchAggregation).toHaveBeenCalledWith('1h', new Date('2026-12-02T02:00:00Z'), NOW);
    expect(result.rows).toEqual([
      row('2026-11-02T05:00:00Z'),
      row('2026-12-02T02:00:00Z'),
      row('2026-12-02T03:00:00Z', 2),
      row('2026-12-02T04:00:00Z'),
      row('2026-12-02T05:00:00Z'),
    ]);
  });

  it('1분봉은 최근 10분', async () => {
    const d = deps([]);
    await loadBoxChart('1m', NOW, { ...NO_HISTORY, rows: [row('2026-12-02T05:30:00Z')], range: RANGE, boxError: false, aggregationError: false }, d);
    expect(d.fetchAggregation).toHaveBeenCalledWith('1m', new Date('2026-12-02T05:27:00Z'), NOW);
  });

  it('최근 구간 집계가 실패하면 이전 행을 유지하고 박스는 새로 받는다', async () => {
    const fresh: BoxRange = { boxes: [], missingDates: [] };
    const result = await loadBoxChart('1h', NOW, prev, deps(new Error('x'), fresh));
    expect(result.rows).toEqual(prev.rows.slice(1));
    expect(result.range).toEqual(fresh); // 요청 구간 안 날짜(12-01 결손)는 새 응답으로 갈아 끼운다
    expect(result.boxError).toBe(false);
  });
});

describe('loadBoxChart — 최근 구간 갱신 실패 표시 (D20)', () => {
  const held = { ...NO_HISTORY, rows: [row('2026-12-02T05:00:00Z')], range: RANGE, boxError: false, aggregationError: false };

  it('실패하면 이전 행을 그대로 두고 aggregationError 를 켠다', async () => {
    const result = await loadBoxChart('1h', NOW, held, deps(new Error('x')));
    expect(result.rows).toEqual(held.rows);
    expect(result.aggregationError).toBe(true);
  });

  it('실패가 이어지면 계속 켜 두고, 다음 조회가 성공하면 끈다', async () => {
    const failed = await loadBoxChart('1h', NOW, held, deps(new Error('x')));
    const stillFailed = await loadBoxChart('1h', NOW, failed, deps(new Error('y')));
    expect(stillFailed.aggregationError).toBe(true);
    const recovered = await loadBoxChart('1h', NOW, stillFailed, deps([row('2026-12-02T05:00:00Z', 2)]));
    expect(recovered.aggregationError).toBe(false);
    expect(recovered.rows).toEqual([row('2026-12-02T05:00:00Z', 2)]);
  });
});

describe('loadBoxChart — 오래 쉰 뒤 공백 재조회', () => {
  const prevWith = (iso: string) => ({ ...NO_HISTORY, rows: [row('2026-11-20T00:00:00Z'), row(iso)], range: RANGE, boxError: false, aggregationError: false });

  it('1시간봉: 마지막 행이 최근 3시간보다 오래면 마지막 행 시각부터 받는다', async () => {
    const d = deps([row('2026-12-01T20:00:00Z', 3), row('2026-12-01T21:00:00Z')]);
    const result = await loadBoxChart('1h', NOW, prevWith('2026-12-01T20:00:00Z'), d);
    expect(d.fetchAggregation).toHaveBeenCalledWith('1h', new Date('2026-12-01T20:00:00Z'), NOW);
    expect(result.rows).toEqual([row('2026-11-20T00:00:00Z'), row('2026-12-01T20:00:00Z', 3), row('2026-12-01T21:00:00Z')]);
  });

  it('1분봉: 마지막 행이 최근 10분보다 오래면 그 분부터 받는다', async () => {
    const d = deps([]);
    await loadBoxChart('1m', NOW, { ...prevWith('2026-12-02T05:10:30Z'), rows: [row('2026-12-02T05:10:30Z')] }, d);
    expect(d.fetchAggregation).toHaveBeenCalledWith('1m', new Date('2026-12-02T05:10:00Z'), NOW);
  });

  it('마지막 행이 최근 구간 안이면 최근 구간만 받는다', async () => {
    const d = deps([]);
    await loadBoxChart('1h', NOW, prevWith('2026-12-02T04:00:00Z'), d);
    expect(d.fetchAggregation).toHaveBeenCalledWith('1h', new Date('2026-12-02T02:00:00Z'), NOW);
  });

  it('마지막 행이 창 시작보다도 오래면 창 시작부터 받는다', async () => {
    const d = deps([]);
    await loadBoxChart('1h', NOW, { ...prevWith('2026-10-01T00:00:00Z'), rows: [row('2026-10-01T00:00:00Z')] }, d);
    expect(d.fetchAggregation).toHaveBeenCalledWith('1h', new Date('2026-11-02T05:00:00Z'), NOW);
  });
});

describe('loadBoxChart — 박스 조회 실패', () => {
  it('이전 박스를 유지하고 boxError 를 켠다', async () => {
    const prev = { ...NO_HISTORY, rows: [row('2026-12-02T05:00:00Z')], range: RANGE, boxError: false, aggregationError: false };
    const result = await loadBoxChart('1h', NOW, prev, deps([], new Error('box')));
    expect(result.range).toBe(RANGE);
    expect(result.boxError).toBe(true);
  });

  it('이전 박스가 없으면 range null, boxError true', async () => {
    const result = await loadBoxChart('1h', NOW, null, deps([row('2026-12-02T05:00:00Z')], new Error('box')));
    expect(result.range).toBeNull();
    expect(result.boxError).toBe(true);
    expect(result.rows).toHaveLength(1);
  });

  it('다음 조회가 성공하면 boxError 를 끈다', async () => {
    const prev = { ...NO_HISTORY, rows: [row('2026-12-02T05:00:00Z')], range: RANGE, boxError: true, aggregationError: false };
    const result = await loadBoxChart('1h', NOW, prev, deps([]));
    expect(result.boxError).toBe(false);
  });
});
