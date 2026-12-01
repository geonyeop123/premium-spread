import { describe, it, expect, vi } from 'vitest';
import {
  logicalRangeScaleOf,
  setSharedTimeRange,
  syncVisibleRange,
  type RangeScaleLike,
  type VisibleRange,
} from './syncVisibleRange';

type Handler = (range: VisibleRange | null) => void;

/**
 * lightweight-charts timeScale 의 logical range 흉내. setRange 를 받으면 자기 구독자에게 알린다.
 * mode 'sync' 는 호출 안에서 바로, 'async' 는 flush() 때 알린다(라이브러리가 다음 프레임에 알리는 경우).
 */
class FakeRangeScale implements RangeScaleLike {
  handlers = new Set<Handler>();
  setCalls: VisibleRange[] = [];
  private pending: VisibleRange[] = [];

  constructor(private readonly mode: 'sync' | 'async' = 'sync') {}

  subscribeRangeChange(h: Handler) {
    this.handlers.add(h);
  }

  unsubscribeRangeChange(h: Handler) {
    this.handlers.delete(h);
  }

  setRange(range: VisibleRange) {
    this.setCalls.push(range);
    if (this.mode === 'sync') this.emit(range);
    else this.pending.push(range);
  }

  flush() {
    const queued = this.pending;
    this.pending = [];
    queued.forEach((r) => this.emit(r));
  }

  /** 사용자가 끌거나 확대한 것처럼 알린다. */
  emit(range: VisibleRange | null) {
    this.handlers.forEach((h) => h(range));
  }
}

describe('syncVisibleRange', () => {
  it.each(['sync', 'async'] as const)(
    '한쪽 변경은 반대쪽을 정확히 한 번 같은 범위로 바꾸고 되돌아오지 않는다 (%s 알림)',
    (mode) => {
      const a = new FakeRangeScale(mode);
      const b = new FakeRangeScale(mode);
      syncVisibleRange(a, b);

      a.emit({ from: 0, to: 120 });
      b.flush();
      a.flush();

      expect(b.setCalls).toEqual([{ from: 0, to: 120 }]);
      expect(a.setCalls).toEqual([]);
    },
  );

  it('반대 방향도 같다', () => {
    const a = new FakeRangeScale();
    const b = new FakeRangeScale();
    syncVisibleRange(a, b);

    b.emit({ from: 40.5, to: 128.25 });

    expect(a.setCalls).toEqual([{ from: 40.5, to: 128.25 }]);
    expect(b.setCalls).toEqual([]);
  });

  it('비동기 echo 뒤 사용자가 다른 범위를 알리면 전달된다', () => {
    const a = new FakeRangeScale('async');
    const b = new FakeRangeScale('async');
    syncVisibleRange(a, b);

    a.emit({ from: 0, to: 120 });
    b.flush();
    b.emit({ from: 10, to: 90 });

    expect(a.setCalls).toEqual([{ from: 10, to: 90 }]);
  });

  it('동기 echo 를 삼킨 뒤 같은 범위를 사용자가 다시 알리면 전달된다', () => {
    const a = new FakeRangeScale();
    const b = new FakeRangeScale();
    syncVisibleRange(a, b);

    a.emit({ from: 0, to: 120 });
    b.emit({ from: 0, to: 120 });

    expect(a.setCalls).toEqual([{ from: 0, to: 120 }]);
  });

  it('null 범위는 넘기지 않는다', () => {
    const a = new FakeRangeScale();
    const b = new FakeRangeScale();
    syncVisibleRange(a, b);

    a.emit(null);

    expect(b.setCalls).toEqual([]);
  });

  it('해제 뒤에는 넘기지 않는다', () => {
    const a = new FakeRangeScale();
    const b = new FakeRangeScale();
    const unsubscribe = syncVisibleRange(a, b);

    unsubscribe();
    a.emit({ from: 0, to: 120 });

    expect(b.setCalls).toEqual([]);
    expect(a.handlers.size).toBe(0);
    expect(b.handlers.size).toBe(0);
  });

  it('마지막 봉 오른쪽 빈 공간·소수 위치까지 같은 논리 범위로 넘긴다(환율 결손 시각도 whitespace 점이라 인덱스가 같다)', () => {
    // 시각 범위로는 표현할 수 없는 범위 — 실측 93px 어긋남의 원인(design CR1)
    const premium = new FakeRangeScale();
    const fx = new FakeRangeScale();
    syncVisibleRange(premium, fx);

    premium.emit({ from: 157.51, to: 247.42 });

    expect(fx.setCalls).toEqual([{ from: 157.51, to: 247.42 }]);
  });
});

describe('logicalRangeScaleOf', () => {
  it('timeScale 의 logical 구독·해제·설정으로 위임한다', () => {
    const timeScale = {
      subscribeVisibleLogicalRangeChange: vi.fn(),
      unsubscribeVisibleLogicalRangeChange: vi.fn(),
      setVisibleLogicalRange: vi.fn(),
    };
    const scale = logicalRangeScaleOf(timeScale);
    const handler = () => {};

    scale.subscribeRangeChange(handler);
    scale.unsubscribeRangeChange(handler);
    scale.setRange({ from: 1, to: 2 });

    expect(timeScale.subscribeVisibleLogicalRangeChange).toHaveBeenCalledWith(handler);
    expect(timeScale.unsubscribeVisibleLogicalRangeChange).toHaveBeenCalledWith(handler);
    expect(timeScale.setVisibleLogicalRange).toHaveBeenCalledWith({ from: 1, to: 2 });
  });
});

describe('setSharedTimeRange', () => {
  it('모든 패널을 같은 시각 범위로 맞춘다', () => {
    const a = { setVisibleRange: vi.fn() };
    const b = { setVisibleRange: vi.fn() };

    setSharedTimeRange([a, b], { from: 100, to: 900 });

    expect(a.setVisibleRange).toHaveBeenCalledWith({ from: 100, to: 900 });
    expect(b.setVisibleRange).toHaveBeenCalledWith({ from: 100, to: 900 });
  });
});
