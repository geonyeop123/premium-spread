'use client';

import { useEffect, useRef, useState } from 'react';
import {
  createChart,
  LineSeries,
  LineStyle,
  LineType,
  type IChartApi,
  type ISeriesApi,
  type LineSeriesPartialOptions,
} from 'lightweight-charts';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { Button } from '@/components/ui/button';
import { ChartPanelState } from '@/components/chart/ChartPanelState';
import { bindCrosshairSync, bindTooltip, ChartTooltip, PanelLabel } from '@/components/chart/ChartParts';
import { formatPercent, formatUsd } from '@/lib/format';
import { cn } from '@/lib/utils';
import { useTheme } from '@/lib/useTheme';
import { usePolling } from '@/lib/usePolling';
import { baseChartOptions, readChartTheme, type ChartTheme } from '@/lib/chart/chartTheme';
import { toPremiumSeries } from '@/lib/chart/premiumSeries';
import { logicalRangeScaleOf, setSharedTimeRange, syncVisibleRange } from '@/lib/chart/syncVisibleRange';
import { boxAt, timeAnchor, toBoxOverlay, type BoxSegment } from '@/lib/chart/boxSeries';
import { BoxZonesPrimitive } from '@/lib/chart/boxZonesPrimitive';
import { boxLegend, boxTooltipRows, type LegendItem } from '@/lib/box/boxChartStates';
import {
  BOX_INTERVALS,
  boxChartApi,
  loadBoxChart,
  type BoxChartData,
  type BoxInterval,
} from '@/lib/box/boxChartData';

const PREMIUM_HEIGHT = 280;
const FX_HEIGHT = 160;
const API = boxChartApi('BTC');
const EMPTY_RANGE = { boxes: [], missingDates: [] };

const LINE_KEYS = ['entry', 'mid', 'exit', 'high', 'low'] as const;
type LineKey = (typeof LINE_KEYS)[number];

const percentFormat = { type: 'custom', minMove: 0.01, formatter: (v: number) => formatPercent(v) } as const;

/** 박스선 다섯 줄의 모양(design I6). 선 끝 직접 라벨 = title + 마지막 값 축 라벨(`P30 0.99%`). */
const LINE_SPECS: Record<LineKey, { title: string; color: (t: ChartTheme) => string; style: LineStyle }> = {
  entry: { title: 'P30', color: (t) => t.entry, style: LineStyle.Solid },
  mid: { title: 'P50', color: (t) => t.text, style: LineStyle.Solid },
  exit: { title: 'P80', color: (t) => t.exit, style: LineStyle.Solid },
  high: { title: '최고', color: (t) => t.crosshair, style: LineStyle.Dotted },
  low: { title: '최저', color: (t) => t.crosshair, style: LineStyle.Dotted },
};

const SWATCH_CLASS: Record<NonNullable<LegendItem['swatch']>, string> = {
  premium: 'h-0.5 rounded-full bg-chart-premium',
  entry: 'h-0.5 bg-entry',
  mid: 'h-0.5 bg-chart-axis',
  exit: 'h-0.5 bg-exit',
  extreme: 'h-0 border-t-2 border-dotted border-chart-crosshair',
};

interface Charts {
  premiumChart: IChartApi;
  fxChart: IChartApi;
  premium: ISeriesApi<'Line'>;
  fx: ISeriesApi<'Line'>;
  lines: Record<LineKey, ISeriesApi<'Line'>>;
  /** 환율 패널의 보이지 않는 시각 앵커 계열(design I3, CR1) */
  anchor: ISeriesApi<'Line'>;
  zones: BoxZonesPrimitive;
}

function Legend({ items }: { items: LegendItem[] }) {
  return (
    <ul aria-label="범례" className="flex min-h-5 flex-wrap items-center gap-x-3 gap-y-1 px-1 pb-1 text-xs">
      {items.map((item) => (
        <li key={item.key} className="flex items-center gap-1.5">
          {item.swatch && <span aria-hidden className={cn('inline-block w-3', SWATCH_CLASS[item.swatch])} />}
          <span className={item.swatch ? 'font-medium text-foreground' : 'text-muted-foreground'}>{item.label}</span>
          {item.key === 'premium' && <span className="text-muted-foreground">(%)</span>}
        </li>
      ))}
    </ul>
  );
}

/**
 * 박스 화면 메인 차트(design I3~I8). 김프 패널(김프 + P30·P50·P80 계단선 + 30일 최고·최저 점선 + 진입·정리 음영)과
 * 환율 패널을 위아래로 두고 logical range·크로스헤어를 동기화한다. 김프 패널 시간축에는 박스선만의 시각이 더 있으므로
 * 환율 패널에 같은 시각을 가진 보이지 않는 계열을 둔다 — 김프·환율 계열에는 whitespace 를 끼우지 않는다.
 */
