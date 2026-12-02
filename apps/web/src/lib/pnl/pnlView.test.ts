import { describe, it, expect } from 'vitest';
import { curvePoints, foreignNetPnlUsdt, formatKstDateTime, monthRows, settlementBadge, summaryTiles } from './pnlView';
import { toKstChartTime } from '@/lib/chart/time';
import type { PnlEpisode, PnlSummary } from './pnlApi';

const summary: PnlSummary = {
  confirmedTotalKrw: 1234567,
  counts: { confirmed: 3, manual: 1, pending: 2 },
  months: [
    { month: '2026-11', totalKrw: -50000, count: 1 },
    { month: '2026-12', totalKrw: 300000, count: 2 },
  ],
  curve: [
    { at: '2026-11-30T15:30:00Z', episodeId: 1, totalKrw: -50000, cumulativeKrw: -50000 },
    { at: '2026-12-01T00:00:00.400Z', episodeId: 2, totalKrw: 100000, cumulativeKrw: 50000 },
    { at: '2026-12-01T00:00:00.900Z', episodeId: 3, totalKrw: 200000, cumulativeKrw: 250000 },
  ],
  seedKrw: 10000000,
  returnPercent: 12.345,
};

// 2026-12-02 10:00 KST
const NOW = new Date('2026-12-02T01:00:00Z');

describe('summaryTiles', () => {
  it('누적·시드 대비·이번 달·미확정 타일 문구를 만든다', () => {
    const tiles = summaryTiles(summary, NOW);
    expect(tiles.map((t) => t.label)).toEqual(['누적 확정 손익', '시드 대비', '이번 달', '미확정']);
    expect(tiles[0].value).toBe('+1,234,567원');
    expect(tiles[0].tone).toBe('up');
    expect(tiles[1].value).toBe('+12.35%');
    expect(tiles[1].tone).toBe('up');
    expect(tiles[2].value).toBe('+300,000원');
    expect(tiles[3].value).toBe('2건');
    expect(tiles[3].sub).toBe('별도: 수동 1건(합계 제외)');
  });

  it('시드가 없으면 "시드 미설정"', () => {
    const tiles = summaryTiles({ ...summary, seedKrw: null, returnPercent: null }, NOW);
    expect(tiles[1].value).toBe('시드 미설정');
    expect(tiles[1].tone).toBe('neutral');
  });

  it('이번 달은 KST 달력 기준이고 항목이 없으면 0원', () => {
    // UTC 로는 11월 30일이지만 KST 로는 12월 1일 00:30
    const kstDec = summaryTiles(summary, new Date('2026-11-30T15:30:00Z'));
    expect(kstDec[2].value).toBe('+300,000원');
    expect(summaryTiles(summary, new Date('2027-01-15T00:00:00Z'))[2].value).toBe('0원');
  });

  it('수동 건이 없으면 문구에 수동을 넣지 않는다', () => {
    const tiles = summaryTiles({ ...summary, counts: { confirmed: 1, manual: 0, pending: 0 } }, NOW);
    expect(tiles[3].value).toBe('0건');
    expect(tiles[3].sub).toBeUndefined();
  });
});

describe('monthRows', () => {
  it('월·금액·건수·톤을 최신 월이 위로 오게 낸다', () => {
    expect(monthRows(summary)).toEqual([
      { month: '2026-12', total: '+300,000원', count: 2, tone: 'up' },
      { month: '2026-11', total: '-50,000원', count: 1, tone: 'down' },
    ]);
  });
});

describe('curvePoints', () => {
  it('초 단위 time 과 누적값을 내고 같은 초는 뒤 점이 이긴다', () => {
    const points = curvePoints(summary);
    expect(points).toEqual([
      { time: toKstChartTime('2026-11-30T15:30:00Z'), value: -50000 },
      { time: toKstChartTime('2026-12-01T00:00:00Z'), value: 250000 },
    ]);
    expect(Number.isInteger(points[0].time)).toBe(true);
  });
});

describe('settlementBadge', () => {
  const base = { ledgerState: 'CONFIRMED' } as PnlEpisode;
  it('ledgerState 별 라벨', () => {
    expect(settlementBadge(base).label).toBe('확정');
    expect(settlementBadge({ ...base, ledgerState: 'MANUAL' }).label).toBe('수동(합계 제외)');
    expect(settlementBadge({ ...base, ledgerState: 'PENDING' }).label).toBe('미확정');
    expect(settlementBadge({ ...base, ledgerState: 'NONE' }).label).toBe('보유 중');
  });
});

describe('formatKstDateTime', () => {
  it('UTC 월 경계를 KST 로 바꿔 보인다', () => {
    expect(formatKstDateTime('2026-01-31T15:00:00Z')).toBe('2026-02-01 00:00');
    expect(formatKstDateTime('2026-12-01T00:00:00.900Z')).toBe('2026-12-01 09:00');
  });

  it('null 이면 대시', () => {
    expect(formatKstDateTime(null)).toBe('—');
  });
});

describe('foreignNetPnlUsdt', () => {
  it('실현 - 수수료 + 펀딩', () => {
    expect(foreignNetPnlUsdt({ foreignRealizedPnlUsdt: 10, foreignCommissionUsdt: 1.5, foreignFundingUsdt: 0.25 })).toBeCloseTo(8.75, 8);
  });

  it('셋 중 하나라도 null 이면 null', () => {
    expect(foreignNetPnlUsdt({ foreignRealizedPnlUsdt: null, foreignCommissionUsdt: 1, foreignFundingUsdt: 1 })).toBeNull();
    expect(foreignNetPnlUsdt({ foreignRealizedPnlUsdt: 1, foreignCommissionUsdt: null, foreignFundingUsdt: 1 })).toBeNull();
    expect(foreignNetPnlUsdt({ foreignRealizedPnlUsdt: 1, foreignCommissionUsdt: 1, foreignFundingUsdt: null })).toBeNull();
  });
});
