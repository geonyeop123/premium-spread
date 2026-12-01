import { describe, it, expect } from 'vitest';
import {
  formatKrw,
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
});
