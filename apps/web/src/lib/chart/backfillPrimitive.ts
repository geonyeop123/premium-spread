import type {
  IChartApiBase,
  IPrimitivePaneRenderer,
  IPrimitivePaneView,
  ISeriesPrimitive,
  PrimitivePaneViewZOrder,
  SeriesAttachedParameter,
  Time,
} from 'lightweight-charts';
import { withAlpha } from './boxZonesPrimitive';
import type { BackfillRun } from './premiumCandles';

/** 백필 구간 배경 불투명도 — 진입·정리 음영(12%)보다 옅게 둔다 */
export const BACKFILL_ALPHA = 0.08;
export const BACKFILL_LABEL = '백필 구간';

export interface BackfillRect {
  left: number;
  right: number;
}

/**
 * 백필 구간을 배경 사각형(미디어 좌표)으로 바꾼다(#199 D6). 첫 봉 왼쪽 반 칸부터 끝 봉 오른쪽 반 칸까지 덮어 봉이 배경 안에 들어간다.
 * 시각 좌표가 없는 구간(화면 밖 데이터가 아닌, 시간축에 없는 시각)은 건너뛴다.
 */
export function backfillRects(
  runs: BackfillRun[],
  timeToX: (time: number) => number | null,
  halfBar: number,
): BackfillRect[] {
  const rects: BackfillRect[] = [];
  for (const { from, to } of runs) {
    const x1 = timeToX(from);
    const x2 = timeToX(to);
    if (x1 == null || x2 == null) continue;
    rects.push({ left: Math.min(x1, x2) - halfBar, right: Math.max(x1, x2) + halfBar });
  }
  return rects;
}

interface BackfillStyle {
  /** 배경 색 토큰 값(`--chart-crosshair`) */
  fill: string;
  /** 라벨 글자 색(`--chart-axis`) */
  text: string;
  fontFamily: string;
}

type DrawTarget = Parameters<IPrimitivePaneRenderer['draw']>[0];

/** 라벨 글자 크기(px, 미디어 좌표) — 축 글자(11px)와 같다 */
const LABEL_FONT_PX = 11;
const LABEL_PAD_PX = 4;

class BackfillRenderer implements IPrimitivePaneRenderer {
  constructor(
    private readonly rects: BackfillRect[],
    private readonly style: BackfillStyle,
  ) {}

  draw(target: DrawTarget): void {
    if (this.rects.length === 0) return;
    target.useMediaCoordinateSpace(({ context: ctx, mediaSize }) => {
      const fill = withAlpha(this.style.fill, BACKFILL_ALPHA);
      ctx.save();
      try {
        ctx.font = `${LABEL_FONT_PX}px ${this.style.fontFamily}`;
        const labelWidth = ctx.measureText(BACKFILL_LABEL).width + LABEL_PAD_PX * 2;
        for (const r of this.rects) {
          const left = Math.max(0, r.left);
          const right = Math.min(mediaSize.width, r.right);
          if (right <= left) continue;
          ctx.globalAlpha = fill == null ? BACKFILL_ALPHA : 1;
          ctx.fillStyle = fill ?? this.style.fill;
          ctx.fillRect(left, 0, right - left, mediaSize.height);
          // 라벨은 구간이 라벨보다 넓을 때만(좁은 구간에 겹쳐 쓰지 않는다). 툴팁이 봉마다 "백필" 을 따로 알린다
          if (right - left >= labelWidth) {
            ctx.globalAlpha = 1;
            ctx.fillStyle = this.style.text;
            ctx.textBaseline = 'top';
            ctx.fillText(BACKFILL_LABEL, left + LABEL_PAD_PX, LABEL_PAD_PX);
          }
        }
      } finally {
        ctx.restore();
      }
    });
  }
}

class BackfillPaneView implements IPrimitivePaneView {
  private rects: BackfillRect[] = [];

  constructor(private readonly source: BackfillPrimitive) {}

  update(chart: IChartApiBase<Time>): void {
    if (!this.source.visible) {
      this.rects = [];
      return;
    }
    const timeScale = chart.timeScale();
    const halfBar = timeScale.options().barSpacing / 2;
    this.rects = backfillRects(this.source.runs, (time) => timeScale.timeToCoordinate(time as Time), halfBar);
  }

  zOrder(): PrimitivePaneViewZOrder {
    return 'bottom';
  }

  renderer(): IPrimitivePaneRenderer {
    return new BackfillRenderer(this.rects, this.source.style);
  }
}

/**
 * 백필 구간 표시(#199 D6): 패널 전체 높이의 옅은 배경과 왼쪽 위 "백필 구간" 라벨. 김프 계열에 붙이고 계열·박스선 뒤(zOrder bottom)에 그린다.
 * 봉/선 어느 쪽이든 그린다 — 데이터 출처 표시라 그리는 방식과 무관하다. 김프 토글을 끄면 `setVisible(false)`.
 */
export class BackfillPrimitive implements ISeriesPrimitive<Time> {
  runs: BackfillRun[] = [];
  style: BackfillStyle = { fill: '', text: '', fontFamily: 'ui-monospace, monospace' };
  visible = true;
  private attachedTo: SeriesAttachedParameter<Time> | null = null;
  private readonly views: readonly BackfillPaneView[] = [new BackfillPaneView(this)];

  attached(param: SeriesAttachedParameter<Time>): void {
    this.attachedTo = param;
  }

  detached(): void {
    this.attachedTo = null;
  }

  updateAllViews(): void {
    if (this.attachedTo == null) return;
    for (const view of this.views) view.update(this.attachedTo.chart);
  }

  paneViews(): readonly IPrimitivePaneView[] {
    return this.views;
  }

  setRuns(runs: BackfillRun[]): void {
    this.runs = runs;
    this.attachedTo?.requestUpdate();
  }

  setStyle(style: BackfillStyle): void {
    this.style = style;
    this.attachedTo?.requestUpdate();
  }

  setVisible(visible: boolean): void {
    this.visible = visible;
    this.attachedTo?.requestUpdate();
  }
}
