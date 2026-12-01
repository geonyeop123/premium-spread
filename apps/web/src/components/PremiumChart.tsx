'use client';

import { useCallback, useEffect, useRef, useState } from 'react';
import {
  createChart,
  LineSeries,
  LineType,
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
import { mergeAggregationRows, toPremiumSeries, type AggregationRow } from '@/lib/chart/premiumSeries';
import { logicalRangeScaleOf, setSharedTimeRange, syncVisibleRange } from '@/lib/chart/syncVisibleRange';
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
    // 사용자 마우스가 아닌 알림(폴링 setData 뒤 크로스헤어 갱신)은 이미 보이는 툴팁의 값만 고친다.
    // 반대 패널이 맞춰 그린 크로스헤어에는 툴팁을 새로 띄우지 않는다 — 축 라벨이 시각·값을 보인다.
    if (!param.sourceEvent && tooltip.style.display !== 'block') return;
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

/**
 * 한 패널에서 마우스가 움직이면 반대 패널에도 같은 시각에 크로스헤어를 그린다.
 * - 두 계열은 점 집합·순서가 같아(whitespace) 같은 논리 인덱스로 값을 찾는다. 환율 결손 시각이면 반대쪽을 지운다.
 * - setCrosshairPosition·clearCrosshairPosition 은 이벤트를 내지 않아 핑퐁이 없다.
 * - 마지막으로 사용자 마우스가 올라간 패널(active)의 알림만 넘긴다. 마우스가 떠날 때(point 없음)도 그 패널이
 *   알리므로 반대쪽이 지워진다. 반대 패널의 폴링 갱신 알림이 마우스가 있는 패널을 지우지 않게 한다.
 */
function bindCrosshairSync(a: { chart: IChartApi; series: ISeriesApi<'Line'> }, b: { chart: IChartApi; series: ISeriesApi<'Line'> }) {
  let active: IChartApi | null = null;
  const follow = (source: IChartApi, target: typeof a) => (param: MouseEventParams<Time>) => {
    if (param.sourceEvent) active = source;
    if (active !== source) return;
    const { point, time, logical } = param;
    const value =
      point == null || time == null || logical == null
        ? null
        : (target.series.dataByIndex(logical) as LineData | null)?.value;
    if (value == null || time == null) target.chart.clearCrosshairPosition();
    else target.chart.setCrosshairPosition(value, time, target.series);
  };
  const onA = follow(a.chart, b);
  const onB = follow(b.chart, a);
  a.chart.subscribeCrosshairMove(onA);
  b.chart.subscribeCrosshairMove(onB);
  return () => {
    a.chart.unsubscribeCrosshairMove(onA);
    b.chart.unsubscribeCrosshairMove(onB);
  };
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
 * 대시보드 김프 추이. 김프(위)와 환율(아래)을 두 패널로 나누고 logical range 로 시간축을 동기화한다
 * (design D11 — 이중 y축 금지, CR1).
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
    // 두 계열을 같은 행에서 함께 다시 만든다. 과거 구간을 앞에 붙여도 라이브러리가 오른쪽 여백(rightOffset)을
    // 유지해 보던 시각이 그대로이고, 두 패널 점 집합이 같아 logical 동기화도 어긋나지 않는다.
    const { premium, fx } = toPremiumSeries(rawDataRef.current);
    premiumSeriesRef.current?.setData(premium);
    fxSeriesRef.current?.setData(fx);

    // 초기·인터벌 전환 뒤 첫 데이터: 두 패널을 같은 [from, to] 로 맞춘다
    if (needsFitRef.current && premium.length > 0 && premiumChartRef.current && fxChartRef.current) {
      needsFitRef.current = false;
      setSharedTimeRange([premiumChartRef.current.timeScale(), fxChartRef.current.timeScale()], {
        from: premium[0].time,
        to: premium[premium.length - 1].time,
      });
    }
  }, []);

  const mergeData = useCallback(
    (newRaw: AggregationRow[], prepend: boolean) => {
      // 초기·폴링·과거 구간 모두 같은 합치기 → 두 계열 동시 재생성(시각 집합이 같아야 logical 동기화가 맞는다)
      rawDataRef.current = mergeAggregationRows(rawDataRef.current, newRaw, prepend ? 'prepend' : 'append');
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
        if (activeIntervalRef.current !== interval) return; // 전환 전 요청의 늦은 응답은 버린다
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

        if (activeIntervalRef.current !== interval) return; // 전환 전 요청의 늦은 응답은 버린다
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
      lineType: LineType.Simple, // 시세는 보간하지 않는다(곡선 보간은 없는 값을 그린다)
      priceFormat: { type: 'custom', minMove: 0.01, formatter: (v: number) => formatPercent(v) },
    });
    const fxSeries = fxChart.addSeries(LineSeries, {
      color: colors.fx,
      lineWidth: 2,
      lineType: LineType.Simple,
      priceFormat: { type: 'price', precision: 2, minMove: 0.01 },
    });

    premiumChartRef.current = premiumChart;
    fxChartRef.current = fxChart;
    premiumSeriesRef.current = premiumSeries;
    fxSeriesRef.current = fxSeries;

    const unsync = syncVisibleRange(
      logicalRangeScaleOf(premiumChart.timeScale()),
      logicalRangeScaleOf(fxChart.timeScale()),
    );
    const unbindPremiumTip = bindTooltip(premiumChart, premiumSeries, premiumTipRef.current, formatPercent);
    const unbindFxTip = bindTooltip(fxChart, fxSeries, fxTipRef.current, (v) => `${formatUsd(v)} KRW`);
    const unbindCrosshair = bindCrosshairSync(
      { chart: premiumChart, series: premiumSeries },
      { chart: fxChart, series: fxSeries },
    );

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
      unbindCrosshair();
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
