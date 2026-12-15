import { describe, it, expect } from 'vitest';
import {
  bucketText,
  feeText,
  fundingText,
  eventTypeText,
  formatQuantity,
  formatUsdtPrice,
  hedgeText,
  holdingDuration,
  kstClock,
  kstDate,
  kstShort,
  legBars,
  liveStatus,
  marginTypeText,
  netPnlPoints,
  signedAmount,
  progressText,
} from './positionView';

describe('거래소별 막대', () => {
  it('막대 길이는 셋 중 최대 크기 대비 비율, 색은 부호다', () => {
    const bars = legBars([
      { label: '빗썸', value: 10425 },
      { label: '바이낸스', value: 75738 },
      { label: '비용', value: -48441 },
    ]);
    expect(bars.map((b) => b.widthPct)).toEqual([13.76, 100, 63.96]);
    expect(bars.map((b) => b.tone)).toEqual(['up', 'up', 'down']);
    expect(bars.map((b) => b.text)).toEqual(['+10,425원', '+75,738원', '-48,441원']);
    expect(bars.map((b) => b.label)).toEqual(['빗썸', '바이낸스', '비용']);
  });

  it('셋 다 0 이면 폭 0%, 색 neutral, "0원"', () => {
    const bars = legBars([
      { label: '빗썸', value: 0 },
      { label: '바이낸스', value: 0 },
      { label: '비용', value: 0 },
    ]);
    expect(bars.map((b) => b.widthPct)).toEqual([0, 0, 0]);
    expect(bars.map((b) => b.tone)).toEqual(['neutral', 'neutral', 'neutral']);
    expect(bars.map((b) => b.text)).toEqual(['0원', '0원', '0원']);
  });

  it('값이 null 인 줄은 폭 0%, "—" 이고 나머지 비율 계산에서 빠진다', () => {
    const bars = legBars([
      { label: '빗썸', value: null },
      { label: '바이낸스', value: -200 },
      { label: '비용', value: 50 },
    ]);
    expect(bars.map((b) => b.widthPct)).toEqual([0, 100, 25]);
    expect(bars.map((b) => b.text)).toEqual(['—', '-200원', '+50원']);
    expect(bars[0].tone).toBe('neutral');
  });
});

describe('상태와 문구', () => {
  it('liveStatus: 데이터·실패·지연 조합', () => {
    expect(liveStatus(true, false, false)).toEqual({ kind: 'ok', label: '실시간' });
    expect(liveStatus(true, false, true)).toEqual({ kind: 'warn', label: '지연' });
    expect(liveStatus(true, true, false)).toEqual({ kind: 'crit', label: '갱신 실패' });
    expect(liveStatus(true, true, true)).toEqual({ kind: 'crit', label: '갱신 실패' });
    expect(liveStatus(false, true, false)).toEqual({ kind: 'failed', label: '불러오기 실패' });
    expect(liveStatus(false, false, false)).toBeNull();
  });

  it('holdingDuration: 분 미만·시간 분·일 시간', () => {
    const opened = '2026-12-15T00:00:00Z';
    const at = (sec: number) => Date.parse(opened) + sec * 1000;
    expect(holdingDuration(opened, at(59))).toBe('1분 미만');
    expect(holdingDuration(opened, at(12 * 60))).toBe('12분');
    expect(holdingDuration(opened, at(65 * 60))).toBe('1시간 5분');
    expect(holdingDuration(opened, at(((3 * 24 + 4) * 60 + 30) * 60))).toBe('3일 4시간');
    // 시계가 openedAt 보다 뒤처져도 음수를 내지 않는다
    expect(holdingDuration(opened, at(-30))).toBe('1분 미만');
  });

  it('헤지·이벤트·마진 문구', () => {
    expect(hedgeText('HEDGED')).toEqual({ text: '정상', kind: 'ok' });
    expect(hedgeText('UNHEDGED')).toEqual({ text: '미헤지', kind: 'warn' });
    expect(hedgeText('BROKEN')).toEqual({ text: '깨짐', kind: 'crit' });
    expect(['OPENED', 'INCREASED', 'REDUCED', 'ADJUSTED', 'CLOSED'].map(eventTypeText)).toEqual([
      '진입',
      '늘림',
      '줄임',
      '조정',
      '정리',
    ]);
    expect(eventTypeText('UNKNOWN_X')).toBe('UNKNOWN_X');
    expect(marginTypeText('ISOLATED')).toBe('격리');
    expect(marginTypeText('CROSSED')).toBe('교차');
    expect(marginTypeText(null)).toBe('—');
  });

  it('KST 시각 표기는 시스템 시간대와 무관하다', () => {
    expect(kstClock('2026-12-15T01:12:30Z')).toBe('10:12:30');
    expect(kstShort('2026-12-15T01:12:30Z')).toBe('12/15 10:12');
    expect(kstDate('2026-11-14T02:30:00Z')).toBe('11/14');
    // UTC 15시 이후는 KST 다음 날
    expect(kstDate('2026-11-14T15:30:00Z')).toBe('11/15');
  });

  it('수량·USDT 가격·비용·진행률·버킷 표기', () => {
    expect(formatQuantity(0.441)).toBe('0.441');
    expect(formatQuantity(-0.44099)).toBe('-0.44099');
    expect(formatQuantity(0.12345678)).toBe('0.12345678');
    expect(formatUsdtPrice(45614.6)).toBe('45,614.6');
    expect(formatUsdtPrice(45490.574)).toBe('45,490.57');
    // 수수료는 크기(양수)로 오므로 −로 보인다
    expect(feeText(10852, false)).toBe('-10,852');
    expect(feeText(0, false)).toBe('0');
    expect(feeText(null, true)).toBe('미확보');
    // 펀딩은 받은 돈이 + 라 부호 그대로
    expect(fundingText(-50, false)).toBe('-50');
    expect(fundingText(120, false)).toBe('+120');
    expect(fundingText(null, true)).toBe('미확보');
    expect(progressText(0)).toBe('0.0%');
    // 숏이 이익이면 서버 값이 음수다 — 0.0% 로 보인다(-0.0% 도 아님)
    expect(progressText(-0.83)).toBe('0.0%');
    expect(progressText(-0.04)).toBe('0.0%');
    expect(progressText(9.149)).toBe('9.1%');
    expect(progressText(null)).toBe('—');
    expect(bucketText(60)).toBe('1분');
    expect(bucketText(300)).toBe('5분');
    expect(bucketText(7200)).toBe('2시간');
    expect(bucketText(90)).toBe('90초');
  });
});

describe('추이 점과 금액', () => {
  it('netPnlPoints: KST 보정 초, 시각 오름차순, 같은 초는 뒤 점', () => {
    const points = netPnlPoints([
      { observedAt: '2026-12-15T00:02:00Z', netKrw: 300, netPercent: 0, premiumGapPercentPoint: 0 },
      { observedAt: '2026-12-15T00:01:00Z', netKrw: 100, netPercent: 0, premiumGapPercentPoint: 0 },
      { observedAt: '2026-12-15T00:02:00.500Z', netKrw: 350, netPercent: 0, premiumGapPercentPoint: 0 },
    ]);
    const base = Date.parse('2026-12-15T00:01:00Z') / 1000 + 9 * 3600;
    expect(points).toEqual([
      { time: base, value: 100 },
      { time: base + 60, value: 350 },
    ]);
  });

  it('signedAmount: 원 없이 부호와 천 단위', () => {
    expect(signedAmount(86163)).toBe('+86,163');
    expect(signedAmount(-1200)).toBe('-1,200');
    expect(signedAmount(0)).toBe('0');
  });
});
