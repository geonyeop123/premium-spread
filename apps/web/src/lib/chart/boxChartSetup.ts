import {
  CandlestickSeries,
  createChart,
  LineSeries,
  LineStyle,
  LineType,
  type CandlestickData,
  type IChartApi,
  type ISeriesApi,
  type UTCTimestamp,
} from 'lightweight-charts';
import { baseChartOptions, type ChartTheme } from '@/lib/chart/chartTheme';
import { paintHollowCandles } from '@/lib/chart/premiumCandles';
import { BackfillPrimitive } from '@/lib/chart/backfillPrimitive';
import { missingAt, type BoxLine } from '@/lib/chart/boxSeries';
import { BoxZonesPrimitive } from '@/lib/chart/boxZonesPrimitive';
import {
  BOX_LINE_KEYS,
  boxLineColor,
  boxLineOptions,
  boxLineTitle,
  PERCENT_FORMAT,
  type BoxLineKey,
} from '@/lib/chart/boxLineOptions';
import type { SeriesVisibility } from '@/lib/chart/chartToggles';

/** 박스 차트 두 패널(김프·환율)과 그 위 계열·프리미티브 */
export interface BoxCharts {
  premiumChart: IChartApi;
  fxChart: IChartApi;
  /** 김프 선 — 숨겨도 툴팁·크로스헤어 동기화·음영의 기준 계열이다(#199 D3) */
  premium: ISeriesApi<'Line'>;
  candles: ISeriesApi<'Candlestick'>;
  fx: ISeriesApi<'Line'>;
  lines: Record<BoxLineKey, ISeriesApi<'Line'>>;
  /** 내 진입 김프 가로 점선(#199 D7) */
  mine: ISeriesApi<'Line'>;
  /** 환율 패널의 보이지 않는 시각 앵커 계열(design I3, CR1) */
  anchor: ISeriesApi<'Line'>;
  zones: BoxZonesPrimitive;
  backfill: BackfillPrimitive;
}

function candleColors(colors: ChartTheme) {
  return {
    upColor: colors.up,
    downColor: colors.down,
    borderUpColor: colors.up,
    borderDownColor: colors.down,
    wickUpColor: colors.up,
    wickDownColor: colors.down,
  };
}

function backfillStyle(colors: ChartTheme) {
  return { fill: colors.crosshair, text: colors.text, fontFamily: colors.fontFamily };
}

/** 두 패널과 계열을 만들고 음영·백필 프리미티브를 김프 선에 붙인다 */
export function createBoxCharts(premiumBox: HTMLElement, fxBox: HTMLElement, colors: ChartTheme): BoxCharts {
  const premiumChart = createChart(premiumBox, baseChartOptions(colors));
  const fxChart = createChart(fxBox, baseChartOptions(colors));

  const premium = premiumChart.addSeries(LineSeries, {
    color: colors.premium,
    lineWidth: 2,
    lineType: LineType.Simple, // 시세는 보간하지 않는다
    priceFormat: PERCENT_FORMAT,
  });
  const candles = premiumChart.addSeries(CandlestickSeries, {
    ...candleColors(colors),
    borderVisible: true,
    priceFormat: PERCENT_FORMAT,
  });
  const lines = Object.fromEntries(
    BOX_LINE_KEYS.map((key) => [key, premiumChart.addSeries(LineSeries, boxLineOptions(key, colors))]),
  ) as Record<BoxLineKey, ISeriesApi<'Line'>>;
  const mine = premiumChart.addSeries(LineSeries, {
    color: colors.warn,
    lineWidth: 2,
    lineStyle: LineStyle.Dashed,
    title: '진입',
    lastValueVisible: true,
    priceLineVisible: false,
    crosshairMarkerVisible: false,
    priceFormat: PERCENT_FORMAT,
  });
  const zones = new BoxZonesPrimitive();
  zones.setColors(colors.entry, colors.exit);
  premium.attachPrimitive(zones);
  const backfill = new BackfillPrimitive();
  backfill.setStyle(backfillStyle(colors));
  premium.attachPrimitive(backfill);

  const fx = fxChart.addSeries(LineSeries, {
    color: colors.fx,
    lineWidth: 2,
    lineType: LineType.Simple,
    priceFormat: { type: 'price', precision: 2, minMove: 0.01 },
  });
  const anchor = fxChart.addSeries(LineSeries, {
    visible: false,
    lastValueVisible: false,
    priceLineVisible: false,
    crosshairMarkerVisible: false,
  });

  return { premiumChart, fxChart, premium, candles, fx, lines, mine, anchor, zones, backfill };
}

