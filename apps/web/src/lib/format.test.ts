import { describe, it, expect } from 'vitest';
import {
  EMPTY_AMOUNT,
  formatFxRate,
  formatKrw,
  formatSignedAmount,
  formatSignedKrw,
  formatSignedUsdt,
  formatUsdtPrice,
  orDash,
  formatPercent,
  formatSignedPercent,
  formatSignedPercentPoint,
  formatUsd,
  toneOf,
} from './format';

describe('format', () => {
  it('김프는 소수 2자리 % 로 쓴다', () => {
    expect(formatPercent(1.234)).toBe('1.23%');
    expect(formatPercent(-0.5)).toBe('-0.50%');
  });

  it('부호 있는 % 는 양수에만 + 를 붙인다', () => {
    expect(formatSignedPercent(0.5)).toBe('+0.50%');
    expect(formatSignedPercent(-0.5)).toBe('-0.50%');
    expect(formatSignedPercent(0)).toBe('0.00%');
  });

  it('차이는 %p 에 부호를 붙인다', () => {
    expect(formatSignedPercentPoint(0.123)).toBe('+0.12%p');
    expect(formatSignedPercentPoint(-1.5)).toBe('-1.50%p');
    expect(formatSignedPercentPoint(0)).toBe('0.00%p');
    expect(formatSignedPercentPoint(-0)).toBe('0.00%p');
  });

  it('원화는 천 단위, 달러는 소수 2자리', () => {
    expect(formatKrw(1234567)).toBe('1,234,567');
    expect(formatUsd(1234.5)).toBe('1,234.50');
  });

  it('toneOf 는 부호로 상승·하락·중립을 고른다', () => {
    expect(toneOf(0.01)).toBe('up');
    expect(toneOf(-0.01)).toBe('down');
    expect(toneOf(0)).toBe('neutral');
  });

  it('toneOf 는 표시값(소수 2자리 반올림) 기준이라 0.00% 로 보이는 값은 중립이다', () => {
    expect(toneOf(0.004)).toBe('neutral');
    expect(toneOf(-0.004)).toBe('neutral');
    expect(toneOf(0.006)).toBe('up');
  });

  it('toneOf 는 보이는 자릿수로 반올림해 판정한다', () => {
    expect(toneOf(0.004)).toBe('neutral');
    expect(toneOf(-0.006)).toBe('down');
    expect(toneOf(0.4, 0)).toBe('neutral');
    expect(toneOf(-0.6, 0)).toBe('down');
    expect(toneOf(0.5, 0)).toBe('up');
    expect(toneOf(null)).toBe('neutral');
    expect(toneOf(undefined, 0)).toBe('neutral');
  });

  it('formatSignedKrw 는 정수로 반올림한 뒤 부호를 붙인다', () => {
    expect(formatSignedKrw(86163)).toBe('+86,163원');
    expect(formatSignedKrw(-1200)).toBe('-1,200원');
    expect(formatSignedKrw(0)).toBe('0원');
    expect(formatSignedKrw(0.4)).toBe('0원');
    expect(formatSignedKrw(-0.4)).toBe('0원');
    expect(formatSignedKrw(-0.6)).toBe('-1원');
  });

  it('formatSignedAmount: 원 없이 부호와 천 단위', () => {
    expect(formatSignedAmount(86163)).toBe('+86,163');
    expect(formatSignedAmount(-1200)).toBe('-1,200');
    expect(formatSignedAmount(0)).toBe('0');
    expect(formatSignedAmount(-0.4)).toBe('0');
  });

  it('formatSignedUsdt: 반올림해 0 이면 부호 없음, 천 단위', () => {
    expect(formatSignedUsdt(56.91)).toBe('+56.91 USDT');
    expect(formatSignedUsdt(-2.85)).toBe('-2.85 USDT');
    expect(formatSignedUsdt(-0.004)).toBe('0.00 USDT');
    expect(formatSignedUsdt(1234.5)).toBe('+1,234.50 USDT');
  });

  it('formatSignedUsdt: 센트 경계는 옛 다리 패널처럼 센트로 반올림한다(Math.round)', () => {
    expect(formatSignedUsdt(-0.005)).toBe('0.00 USDT');
    expect(formatSignedUsdt(0.015)).toBe('+0.02 USDT');
    expect(formatSignedUsdt(2.675)).toBe('+2.68 USDT');
  });

  it('formatUsdtPrice: 소수 최대 2자리', () => {
    expect(formatUsdtPrice(45614.6)).toBe('45,614.6');
    expect(formatUsdtPrice(45490.574)).toBe('45,490.57');
  });

  it('formatFxRate 는 원/달러 환율을 소수 둘째 자리로 보인다', () => {
    expect(formatFxRate(1339.63625)).toBe('1,339.64');
    expect(formatFxRate(1380.5)).toBe('1,380.50');
  });

  it('orDash 는 값이 없으면 대시를 보인다', () => {
    expect(orDash(null, formatSignedKrw)).toBe(EMPTY_AMOUNT);
    expect(orDash(undefined, formatFxRate)).toBe('—');
    expect(orDash(0, formatSignedKrw)).toBe('0원');
  });
});