export function BoxChart() {
  const premiumBoxRef = useRef<HTMLDivElement>(null);
  const fxBoxRef = useRef<HTMLDivElement>(null);
  const premiumTipRef = useRef<HTMLDivElement>(null);
  const fxTipRef = useRef<HTMLDivElement>(null);
  const chartsRef = useRef<Charts | null>(null);
  const segmentsRef = useRef<BoxSegment[]>([]);
  /** 박스 조회가 실패해 박스 정보가 아예 없다(툴팁이 범례와 같은 문구를 쓴다) */
  const boxUnavailableRef = useRef(false);
  const needsFitRef = useRef(true);
  /** 현재 봉 간격의 마지막 결과(다음 폴링이 최근 구간만 받아 합칠 기준) */
  const snapshotRef = useRef<BoxChartData | null>(null);
  /** 봉 간격 전환마다 올린다. 전환 전 요청의 늦은 응답이 새 간격의 기준을 덮지 못하게 한다 */
  const generationRef = useRef(0);
  const [activeInterval, setActiveInterval] = useState<BoxInterval>('1h');
  const theme = useTheme();

  useEffect(() => {
    if (!premiumBoxRef.current || !fxBoxRef.current || !premiumTipRef.current || !fxTipRef.current) return;

    const colors = readChartTheme();
    const premiumChart = createChart(premiumBoxRef.current, baseChartOptions(colors));
    const fxChart = createChart(fxBoxRef.current, baseChartOptions(colors));

    const premium = premiumChart.addSeries(LineSeries, {
      color: colors.premium,
      lineWidth: 2,
      lineType: LineType.Simple, // 시세는 보간하지 않는다
      priceFormat: percentFormat,
    });
    const boxLine = (key: LineKey): ISeriesApi<'Line'> => {
      const spec = LINE_SPECS[key];
      const options: LineSeriesPartialOptions = {
        color: spec.color(colors),
        lineWidth: 1,
        lineStyle: spec.style,
        lineType: LineType.WithSteps,
        title: spec.title,
        lastValueVisible: true,
        priceLineVisible: false,
        crosshairMarkerVisible: false,
        priceFormat: percentFormat,
      };
      return premiumChart.addSeries(LineSeries, options);
    };
    const lines = Object.fromEntries(LINE_KEYS.map((key) => [key, boxLine(key)])) as Record<LineKey, ISeriesApi<'Line'>>;
    const zones = new BoxZonesPrimitive();
    zones.setColors(colors.entry, colors.exit);
    premium.attachPrimitive(zones);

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

    chartsRef.current = { premiumChart, fxChart, premium, fx, lines, anchor, zones };

    const unsync = syncVisibleRange(
      logicalRangeScaleOf(premiumChart.timeScale()),
      logicalRangeScaleOf(fxChart.timeScale()),
    );
    const unbindPremiumTip = bindTooltip(premiumChart, premium, premiumTipRef.current, formatPercent, (time) =>
      boxTooltipRows(boxAt(segmentsRef.current, time), boxUnavailableRef.current),
    );
    const unbindFxTip = bindTooltip(fxChart, fx, fxTipRef.current, (v) => `${formatUsd(v)} KRW`);
    const unbindCrosshair = bindCrosshairSync({ chart: premiumChart, series: premium }, { chart: fxChart, series: fx });

    return () => {
      unsync();
      unbindPremiumTip();
      unbindFxTip();
      unbindCrosshair();
      premium.detachPrimitive(zones);
      premiumChart.remove();
      fxChart.remove();
      chartsRef.current = null;
    };
  }, []);

  // 봉 간격 전환: 기준 데이터·맞춤 상태를 비운다. usePolling 보다 먼저 선언해 첫 조회 전에 실행되게 한다.
  useEffect(() => {
    generationRef.current += 1;
    snapshotRef.current = null;
    needsFitRef.current = true;
    segmentsRef.current = [];
    boxUnavailableRef.current = false;
    const charts = chartsRef.current;
    if (!charts) return;
    for (const series of [charts.premium, charts.fx, charts.anchor, ...Object.values(charts.lines)]) series.setData([]);
    charts.zones.setSegments([]);
  }, [activeInterval]);

  const { data, error } = usePolling(
    () => {
      const generation = generationRef.current;
      return loadBoxChart(activeInterval, new Date(), snapshotRef.current, API).then((next) => {
        if (generationRef.current === generation) snapshotRef.current = next;
        return next;
      });
    },
    BOX_INTERVALS.find((i) => i.value === activeInterval)!.refreshMs,
    activeInterval,
  );

  useEffect(() => {
    const charts = chartsRef.current;
    if (!charts || !data) return;

    const { premium, fx } = toPremiumSeries(data.rows);
    const times = premium.map((p) => p.time);
    const overlay = toBoxOverlay(data.range ?? EMPTY_RANGE, times);

    charts.premium.setData(premium);
    charts.fx.setData(fx);
    for (const key of LINE_KEYS) {
      charts.lines[key].setData(overlay.lines[key]);
      // 마지막 날이 결손이면 마지막 점은 투명 점 — 그 값이 가격 축 라벨로 나오지 않게 한다(CR2)
      charts.lines[key].applyOptions({ lastValueVisible: !overlay.lastIsMissing });
    }
    // 김프 패널 시간축 = 김프 점 ∪ 박스선 점. 환율 패널에 같은 시각 집합을 둬 logical 인덱스를 맞춘다(I3)
    charts.anchor.setData(timeAnchor(times, overlay));
    charts.zones.setSegments(overlay.segments);
    segmentsRef.current = overlay.segments;
    boxUnavailableRef.current = data.range == null && data.boxError;

    // 첫 데이터: 두 패널을 같은 [from, to] 로 맞춘다
    if (needsFitRef.current && times.length > 0) {
      needsFitRef.current = false;
      setSharedTimeRange([charts.premiumChart.timeScale(), charts.fxChart.timeScale()], {
        from: times[0],
        to: times[times.length - 1],
      });
    }
  }, [data]);

  useEffect(() => {
    // 테마 전환: 토큰을 다시 읽어 색만 바꾼다(차트를 다시 만들지 않는다)
    const charts = chartsRef.current;
    if (!charts) return;
    const colors = readChartTheme();
    charts.premiumChart.applyOptions(baseChartOptions(colors));
    charts.fxChart.applyOptions(baseChartOptions(colors));
    charts.premium.applyOptions({ color: colors.premium });
    charts.fx.applyOptions({ color: colors.fx });
    for (const key of LINE_KEYS) charts.lines[key].applyOptions({ color: LINE_SPECS[key].color(colors) });
    charts.zones.setColors(colors.entry, colors.exit);
  }, [theme]);

  const panelStatus = data == null ? (error ? 'error' : 'loading') : null;
  const legend = data == null ? [] : boxLegend(data.range?.boxes.length ?? 0, data.boxError);

  return (
    <Card>
      <CardHeader className="flex items-center justify-between">
        <CardTitle>BTC 김프 박스</CardTitle>
        <div className="flex gap-1" role="group" aria-label="봉 간격">
          {BOX_INTERVALS.map(({ label, value }) => (
            <Button
              key={value}
              variant={activeInterval === value ? 'secondary' : 'ghost'}
              size="xs"
              aria-pressed={activeInterval === value}
              onClick={() => setActiveInterval(value)}
            >
              {label}
            </Button>
          ))}
        </div>
      </CardHeader>
      <CardContent className="space-y-3">
        <section aria-label="김프 차트">
          <Legend items={legend} />
          <div className="relative" style={{ height: PREMIUM_HEIGHT }}>
            <div ref={premiumBoxRef} className="absolute inset-0" />
            {data?.aggregationError && (
              // 이전 데이터를 계속 그리되 갱신이 멈췄음을 알린다(D20). 다음 조회가 성공하면 사라진다
              <div
                role="status"
                className="pointer-events-none absolute top-1 left-1 z-10 flex items-center gap-1.5 rounded-sm border bg-card/90 px-1.5 py-0.5 text-xs text-muted-foreground"
              >
                <span aria-hidden className="inline-block size-1.5 rounded-full bg-status-warn" />
                갱신 실패 — 다음 갱신 때 다시 시도합니다
              </div>
            )}
            <ChartTooltip tooltipRef={premiumTipRef} extraRows />
            {panelStatus && (
              <div className="absolute inset-0 z-20">
                <ChartPanelState status={panelStatus} height={PREMIUM_HEIGHT} />
              </div>
            )}
          </div>
        </section>
        <section aria-label="환율 차트" className="border-t pt-3">
          <PanelLabel swatchClass="bg-chart-fx" name="환율" unit="KRW" />
          <div className="relative" style={{ height: FX_HEIGHT }}>
            <div ref={fxBoxRef} className="absolute inset-0" />
            <ChartTooltip tooltipRef={fxTipRef} />
            {panelStatus && (
              <div className="absolute inset-0 z-20">
                <ChartPanelState status={panelStatus} height={FX_HEIGHT} />
              </div>
            )}
          </div>
        </section>
      </CardContent>
    </Card>
  );
}