/** 프리미티브를 떼고 두 패널을 지운다 */
export function removeBoxCharts(charts: BoxCharts) {
  charts.premium.detachPrimitive(charts.zones);
  charts.premium.detachPrimitive(charts.backfill);
  charts.premiumChart.remove();
  charts.fxChart.remove();
}

/** 계열 visible 만 바꾼다(숨긴 계열은 축 범위에서도 빠진다, #199 D2) */
export function applyBoxVisibility(charts: BoxCharts, v: SeriesVisibility) {
  charts.premium.applyOptions({ visible: v.premiumLine });
  charts.candles.applyOptions({ visible: v.premiumCandle });
  charts.lines.entry.applyOptions({ visible: v.entry });
  charts.lines.mid.applyOptions({ visible: v.mid });
  charts.lines.exit.applyOptions({ visible: v.exit });
  charts.lines.high.applyOptions({ visible: v.high });
  charts.lines.low.applyOptions({ visible: v.low });
  charts.mine.applyOptions({ visible: v.mine });
  charts.zones.setShown(v.entryZone, v.exitZone);
  charts.backfill.setVisible(v.backfill);
}

/** 모든 계열·음영·백필 구간을 비운다(봉 간격 전환) */
export function clearBoxCharts(charts: BoxCharts) {
  for (const series of [charts.premium, charts.candles, charts.fx, charts.anchor, charts.mine, ...Object.values(charts.lines)]) {
    series.setData([]);
  }
  charts.zones.setSegments([]);
  charts.backfill.setRuns([]);
}

/** 테마 전환: 새 토큰 색만 넣는다(차트를 다시 만들지 않는다). 봉은 속 빈 봉 색을 새로 칠한다 */
export function applyBoxTheme(charts: BoxCharts, colors: ChartTheme, candles: CandlestickData<UTCTimestamp>[]) {
  charts.premiumChart.applyOptions(baseChartOptions(colors));
  charts.fxChart.applyOptions(baseChartOptions(colors));
  charts.premium.applyOptions({ color: colors.premium });
  charts.candles.applyOptions(candleColors(colors));
  if (candles.length > 0) charts.candles.setData(paintHollowCandles(candles, colors.up, colors.down));
  charts.fx.applyOptions({ color: colors.fx });
  charts.mine.applyOptions({ color: colors.warn });
  for (const key of BOX_LINE_KEYS) charts.lines[key].applyOptions({ color: boxLineColor(key, colors) });
  charts.zones.setColors(colors.entry, colors.exit);
  charts.backfill.setStyle(backfillStyle(colors));
}

/**
 * 박스선 축 라벨(`P30 0.99%`)은 보이는 마지막 점 값을 쓴다. 보이는 오른쪽 끝 날이 결손이면 그 값은 투명 점에 넣어 둔
 * 다른 날 박스 값이므로 다섯 줄 라벨을 끈다(CR2 확장, #181 — 과거 결손 구간만 보일 때). lightweight-charts 는
 * `lastValueVisible: false` 여도 `title` 을 그리므로 제목도 비운다. 바뀔 때만 옵션을 넣는다.
 */
export function syncBoxLabels(charts: BoxCharts, entryLine: BoxLine, shown: { current: boolean | null }) {
  const visible = charts.premiumChart.timeScale().getVisibleRange();
  const right = visible ? (visible.to as number) : (entryLine[entryLine.length - 1]?.time ?? 0);
  const show = !missingAt(entryLine, right);
  if (shown.current === show) return;
  shown.current = show;
  for (const key of BOX_LINE_KEYS) {
    charts.lines[key].applyOptions({ lastValueVisible: show, title: show ? boxLineTitle(key) : '' });
  }
}
