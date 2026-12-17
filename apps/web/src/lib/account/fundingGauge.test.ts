import { describe, it, expect } from 'vitest';
import { fundingGauge } from './positionView';
import type { LiveCosts } from './accountLiveApi';

/** 수수료 합계 10,852 + 13,386 + 10,852 + 13,351 = 48,441원 (liveFixtures 값) */
function costs(patch: Partial<LiveCosts> = {}): LiveCosts {
  return {
    koreaEntryFeeKrw: 10852,
    foreignEntryFeeKrw: 13386,
    koreaExitFeeKrw: 10852,
    foreignExitFeeKrw: 13351,
    fundingKrw: 7660,
    koreaEntryFeeUnrecovered: false,
    foreignEntryFeeUnrecovered: false,
    fundingUnrecovered: false,
    ...patch,
  };
}

describe('펀딩 게이지', () => {
  it('정상: 수수료 합계 대비 회수율을 채움·캡션으로 보인다', () => {
    expect(fundingGauge(costs(), 5.61)).toEqual({
      text: '+7,660원',
      tone: 'up',
      usdtText: '+5.61 USDT',
      gauge: { fillPct: 15.81, left: '수수료 48,441원 중 15.8% 회수', right: '수수료 전액 회수까지 40,781원' },
    });
  });

  it('100% 초과: 채움은 100 으로 자르고 % 는 실제 값, 오른쪽은 "수수료 전액 회수"', () => {
    expect(fundingGauge(costs({ fundingKrw: 60000 }), 45.08).gauge).toEqual({
      fillPct: 100,
      left: '수수료 48,441원 중 123.9% 회수',
      right: '수수료 전액 회수',
    });
  });

  it('정확히 100%: 펀딩 = 수수료 합계면 "수수료 전액 회수"', () => {
    expect(fundingGauge(costs({ fundingKrw: 48441 }), 36.4).gauge).toEqual({
      fillPct: 100,
      left: '수수료 48,441원 중 100.0% 회수',
      right: '수수료 전액 회수',
    });
  });

  it('99.96% 처럼 100.0% 로 보여도 원 단위로 남았으면 남은 금액을 보인다', () => {
    const g = fundingGauge(costs({ fundingKrw: 48439 }), 36.4).gauge;
    expect(g?.right).toBe('수수료 전액 회수까지 2원');
    expect(g?.fillPct).toBe(100);
  });

  it('펀딩 0: 금액 "0원"(neutral), 채움 0, 캡션 "회수 없음" 한 마디', () => {
    expect(fundingGauge(costs({ fundingKrw: 0 }), 0)).toEqual({
      text: '0원',
      tone: 'neutral',
      usdtText: '0.00 USDT',
      gauge: { fillPct: 0, left: '회수 없음', right: null },
    });
  });

  it('펀딩 음수(낸 펀딩이 더 많음): 금액은 그대로(down), 채움 0, "회수 없음"', () => {
    expect(fundingGauge(costs({ fundingKrw: -1200 }), -0.9)).toEqual({
      text: '-1,200원',
      tone: 'down',
      usdtText: '-0.90 USDT',
      gauge: { fillPct: 0, left: '회수 없음', right: null },
    });
  });

  it('펀딩 미확보: 플래그가 서거나 값이 null 이면 "미확보", USDT·게이지 없음', () => {
    const unrecovered = { text: '미확보', tone: 'neutral', usdtText: null, gauge: null };
    expect(fundingGauge(costs({ fundingKrw: null, fundingUnrecovered: true }), null)).toEqual(unrecovered);
    expect(fundingGauge(costs({ fundingKrw: null }), null)).toEqual(unrecovered);
    expect(fundingGauge(costs({ fundingUnrecovered: true }), 5.61)).toEqual(unrecovered);
  });

  it('진입 수수료 미확보: 금액·USDT 는 보이고 게이지는 없다(합계를 추정하지 않는다)', () => {
    const korea = fundingGauge(costs({ koreaEntryFeeKrw: null, koreaEntryFeeUnrecovered: true }), 5.61);
    expect(korea).toEqual({ text: '+7,660원', tone: 'up', usdtText: '+5.61 USDT', gauge: null });
    const foreign = fundingGauge(costs({ foreignEntryFeeKrw: null, foreignEntryFeeUnrecovered: true }), 5.61);
    expect(foreign.gauge).toBeNull();
    expect(foreign.text).toBe('+7,660원');
    expect(fundingGauge(costs({ koreaEntryFeeKrw: null }), 5.61).gauge).toBeNull();
  });

  it('진입 수수료 미확보 플래그만 서고 값이 남아 있어도 그 값으로 합계를 만들지 않는다', () => {
    expect(fundingGauge(costs({ koreaEntryFeeUnrecovered: true }), 5.61).gauge).toBeNull();
    expect(fundingGauge(costs({ foreignEntryFeeUnrecovered: true }), 5.61).gauge).toBeNull();
  });

  it('펀딩 원화는 있고 USDT 원값이 없으면 USDT 만 빠진다', () => {
    const g = fundingGauge(costs(), null);
    expect(g.usdtText).toBeNull();
    expect(g.text).toBe('+7,660원');
    expect(g.gauge?.fillPct).toBe(15.81);
  });

  it('수수료 합계 0: 비율을 정할 수 없어 금액만 보이고 게이지는 없다', () => {
    const zero = costs({ koreaEntryFeeKrw: 0, foreignEntryFeeKrw: 0, koreaExitFeeKrw: 0, foreignExitFeeKrw: 0 });
    expect(fundingGauge(zero, 5.61)).toEqual({ text: '+7,660원', tone: 'up', usdtText: '+5.61 USDT', gauge: null });
  });
});
