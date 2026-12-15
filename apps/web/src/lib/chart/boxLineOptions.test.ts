import { describe, expect, it } from 'vitest';
import { LineStyle, LineType } from 'lightweight-charts';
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
  warn: 'warn',
  fontFamily: 'mono',
} satisfies ChartTheme;

describe('boxLineOptions — 박스선 계열 옵션 (design I6)', () => {
  it('다섯 줄 모두 가격 축 자동 범위 제공자가 없다 — 축에서 빼는 수단은 토글(visible)이다(#199 D2)', () => {
    for (const key of BOX_LINE_KEYS) expect(boxLineOptions(key, THEME).autoscaleInfoProvider).toBeUndefined();
  });

  it('P30·P50·P80 은 실선, 30일 최고·최저는 점선', () => {
    for (const key of ['entry', 'mid', 'exit'] as const) expect(boxLineOptions(key, THEME).lineStyle).toBe(LineStyle.Solid);
    for (const key of ['high', 'low'] as const) expect(boxLineOptions(key, THEME).lineStyle).toBe(LineStyle.Dotted);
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
