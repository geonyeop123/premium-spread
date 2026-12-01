'use client';

import { useCallback, useEffect, useRef, useState } from 'react';
import {
  createChart,
  LineSeries,
  type IChartApi,
  type ISeriesApi,
  type LineData,
  type MouseEventParams,
  type Time,
} from 'lightweight-charts';
import { apiClient } from '@/lib/api';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { Button } from '@/components/ui/button';
import { formatPercent, formatUsd } from '@/lib/format';
import { useTheme } from '@/lib/useTheme';
import { baseChartOptions, readChartTheme } from '@/lib/chart/chartTheme';
import { toPremiumSeries, type AggregationRow } from '@/lib/chart/premiumSeries';
import { setSharedTimeRange, syncTimeRange, type TimeScaleLike } from '@/lib/chart/syncTimeRange';
import { formatChartTime } from '@/lib/chart/time';

interface AggregationResponse {
  data: AggregationRow[];
  hasMore: boolean;
}

const INTERVALS = [
  { label: '1분', value: '1m', refreshMs: 10_000, rangeHours: 2, chunkHours: 2, maxHours: 24 },
  { label: '1시간', value: '1h', refreshMs: 60_000, rangeHours: 48, chunkHours: 48, maxHours: 720 },
  { label: '1일', value: '1d', refreshMs: 300_000, rangeHours: 720, chunkHours: 720, maxHours: 8760 },
] as const;

const PREMIUM_HEIGHT = 280;
const FX_HEIGHT = 160;

function truncateDate(date: Date, interval: string): Date {
  const d = new Date(date.getTime());
  d.setSeconds(0, 0);
  if (interval === '1h' || interval === '1d') d.setMinutes(0);
  if (interval === '1d') d.setHours(0);
  return d;
}

/** lightweight-charts timeScale 을 동기화 함수의 최소 인터페이스로 본다(시각은 UTCTimestamp 숫자만 쓴다). */
const timeScaleOf = (chart: IChartApi) => chart.timeScale() as unknown as TimeScaleLike;

/** 크로스헤어 위치에 시각(KST)·값 툴팁을 띄운다. 매 이동마다 리렌더하지 않도록 DOM 을 직접 고친다. */
function bindTooltip(
  chart: IChartApi,
  series: ISeriesApi<'Line'>,
  tooltip: HTMLDivElement,
  formatValue: (v: number) => string,
) {
  const handler = (param: MouseEventParams<Time>) => {
    const point = param.point;
    const data = param.seriesData.get(series) as LineData | undefined;
    if (!point || param.time == null || !data || data.value == null) {
      tooltip.style.display = 'none';
      return;
    }
    const [timeEl, valueEl] = tooltip.children as unknown as HTMLElement[];
    timeEl.textContent = typeof param.time === 'number' ? formatChartTime(param.time) : String(param.time);
    valueEl.textContent = formatValue(data.value);
    tooltip.style.display = 'block';
    const width = tooltip.offsetWidth;
    const host = tooltip.parentElement?.clientWidth ?? 0;
    const left = point.x + 12 + width > host ? point.x - 12 - width : point.x + 12;
    tooltip.style.transform = `translate(${Math.max(0, left)}px, 8px)`;
  };
  chart.subscribeCrosshairMove(handler);
  return () => chart.unsubscribeCrosshairMove(handler);
}

function ChartTooltip({ tooltipRef }: { tooltipRef: React.RefObject<HTMLDivElement | null> }) {
  return (
    <div
      ref={tooltipRef}
      className="pointer-events-none absolute top-0 left-0 z-10 hidden rounded-sm border bg-popover px-2 py-1 font-mono text-xs tabular-nums shadow-sm"
    >
      <div className="text-muted-foreground" />
      <div className="font-semibold text-popover-foreground" />
    </div>
  );
}

function PanelLabel({ swatchClass, name, unit }: { swatchClass: string; name: string; unit: string }) {
  return (
    <div className="flex items-center gap-1.5 px-1 pb-1 text-xs">
      <span aria-hidden className={`inline-block h-0.5 w-3 rounded-full ${swatchClass}`} />
      <span className="font-medium text-foreground">{name}</span>
      <span className="text-muted-foreground">({unit})</span>
    </div>
  );
}

