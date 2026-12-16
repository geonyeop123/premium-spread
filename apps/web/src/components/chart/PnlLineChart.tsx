'use client';

import { useEffect, useRef } from 'react';
import { createChart, LineSeries, LineStyle, LineType, type ISeriesApi } from 'lightweight-charts';
import { bindTooltip, ChartTooltip } from '@/components/chart/ChartParts';
import { ChartPanelState } from '@/components/chart/ChartPanelState';
import { baseChartOptions, readChartTheme } from '@/lib/chart/chartTheme';
import type { LinePoint } from '@/lib/chart/linePoints';
import { useTheme } from '@/lib/useTheme';

export interface PnlLineChartProps {
  points: LinePoint[];
  height: number;
  /** 가격축·툴팁 값 표기 */
  formatValue: (v: number) => string;
  /** 확정 시점마다 값이 바뀌는 계단선(누적 확정 손익) */
  step?: boolean;
  /** 0 점선 */
  zeroLine?: boolean;
}

/**
 * 손익 선 차트 하나(#223 D3) — 순손익 추이(거래통계)와 누적 확정 손익(손익 화면)이 쓴다. 변환은 `toLinePoints` 가 한다.
 * 화면 맞춤(fitContent)은 차트를 만든 뒤 처음 데이터에서만 한다 — 폴링 갱신이 사용자가 잡은 줌·스크롤을 되돌리지 않게.
 * 실패·빈 상태는 부모가 정한다. 점이 없으면 빈 상태만 그린다.
 */
export function PnlLineChart({ points, height, formatValue, step = false, zeroLine = false }: PnlLineChartProps) {
  const boxRef = useRef<HTMLDivElement>(null);
  const tipRef = useRef<HTMLDivElement>(null);
  const seriesRef = useRef<ISeriesApi<'Line'> | null>(null);
  const chartRef = useRef<ReturnType<typeof createChart> | null>(null);
  const needsFitRef = useRef(false);
  const formatRef = useRef(formatValue);
  const theme = useTheme();
  const hasData = points.length > 0;

  // 표기 함수가 바뀌어도 차트를 다시 만들지 않는다 — 가격축·툴팁이 이 ref 를 읽는다
  useEffect(() => {
    formatRef.current = formatValue;
  }, [formatValue]);

  useEffect(() => {
    if (!hasData || !boxRef.current || !tipRef.current) return;
    const colors = readChartTheme();
    const chart = createChart(boxRef.current, baseChartOptions(colors));
    const series = chart.addSeries(LineSeries, {
      color: colors.premium,
      lineWidth: 2,
      lineType: step ? LineType.WithSteps : LineType.Simple,
      priceFormat: { type: 'custom', minMove: 1, formatter: (v: number) => formatRef.current(v) },
    });
    if (zeroLine) {
      series.createPriceLine({ price: 0, color: colors.text, lineWidth: 1, lineStyle: LineStyle.Dashed, axisLabelVisible: false });
    }
    chartRef.current = chart;
    seriesRef.current = series;
    needsFitRef.current = true;
    const unbindTip = bindTooltip(chart, series, tipRef.current, (v) => formatRef.current(v));
    return () => {
      unbindTip();
      chart.remove();
      chartRef.current = null;
      seriesRef.current = null;
    };
  }, [hasData, step, zeroLine]);

  useEffect(() => {
    const series = seriesRef.current;
    if (!series) return;
    series.setData(points);
    if (needsFitRef.current) {
      chartRef.current?.timeScale().fitContent();
      needsFitRef.current = false;
    }
  }, [points, hasData, step, zeroLine]);

  useEffect(() => {
    const colors = readChartTheme();
    chartRef.current?.applyOptions(baseChartOptions(colors));
    seriesRef.current?.applyOptions({ color: colors.premium });
  }, [theme]);

  if (!hasData) return <ChartPanelState status="empty" height={height} />;
  return (
    <div className="relative" style={{ height }}>
      <div ref={boxRef} className="absolute inset-0" />
      <ChartTooltip tooltipRef={tipRef} />
    </div>
  );
}
