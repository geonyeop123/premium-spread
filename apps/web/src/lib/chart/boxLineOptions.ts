import { LineStyle, LineType, type LineSeriesPartialOptions } from 'lightweight-charts';
import { formatPercent } from '@/lib/format';
import type { ChartTheme } from './chartTheme';

export const BOX_LINE_KEYS = ['entry', 'mid', 'exit', 'high', 'low'] as const;
export type BoxLineKey = (typeof BOX_LINE_KEYS)[number];

export const PERCENT_FORMAT = { type: 'custom', minMove: 0.01, formatter: (v: number) => formatPercent(v) } as const;

interface BoxLineSpec {
  title: string;
  color: (t: ChartTheme) => string;
  style: LineStyle;
}

/**
 * 박스선 다섯 줄의 모양(design I6). 선 끝 직접 라벨 = title + 마지막 값 축 라벨(`P30 0.99%`).
 * 30일 최고·최저는 김프·P30~P80 보다 훨씬 멀리 있어 축을 넓히면 김프 움직임이 납작해진다. 예전에는 자동 범위에서 늘 뺐지만(#174 AC8)
 * 이제 축에서 빼는 수단은 표시 토글(`visible: false`, 기본 꺼짐)이다 — 켜면 축이 최고·최저까지 넓어진다(#199 D2).
 */
const SPECS: Record<BoxLineKey, BoxLineSpec> = {
  entry: { title: 'P30', color: (t) => t.entry, style: LineStyle.Solid },
  mid: { title: 'P50', color: (t) => t.text, style: LineStyle.Solid },
  exit: { title: 'P80', color: (t) => t.exit, style: LineStyle.Solid },
  high: { title: '최고', color: (t) => t.crosshair, style: LineStyle.Dotted },
  low: { title: '최저', color: (t) => t.crosshair, style: LineStyle.Dotted },
};

/** 축 라벨 제목(`P30`·`최고`). 보이는 끝 날이 결손이면 차트가 값과 함께 제목도 비운다(#181) */
export function boxLineTitle(key: BoxLineKey): string {
  return SPECS[key].title;
}

export function boxLineColor(key: BoxLineKey, theme: ChartTheme): string {
  return SPECS[key].color(theme);
}

export function boxLineOptions(key: BoxLineKey, theme: ChartTheme): LineSeriesPartialOptions {
  const spec = SPECS[key];
  return {
    color: spec.color(theme),
    lineWidth: 1,
    lineStyle: spec.style,
    lineType: LineType.WithSteps,
    title: spec.title,
    lastValueVisible: true,
    priceLineVisible: false,
    crosshairMarkerVisible: false,
    priceFormat: PERCENT_FORMAT,
  };
}
