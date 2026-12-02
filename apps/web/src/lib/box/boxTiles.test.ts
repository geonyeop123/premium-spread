import { describe, expect, it } from 'vitest';
import type { Box, BoxToday } from './boxApi';
import { boxTodayTiles, dashboardBoxTile, positionText } from './boxTiles';

const box: Box = {
  boxDate: '2026-12-02',
  windowFrom: '2026-11-01T15:00:00Z',
  windowTo: '2026-12-01T15:00:00Z',
  entry: { percentile: 0.3, value: 1.1 },
  mid: { percentile: 0.5, value: 1.5 },
  exit: { percentile: 0.8, value: 2.4 },
  high: 3,
  low: 0.5,
  sampleCount: 100,
  expectedCount: 100,
  computedAt: '2026-12-01T16:17:30Z',
};

function today(over: Partial<BoxToday> = {}): BoxToday {
  return {
    boxDate: '2026-12-02',
    box,
    current: { rate: 1.234, observedAt: '2026-12-02T01:00:00Z', fresh: true },
    position: { kind: 'WITHIN', percentile: 38 },
    distanceToEntry: 0.25,
    distanceToExit: -0.4,
    ...over,
  };
}

describe('positionText', () => {
  it('세 종류 문구', () => {
    expect(positionText({ kind: 'WITHIN', percentile: 38 })).toBe('약 P38');
    expect(positionText({ kind: 'ABOVE_HIGH', percentile: null })).toBe('30일 최고 위');
    expect(positionText({ kind: 'BELOW_LOW', percentile: null })).toBe('30일 최저 아래');
  });
});

describe('boxTodayTiles', () => {
  it('정상: 4개 타일, 위치·거리 문구', () => {
    const tiles = boxTodayTiles(today());
    expect(tiles).toHaveLength(4);
    expect(tiles[0].value).toBe('+1.23%');
    expect(tiles[0].tone).toBe('up');
    expect(tiles[0].status).toEqual({ kind: 'ok', label: '실시간' });
    expect(tiles[1].value).toBe('약 P38');
    expect(tiles[2].value).toBe('+0.25%p');
    expect(tiles[3].value).toBe('-0.40%p');
  });

  it('레벨 percentile 은 0~1 소수라 100 배 해서 P30 / P80 으로 쓴다', () => {
    const tiles = boxTodayTiles(today());
    expect(tiles[2]).toMatchObject({ label: 'P30 까지', sub: 'P30 1.10%' });
    expect(tiles[3]).toMatchObject({ label: 'P80 까지', sub: 'P80 2.40%' });
  });

  it('ABOVE_HIGH · BELOW_LOW 문구', () => {
    expect(boxTodayTiles(today({ position: { kind: 'ABOVE_HIGH', percentile: null } }))[1].value).toBe('30일 최고 위');
    expect(boxTodayTiles(today({ position: { kind: 'BELOW_LOW', percentile: null } }))[1].value).toBe('30일 최저 아래');
  });

  it('box null: 타일 2개, 박스 없음', () => {
    const tiles = boxTodayTiles(today({ box: null, position: null, distanceToEntry: null, distanceToExit: null }));
    expect(tiles).toHaveLength(2);
    expect(tiles[1]).toMatchObject({ label: '박스', value: '오늘 박스 없음', sub: '00:05 계산' });
  });

  it('current null: 현재 김프 —·시세 없음, 위치 —', () => {
    const tiles = boxTodayTiles(today({ current: null, position: null, distanceToEntry: null, distanceToExit: null }));
    expect(tiles[0].value).toBe('—');
    expect(tiles[0].status).toEqual({ kind: 'crit', label: '시세 없음' });
    expect(tiles[1].value).toBe('—');
    expect(tiles[1].sub).toBe('시세 없음');
    expect(tiles[2].value).toBe('—');
    expect(tiles[3].value).toBe('—');
  });

  it('fresh=false: 상태 지연, 위치 —', () => {
    const tiles = boxTodayTiles(
      today({
        current: { rate: 1.234, observedAt: '2026-12-02T01:00:00Z', fresh: false },
        position: null,
        distanceToEntry: null,
        distanceToExit: null,
      }),
    );
    expect(tiles[0].status).toEqual({ kind: 'warn', label: '지연' });
    expect(tiles[1].value).toBe('—');
    expect(tiles[1].sub).toBe('시세 지연');
  });

  it('데이터가 있는데 갱신이 실패하면 값은 그대로, 현재 김프 상태는 갱신 실패(대시보드 관례)', () => {
    const ok = boxTodayTiles(today(), 'BTC', false);
    const failed = boxTodayTiles(today(), 'BTC', true);
    expect(failed[0].status).toEqual({ kind: 'crit', label: '갱신 실패' });
    expect(failed.map((t) => t.value)).toEqual(ok.map((t) => t.value));
    expect(failed.slice(1)).toEqual(ok.slice(1));
    expect(ok[0].status).toEqual({ kind: 'ok', label: '실시간' });
  });

  it('박스가 없을 때도 갱신 실패를 현재 김프 상태로 낸다', () => {
    const tiles = boxTodayTiles(today({ box: null, position: null }), 'BTC', true);
    expect(tiles).toHaveLength(2);
    expect(tiles[0].status).toEqual({ kind: 'crit', label: '갱신 실패' });
  });
});

describe('dashboardBoxTile', () => {
  it('같은 위치 문구와 /box 링크', () => {
    expect(dashboardBoxTile(today(), false)).toMatchObject({ value: '약 P38', href: '/box' });
    expect(dashboardBoxTile(today({ position: { kind: 'ABOVE_HIGH', percentile: null } }), false).value).toBe(
      '30일 최고 위',
    );
  });

  it('fresh=false 이면 위치 —, 사유 시세 지연', () => {
    const stale = today({
      current: { rate: 1.2, observedAt: '2026-12-02T01:00:00Z', fresh: false },
      position: null,
    });
    expect(dashboardBoxTile(stale, false)).toMatchObject({ value: '—', sub: '시세 지연', href: '/box' });
  });

  it('박스 없음 · 오류 · 시세 없음', () => {
    expect(dashboardBoxTile(today({ box: null, position: null }), false)).toMatchObject({
      value: '오늘 박스 없음',
      href: '/box',
    });
    expect(dashboardBoxTile(null, true)).toMatchObject({ value: '—', sub: '불러오지 못함', href: '/box' });
    expect(dashboardBoxTile(today({ current: null, position: null }), false)).toMatchObject({
      value: '—',
      sub: '시세 없음',
    });
  });
});

describe('dashboardBoxTile — 로딩·갱신 실패', () => {
  it('아직 데이터가 없고 오류도 없으면(로딩) 값 —, 보조 문구 없음', () => {
    const tile = dashboardBoxTile(null, false);
    expect(tile).toMatchObject({ value: '—', href: '/box' });
    expect(tile.sub).toBeUndefined();
  });

  it('데이터가 있는데 갱신이 실패하면 마지막 값을 두고 보조 문구로 갱신 실패', () => {
    expect(dashboardBoxTile(today(), true)).toMatchObject({ value: '약 P38', sub: '갱신 실패', href: '/box' });
    expect(dashboardBoxTile(today({ box: null, position: null }), true)).toMatchObject({
      value: '오늘 박스 없음',
      sub: '갱신 실패',
    });
    expect(dashboardBoxTile(today({ current: null, position: null }), true)).toMatchObject({
      value: '—',
      sub: '갱신 실패',
    });
  });
});
