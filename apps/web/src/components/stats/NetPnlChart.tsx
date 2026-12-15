'use client';

import { useEffect, useRef } from 'react';
import { createChart, LineSeries, LineStyle, type ISeriesApi } from 'lightweight-charts';
import { bindTooltip, ChartTooltip } from '@/components/chart/ChartParts';
import { ChartPanelState } from '@/components/chart/ChartPanelState';
import { baseChartOptions, readChartTheme } from '@/lib/chart/chartTheme';
import type { NetPnlPoint } from '@/lib/account/positionView';
import { formatSignedKrw } from '@/lib/pnl/pnlView';
import { useTheme } from '@/lib/useTheme';

const HEIGHT = 180;

/**
 * 순손익 추이(진입 이후, design D6). 선 하나(`--chart-premium`)와 0원 점선. 변환은 `netPnlPoints`(positionView)가 한다.
 * 실패·빈 상태는 부모가 정한다 — 점이 없으면 빈 상태만 그린다.
 */
export function NetPnlChart({ points }: { points: NetPnlPoint[] }) {
  const boxRef = useRef<HTMLDivElement>(null);
  const tipRef = useRef<HTMLDivElement>(null);
  const seriesRef = useRef<ISeriesApi<'Line'> | null>(null);
  const chartRef = useRef<ReturnType<typeof createChart> | null>(null);
  const theme = useTheme();
  const hasData = points.length > 0;

  useEffect(() => {
    if (!hasData || !boxRef.current || !tipRef.current) return;
    const colors = readChartTheme();
    const chart = createChart(boxRef.current, baseChartOptions(colors));
    const series = chart.addSeries(LineSeries, {
      color: colors.premium,
      lineWidth: 2,
      priceFormat: { type: 'custom', minMove: 1, formatter: (v: number) => formatSignedKrw(Math.round(v)) },
    });
    series.createPriceLine({ price: 0, color: colors.text, lineWidth: 1, lineStyle: LineStyle.Dashed, axisLabelVisible: false });
    chartRef.current = chart;
    seriesRef.current = series;
    const unbindTip = bindTooltip(chart, series, tipRef.current, (v) => formatSignedKrw(Math.round(v)));
    return () => {
      unbindTip();
      chart.remove();
      chartRef.current = null;
      seriesRef.current = null;
    };
  }, [hasData]);

  useEffect(() => {
    seriesRef.current?.setData(points);
    chartRef.current?.timeScale().fitContent();
  }, [points, hasData]);

  useEffect(() => {
    const colors = readChartTheme();
    chartRef.current?.applyOptions(baseChartOptions(colors));
    seriesRef.current?.applyOptions({ color: colors.premium });
  }, [theme]);

  if (!hasData) return <ChartPanelState status="empty" height={HEIGHT} />;
  return (
    <div className="relative" style={{ height: HEIGHT }}>
      <div ref={boxRef} className="absolute inset-0" />
      <ChartTooltip tooltipRef={tipRef} />
    </div>
  );
}

export const NET_PNL_CHART_HEIGHT = HEIGHT;
