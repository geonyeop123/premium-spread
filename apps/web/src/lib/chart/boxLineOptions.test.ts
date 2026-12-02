import { describe, expect, it } from 'vitest';
import { LineStyle, LineType, type AutoscaleInfoProvider } from 'lightweight-charts';
import type { ChartTheme } from './chartTheme';
import { BOX_LINE_KEYS, boxLineColor, boxLineOptions, boxLineTitle } from './boxLineOptions';

const THEME = {
  text: 'axis',
  grid: 'grid',
  border: 'border',
  crosshair: 'crosshair',
  premium: 'premium',
  fx: 'fx',
  up: 'up',
  down: 'down',
  entry: 'entry',
  exit: 'exit',
  fontFamily: 'mono',
} satisfies ChartTheme;

describe('boxLineOptions — 박스선 계열 옵션 (design I6)', () => {
  it('30일 최고·최저 점선은 가격 축 자동 범위에서 빠진다(autoscaleInfoProvider 가 null)', () => {
    for (const key of ['high', 'low'] as const) {
      const options = boxLineOptions(key, THEME);
      expect(options.autoscaleInfoProvider).toBeTypeOf('function');
      const provider = options.autoscaleInfoProvider as AutoscaleInfoProvider;
      expect(provider(() => ({ priceRange: { minValue: -1, maxValue: 5 } }))).toBeNull();
      expect(options.lineStyle).toBe(LineStyle.Dotted);
    }
  });

  it('P30·P50·P80 은 자동 범위에 들어간다(autoscaleInfoProvider 없음)', () => {
    for (const key of ['entry', 'mid', 'exit'] as const) {
      expect(boxLineOptions(key, THEME).autoscaleInfoProvider).toBeUndefined();
      expect(boxLineOptions(key, THEME).lineStyle).toBe(LineStyle.Solid);
    }
  });

  it('다섯 줄 공통: 계단선 1px, 직접 라벨 제목, 크로스헤어 마커·가격선 끔, 색 토큰', () => {
    expect(BOX_LINE_KEYS.map((key) => boxLineOptions(key, THEME).title)).toEqual(['P30', 'P50', 'P80', '최고', '최저']);
    expect(BOX_LINE_KEYS.map(boxLineTitle)).toEqual(['P30', 'P50', 'P80', '최고', '최저']);
    expect(BOX_LINE_KEYS.map((key) => boxLineColor(key, THEME))).toEqual(['entry', 'axis', 'exit', 'crosshair', 'crosshair']);
    for (const key of BOX_LINE_KEYS) {
      expect(boxLineOptions(key, THEME)).toMatchObject({
        color: boxLineColor(key, THEME),
        lineWidth: 1,
        lineType: LineType.WithSteps,
        lastValueVisible: true,
        priceLineVisible: false,
        crosshairMarkerVisible: false,
      });
    }
  });
});
