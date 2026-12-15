import type {
  IChartApiBase,
  IPrimitivePaneRenderer,
  IPrimitivePaneView,
  ISeriesApi,
  ISeriesPrimitive,
  PrimitivePaneViewZOrder,
  SeriesAttachedParameter,
  SeriesType,
  Time,
} from 'lightweight-charts';
import type { BoxSegment } from './boxSeries';

/** 구역 음영 불투명도 (design D16: 10~15%) */
export const ZONE_ALPHA = 0.12;

const HEX = /^#([0-9a-f]{3,4}|[0-9a-f]{6}|[0-9a-f]{8})$/i;
const RGB = /^rgba?\(\s*(\d{1,3})[\s,]+(\d{1,3})[\s,]+(\d{1,3})(?:\s*[,/]\s*[\d.]+%?)?\s*\)$/i;

/**
 * 토큰 색 문자열(`getComputedStyle` 값)을 `alpha` 불투명도의 rgba 로 바꾼다. 색 값은 코드에 두지 않고(D8)
 * 런타임에 읽은 토큰만 해석한다. hex(3·4·6·8자리)·rgb()·rgba() 만 알고, 그 밖은 null — 그리는 쪽이 globalAlpha 로 대신한다.
 */
export function withAlpha(color: string, alpha: number): string | null {
  const c = color.trim();
  let rgb: number[] | null = null;
  const hex = HEX.exec(c);
  if (hex) {
    const h = hex[1];
    const digits = h.length <= 4 ? [...h.slice(0, 3)].map((d) => d + d) : [h.slice(0, 2), h.slice(2, 4), h.slice(4, 6)];
    rgb = digits.map((d) => parseInt(d, 16));
  } else {
    const m = RGB.exec(c);
    if (m) rgb = [m[1], m[2], m[3]].map(Number);
  }
  if (rgb == null || rgb.some((v) => v > 255)) return null;
  return `rgba(${rgb.join(', ')}, ${alpha})`;
}

export interface ZoneRect {
  left: number;
  right: number;
  /** y(P30). 진입 구역은 여기서 패널 아래까지. null 이면 그리지 않는다 */
  entryTop: number | null;
  /** y(P80). 정리 구역은 패널 위에서 여기까지. null 이면 그리지 않는다 */
  exitBottom: number | null;
}

/**
 * 박스 날 구간을 음영 사각형(미디어 좌표)으로 바꾼다(design I5). `halfBar`(봉 반 칸)만큼 왼쪽으로 밀어 봉 경계에 맞춘다 —
 * 1일봉은 한 봉이 한 박스 날이라 봉 중심 기준이면 D일 봉 왼쪽 절반이 D-1일 음영 위에 놓인다(#199 리뷰). 폭 0 구간(창 끝이 그 날 00:00)은
 * `toInclusive` 라 봉 한 칸으로 그린다. 폭이 남지 않는 구간과
 * 시각 좌표가 없는 구간은 건너뛴다. 결손 날은 구간이 없어 그리지 않는다. `shown` 은 P30·P80 토글(#199 D2) — 끈 쪽은 null.
 */
export interface ZoneShown {
  entry: boolean;
  exit: boolean;
}

export function zoneRects(
  segments: BoxSegment[],
  timeToX: (time: number) => number | null,
  priceToY: (price: number) => number | null,
  shown: ZoneShown = { entry: true, exit: true },
  halfBar = 0,
): ZoneRect[] {
  const rects: ZoneRect[] = [];
  for (const { from, to, box, toInclusive } of segments) {
    const x1 = timeToX(from);
    const x2 = timeToX(to);
    if (x1 == null || x2 == null) continue;
    // 박스 날 첫 봉의 왼쪽 경계부터 다음 날 첫 봉의 왼쪽 경계까지. 창 끝 구간은 끝 봉의 오른쪽 경계까지
    const left = Math.min(x1, x2) - halfBar;
    const right = Math.max(x1, x2) + (toInclusive ? halfBar : -halfBar);
    if (right <= left) continue;
    rects.push({
      left,
      right,
      entryTop: shown.entry ? priceToY(box.entry.value) : null,
      exitBottom: shown.exit ? priceToY(box.exit.value) : null,
    });
  }
  return rects;
}

