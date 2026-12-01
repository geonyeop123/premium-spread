import type { IRange, ITimeScaleApi, LogicalRangeChangeEventHandler, Time } from 'lightweight-charts';

/**
 * 위아래 두 차트 패널의 시간축 동기화 (design D11·I11, CR1 개정).
 *
 * - 동기화 대상은 visible **logical** range 다. 두 패널은 환율 결손 시각을 whitespace 점으로 채워
 *   점 집합·순서가 같으므로(toPremiumSeries·mergeAggregationRows) 같은 논리 인덱스가 같은 시각이다.
 *   visible time range 는 마지막 봉 오른쪽 빈 공간과 봉 사이 소수 위치를 표현하지 못해 실측 93px 어긋났다.
 * - 재진입 가드 두 겹:
 *   1) 반대쪽 setRange 를 부르는 동안 들어오는 알림은 무시한다 — 설정 즉시 알리는 스케일 대비.
 *   2) 방금 그쪽에 넣은 범위와 같은 알림은 한 번 삼킨다 — lightweight-charts 5.3 은 setVisibleLogicalRange 를
 *      다음 프레임에 적용하고 그때 알리므로 실제로 되돌림을 막는 것은 이쪽이다.
 */

export interface VisibleRange {
  from: number;
  to: number;
}

type Handler = (range: VisibleRange | null) => void;

/** 범위 구독·해제·설정 세 가지만 가진 스케일. 단위 테스트는 가짜 객체로 대신한다. */
export interface RangeScaleLike {
  subscribeRangeChange(handler: Handler): void;
  unsubscribeRangeChange(handler: Handler): void;
  setRange(range: VisibleRange): void;
}

const sameRange = (x: VisibleRange, y: VisibleRange) => x.from === y.from && x.to === y.to;

export function syncVisibleRange(a: RangeScaleLike, b: RangeScaleLike): () => void {
  let applying = false;
  const echo = new Map<RangeScaleLike, VisibleRange>();

  const forward = (source: RangeScaleLike, target: RangeScaleLike): Handler => (range) => {
    if (range == null) return;
    const expected = echo.get(source);
    if (expected) {
      echo.delete(source);
      if (sameRange(expected, range)) return;
    }
    if (applying) return;
    applying = true;
    try {
      const copy = { from: range.from, to: range.to };
      echo.set(target, copy);
      target.setRange(copy);
    } finally {
      applying = false;
    }
  };

  const onA = forward(a, b);
  const onB = forward(b, a);
  a.subscribeRangeChange(onA);
  b.subscribeRangeChange(onB);

  return () => {
    a.unsubscribeRangeChange(onA);
    b.unsubscribeRangeChange(onB);
  };
}

type LogicalTimeScale = Pick<
  ITimeScaleApi<Time>,
  'subscribeVisibleLogicalRangeChange' | 'unsubscribeVisibleLogicalRangeChange' | 'setVisibleLogicalRange'
>;

/** lightweight-charts timeScale 의 logical range 를 동기화용 스케일로 본다. 핸들러를 그대로 넘겨 해제가 맞물린다. */
export function logicalRangeScaleOf(timeScale: LogicalTimeScale): RangeScaleLike {
  return {
    subscribeRangeChange: (h) => timeScale.subscribeVisibleLogicalRangeChange(h as LogicalRangeChangeEventHandler),
    unsubscribeRangeChange: (h) => timeScale.unsubscribeVisibleLogicalRangeChange(h as LogicalRangeChangeEventHandler),
    setRange: (range) => timeScale.setVisibleLogicalRange(range),
  };
}

/** 초기·인터벌 전환 때 모든 패널을 같은 시각 `[from, to]` 로 맞춘다(점 집합이 같아 논리 범위도 같아진다). */
export function setSharedTimeRange(
  timeScales: Array<{ setVisibleRange(range: IRange<Time>): void }>,
  range: VisibleRange,
): void {
  timeScales.forEach((scale) => scale.setVisibleRange(range as IRange<Time>));
}
