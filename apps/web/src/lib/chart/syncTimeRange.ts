/**
 * 위아래 두 차트 패널의 시간축 동기화 (design D11·I11).
 *
 * - 동기화 대상은 visible **time** range 다. logical range 는 점 개수 기준이라 패널마다 점 수가 다르면 어긋난다.
 * - 재진입 가드 두 겹:
 *   1) 반대쪽 setVisibleRange 를 부르는 동안 들어오는 알림은 무시한다(동기 알림).
 *   2) 라이브러리가 알림을 다음 프레임으로 늦춰 보내는 경우를 대비해, 방금 그쪽에 넣은 범위와 같은 알림은 한 번 삼킨다.
 */

export interface TimeRange {
  from: number;
  to: number;
}

type Handler = (range: TimeRange | null) => void;

/** lightweight-charts `ITimeScaleApi` 중 동기화에 쓰는 부분. 단위 테스트는 가짜 객체로 대신한다. */
export interface TimeScaleLike {
  subscribeVisibleTimeRangeChange(handler: Handler): void;
  unsubscribeVisibleTimeRangeChange(handler: Handler): void;
  setVisibleRange(range: TimeRange): void;
}

const sameRange = (x: TimeRange | null, y: TimeRange | null) =>
  x != null && y != null && x.from === y.from && x.to === y.to;

export function syncTimeRange(a: TimeScaleLike, b: TimeScaleLike): () => void {
  let applying = false;
  const echo = new Map<TimeScaleLike, TimeRange>();

  const forward = (source: TimeScaleLike, target: TimeScaleLike): Handler => (range) => {
    if (range == null) return;
    const expected = echo.get(source);
    if (expected) {
      echo.delete(source);
      if (sameRange(expected, range)) return;
    }
    if (applying) return;
    applying = true;
    try {
      echo.set(target, range);
      target.setVisibleRange(range);
    } finally {
      applying = false;
    }
  };

  const onA = forward(a, b);
  const onB = forward(b, a);
  a.subscribeVisibleTimeRangeChange(onA);
  b.subscribeVisibleTimeRangeChange(onB);

  return () => {
    a.unsubscribeVisibleTimeRangeChange(onA);
    b.unsubscribeVisibleTimeRangeChange(onB);
  };
}

/** 초기·인터벌 전환 때 모든 패널을 같은 `[from, to]` 로 맞춘다. */
export function setSharedTimeRange(scales: TimeScaleLike[], range: TimeRange): void {
  scales.forEach((scale) => scale.setVisibleRange(range));
}