type DrawTarget = Parameters<IPrimitivePaneRenderer['draw']>[0];

interface ZoneColors {
  entry: string;
  exit: string;
}

class ZonesRenderer implements IPrimitivePaneRenderer {
  constructor(
    private readonly rects: ZoneRect[],
    private readonly colors: ZoneColors,
  ) {}

  draw(target: DrawTarget): void {
    if (this.rects.length === 0) return;
    target.useBitmapCoordinateSpace(({ context: ctx, bitmapSize, horizontalPixelRatio: hr, verticalPixelRatio: vr }) => {
      const entry = withAlpha(this.colors.entry, ZONE_ALPHA);
      const exit = withAlpha(this.colors.exit, ZONE_ALPHA);
      const fill = (rgba: string | null, raw: string, x: number, y: number, w: number, h: number) => {
        if (w <= 0 || h <= 0 || !raw) return;
        ctx.globalAlpha = rgba == null ? ZONE_ALPHA : 1;
        ctx.fillStyle = rgba ?? raw;
        ctx.fillRect(x, y, w, h);
      };
      ctx.save();
      try {
        for (const r of this.rects) {
          const x = Math.round(r.left * hr);
          const w = Math.round(r.right * hr) - x;
          if (r.entryTop != null) {
            const y = Math.max(0, Math.round(r.entryTop * vr));
            fill(entry, this.colors.entry, x, y, w, bitmapSize.height - y);
          }
          if (r.exitBottom != null) {
            const bottom = Math.min(bitmapSize.height, Math.round(r.exitBottom * vr));
            fill(exit, this.colors.exit, x, 0, w, bottom);
          }
        }
      } finally {
        ctx.restore();
      }
    });
  }
}

class ZonesPaneView implements IPrimitivePaneView {
  private rects: ZoneRect[] = [];

  constructor(private readonly source: BoxZonesPrimitive) {}

  update(chart: IChartApiBase<Time>, series: ISeriesApi<SeriesType, Time>): void {
    const timeScale = chart.timeScale();
    this.rects = zoneRects(
      this.source.segments,
      (time) => timeScale.timeToCoordinate(time as Time),
      (price) => series.priceToCoordinate(price),
      this.source.shown,
      timeScale.options().barSpacing / 2,
    );
  }

  zOrder(): PrimitivePaneViewZOrder {
    return 'bottom';
  }

  renderer(): IPrimitivePaneRenderer {
    return new ZonesRenderer(this.rects, this.source.colors);
  }
}

/**
 * 김프 계열에 붙이는 진입·정리 구역 음영(design I5·D16). 박스 날 구간마다 P30 아래를 `--entry`, P80 위를
 * `--exit` 색 12% 로 칠한다. 계열·박스선 뒤(zOrder bottom)에 그린다.
 */
export class BoxZonesPrimitive implements ISeriesPrimitive<Time> {
  segments: BoxSegment[] = [];
  colors: ZoneColors = { entry: '', exit: '' };
  shown: ZoneShown = { entry: true, exit: true };
  private attachedTo: SeriesAttachedParameter<Time> | null = null;
  private readonly views: readonly ZonesPaneView[] = [new ZonesPaneView(this)];

  attached(param: SeriesAttachedParameter<Time>): void {
    this.attachedTo = param;
  }

  detached(): void {
    this.attachedTo = null;
  }

  updateAllViews(): void {
    if (this.attachedTo == null) return;
    for (const view of this.views) view.update(this.attachedTo.chart, this.attachedTo.series);
  }

  paneViews(): readonly IPrimitivePaneView[] {
    return this.views;
  }

  setSegments(segments: BoxSegment[]): void {
    this.segments = segments;
    this.attachedTo?.requestUpdate();
  }

  /** 진입(P30)·정리(P80) 음영 표시 여부 — 토글 칩을 따른다 */
  setShown(entry: boolean, exit: boolean): void {
    this.shown = { entry, exit };
    this.attachedTo?.requestUpdate();
  }

  setColors(entry: string, exit: string): void {
    this.colors = { entry, exit };
    this.attachedTo?.requestUpdate();
  }
}
