import type { IChartApi, ISeriesApi, LineData, MouseEventParams, Time } from 'lightweight-charts';
import { formatChartTime } from '@/lib/chart/time';

/**
 * 차트 공용 부품 — 박스 차트(`BoxChart`)·손익 곡선(`PnlCurveChart`)·순손익 추이(`NetPnlChart`)가 쓴다 (design #174 I9).
 * 대시보드 차트에서 옮겨 왔고 동작은 바꾸지 않았다.
 */

/**
 * 크로스헤어 위치에 시각(KST)·값 툴팁을 띄운다. 매 이동마다 리렌더하지 않도록 DOM 을 직접 고친다.
 * `extraRows` 를 주면 그 시각의 추가 줄(예: 박스 P30·P50·P80)을 `ChartTooltip extraRows` 의 세 번째 칸에 쓴다.
 */
export function bindTooltip(
  chart: IChartApi,
  series: ISeriesApi<'Line'>,
  tooltip: HTMLDivElement,
  formatValue: (v: number) => string,
  extraRows?: (time: number) => string[],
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
    const [timeEl, valueEl, extraEl] = tooltip.children as unknown as HTMLElement[];
    timeEl.textContent = typeof param.time === 'number' ? formatChartTime(param.time) : String(param.time);
    valueEl.textContent = formatValue(data.value);
    if (extraRows && extraEl && typeof param.time === 'number') {
      extraEl.replaceChildren(
        ...extraRows(param.time).map((text) => {
          const row = document.createElement('div');
          row.textContent = text;
          return row;
        }),
      );
    }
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
 * - 두 패널은 시간축 점 집합·순서가 같아(whitespace·시각 앵커) 같은 논리 인덱스로 값을 찾는다. 그 인덱스에
 *   반대 계열 값이 없으면(환율 결손 시각, 박스선에만 있는 시각) 반대쪽을 지운다.
 * - setCrosshairPosition·clearCrosshairPosition 은 이벤트를 내지 않아 핑퐁이 없다.
 * - 마지막으로 사용자 마우스가 올라간 패널(active)의 알림만 넘긴다. 마우스가 떠날 때(point 없음)도 그 패널이
 *   알리므로 반대쪽이 지워진다. 반대 패널의 폴링 갱신 알림이 마우스가 있는 패널을 지우지 않게 한다.
 */
export function bindCrosshairSync(
  a: { chart: IChartApi; series: ISeriesApi<'Line'> },
  b: { chart: IChartApi; series: ISeriesApi<'Line'> },
) {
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

/** `bindTooltip` 이 채우는 툴팁 상자. 자식 순서(시각·값·추가 줄)가 `bindTooltip` 과 맞물린다. */
export function ChartTooltip({
  tooltipRef,
  extraRows = false,
}: {
  tooltipRef: React.RefObject<HTMLDivElement | null>;
  extraRows?: boolean;
}) {
  return (
    <div
      ref={tooltipRef}
      className="pointer-events-none absolute top-0 left-0 z-10 hidden rounded-sm border bg-popover px-2 py-1 font-mono text-xs tabular-nums shadow-sm"
    >
      <div className="text-muted-foreground" />
      <div className="font-semibold text-popover-foreground" />
      {extraRows && <div className="mt-0.5 border-t pt-0.5 text-popover-foreground" />}
    </div>
  );
}

export function PanelLabel({ swatchClass, name, unit }: { swatchClass: string; name: string; unit: string }) {
  return (
    <div className="flex items-center gap-1.5 px-1 pb-1 text-xs">
      <span aria-hidden className={`inline-block h-0.5 w-3 rounded-full ${swatchClass}`} />
      <span className="font-medium text-foreground">{name}</span>
      <span className="text-muted-foreground">({unit})</span>
    </div>
  );
}
