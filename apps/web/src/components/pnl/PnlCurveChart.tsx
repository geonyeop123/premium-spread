'use client';

import { useEffect, useRef } from 'react';
import { createChart, LineSeries, LineType, type ISeriesApi } from 'lightweight-charts';
import { bindTooltip, ChartTooltip } from '@/components/chart/ChartParts';
import { ChartPanelState } from '@/components/chart/ChartPanelState';
import { formatKrw } from '@/lib/format';
import { useTheme } from '@/lib/useTheme';
import { baseChartOptions, readChartTheme } from '@/lib/chart/chartTheme';
import type { CurvePoint } from '@/lib/pnl/pnlView';

const HEIGHT = 240;

/** 누적 확정 손익 계단선. 변환은 `curvePoints`(pnlView)가 하고 여기서는 그리기만 한다. */
export function PnlCurveChart({ points }: { points: CurvePoint[] }) {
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
      lineType: LineType.WithSteps, // 확정 시점마다 값이 계단으로 바뀐다
      priceFormat: { type: 'custom', minMove: 1, formatter: (v: number) => `${formatKrw(v)}원` },
    });
    chartRef.current = chart;
    seriesRef.current = series;
    const unbindTip = bindTooltip(chart, series, tipRef.current, (v) => `${formatKrw(v)}원`);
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