/**
 * 대시보드 김프 추이. 김프(위)와 환율(아래)을 두 패널로 나누고 시간축을 동기화한다 (design D11 — 이중 y축 금지).
 */
export function PremiumChart() {
  const premiumBoxRef = useRef<HTMLDivElement>(null);
  const fxBoxRef = useRef<HTMLDivElement>(null);
  const premiumTipRef = useRef<HTMLDivElement>(null);
  const fxTipRef = useRef<HTMLDivElement>(null);
  const premiumChartRef = useRef<IChartApi | null>(null);
  const fxChartRef = useRef<IChartApi | null>(null);
  const premiumSeriesRef = useRef<ISeriesApi<'Line'> | null>(null);
  const fxSeriesRef = useRef<ISeriesApi<'Line'> | null>(null);
  const [activeInterval, setActiveInterval] = useState<string>('1m');
  const theme = useTheme();

  const rawDataRef = useRef<AggregationRow[]>([]);
  const loadedFromRef = useRef<Date>(new Date());
  const hasMoreRef = useRef(true);
  const isLoadingPastRef = useRef(false);
  const needsFitRef = useRef(true);
  const activeIntervalRef = useRef(activeInterval);

  useEffect(() => {
    activeIntervalRef.current = activeInterval;
  }, [activeInterval]);

  const render = useCallback(() => {
    const { premium, fx } = toPremiumSeries(rawDataRef.current);
    premiumSeriesRef.current?.setData(premium);
    fxSeriesRef.current?.setData(fx);

    // 초기·인터벌 전환 뒤 첫 데이터: 두 패널을 같은 [from, to] 로 맞춘다
    if (needsFitRef.current && premium.length > 0 && premiumChartRef.current && fxChartRef.current) {
      needsFitRef.current = false;
      setSharedTimeRange([timeScaleOf(premiumChartRef.current), timeScaleOf(fxChartRef.current)], {
        from: premium[0].time,
        to: premium[premium.length - 1].time,
      });
    }
  }, []);

  const mergeData = useCallback(
    (newRaw: AggregationRow[], prepend: boolean) => {
      if (prepend) {
        rawDataRef.current = [...newRaw, ...rawDataRef.current];
      } else {
        const cutoffTime = newRaw.length > 0 ? newRaw[0].observedAt : null;
        const pastRaw = cutoffTime
          ? rawDataRef.current.filter((d) => d.observedAt < cutoffTime)
          : rawDataRef.current;
        rawDataRef.current = [...pastRaw, ...newRaw];
      }
      render();
    },
    [render],
  );

  const fetchLatest = useCallback(
    async (interval: string) => {
      const config = INTERVALS.find((i) => i.value === interval)!;
      const to = new Date();
      const from = truncateDate(new Date(to.getTime() - config.rangeHours * 60 * 60 * 1000), interval);

      try {
        const res = await apiClient<AggregationResponse>(
          `/premiums/aggregation/BTC?interval=${interval}&from=${from.toISOString()}&to=${to.toISOString()}`,
        );
        mergeData(res.data ?? [], false);
      } catch {
        // 다음 폴링에서 재시도
      }
    },
    [mergeData],
  );

  const fetchPast = useCallback(
    async (interval: string) => {
      if (isLoadingPastRef.current || !hasMoreRef.current) return;

      const config = INTERVALS.find((i) => i.value === interval)!;
      const to = loadedFromRef.current;
      const from = new Date(to.getTime() - config.chunkHours * 60 * 60 * 1000);

      const maxFrom = new Date(Date.now() - config.maxHours * 60 * 60 * 1000);
      if (from <= maxFrom) {
        from.setTime(maxFrom.getTime());
      }

      isLoadingPastRef.current = true;
      try {
        const res = await apiClient<AggregationResponse>(
          `/premiums/aggregation/BTC?interval=${interval}&from=${from.toISOString()}&to=${to.toISOString()}`,
        );

        mergeData(res.data ?? [], true);
        loadedFromRef.current = from;

        if (!res.hasMore) hasMoreRef.current = false;
      } catch {
        // 무시
      } finally {
        isLoadingPastRef.current = false;
      }
    },
    [mergeData],
  );

  useEffect(() => {
    if (!premiumBoxRef.current || !fxBoxRef.current || !premiumTipRef.current || !fxTipRef.current) return;

    const colors = readChartTheme();
    const premiumChart = createChart(premiumBoxRef.current, baseChartOptions(colors));
    const fxChart = createChart(fxBoxRef.current, baseChartOptions(colors));

    const premiumSeries = premiumChart.addSeries(LineSeries, {
      color: colors.premium,
      lineWidth: 2,
      priceFormat: { type: 'custom', minMove: 0.01, formatter: (v: number) => formatPercent(v) },
    });
    const fxSeries = fxChart.addSeries(LineSeries, {
      color: colors.fx,
      lineWidth: 2,
      priceFormat: { type: 'price', precision: 2, minMove: 0.01 },
    });

    premiumChartRef.current = premiumChart;
    fxChartRef.current = fxChart;
    premiumSeriesRef.current = premiumSeries;
    fxSeriesRef.current = fxSeries;

    const unsync = syncTimeRange(timeScaleOf(premiumChart), timeScaleOf(fxChart));
    const unbindPremiumTip = bindTooltip(premiumChart, premiumSeries, premiumTipRef.current, formatPercent);
    const unbindFxTip = bindTooltip(fxChart, fxSeries, fxTipRef.current, (v) => `${formatUsd(v)} KRW`);

    // 왼쪽 끝 가까이 스크롤하면 과거 구간을 더 불러온다(두 패널이 동기화돼 있어 김프 패널만 본다)
    let debounceTimer: ReturnType<typeof setTimeout> | null = null;
    premiumChart.timeScale().subscribeVisibleLogicalRangeChange((logicalRange) => {
      if (logicalRange === null) return;
      if (logicalRange.from < 10) {
        if (debounceTimer) clearTimeout(debounceTimer);
        debounceTimer = setTimeout(() => {
          fetchPast(activeIntervalRef.current);
        }, 300);
      }
    });

    render();

    return () => {
      if (debounceTimer) clearTimeout(debounceTimer);
      unsync();
      unbindPremiumTip();
      unbindFxTip();
      premiumChart.remove();
      fxChart.remove();
      premiumChartRef.current = null;
      fxChartRef.current = null;
      premiumSeriesRef.current = null;
      fxSeriesRef.current = null;
    };
  }, [fetchPast, render]);

  useEffect(() => {
    // 테마 전환: 토큰을 다시 읽어 색만 바꾼다(차트를 다시 만들지 않는다)
    const colors = readChartTheme();
    premiumChartRef.current?.applyOptions(baseChartOptions(colors));
    fxChartRef.current?.applyOptions(baseChartOptions(colors));
    premiumSeriesRef.current?.applyOptions({ color: colors.premium });
    fxSeriesRef.current?.applyOptions({ color: colors.fx });
  }, [theme]);

  useEffect(() => {
    // 인터벌 전환 시 초기화
    rawDataRef.current = [];
    needsFitRef.current = true;
    render();
    const config = INTERVALS.find((i) => i.value === activeInterval)!;
    loadedFromRef.current = new Date(Date.now() - config.rangeHours * 60 * 60 * 1000);
    hasMoreRef.current = true;

    fetchLatest(activeInterval);
    const timer = setInterval(() => fetchLatest(activeInterval), config.refreshMs);
    return () => clearInterval(timer);
  }, [activeInterval, fetchLatest, render]);

  return (
    <Card>
      <CardHeader className="flex items-center justify-between">
        <CardTitle>BTC 김프 추이</CardTitle>
        <div className="flex gap-1" role="group" aria-label="봉 간격">
          {INTERVALS.map(({ label, value }) => (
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
          <PanelLabel swatchClass="bg-chart-premium" name="김프" unit="%" />
          <div className="relative" style={{ height: PREMIUM_HEIGHT }}>
            <div ref={premiumBoxRef} className="absolute inset-0" />
            <ChartTooltip tooltipRef={premiumTipRef} />
          </div>
        </section>
        <section aria-label="환율 차트" className="border-t pt-3">
          <PanelLabel swatchClass="bg-chart-fx" name="환율" unit="KRW" />
          <div className="relative" style={{ height: FX_HEIGHT }}>
            <div ref={fxBoxRef} className="absolute inset-0" />
            <ChartTooltip tooltipRef={fxTipRef} />
          </div>
        </section>
      </CardContent>
    </Card>
  );
}
