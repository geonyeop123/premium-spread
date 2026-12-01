import { describe, it, expect } from 'vitest';
import { setSharedTimeRange, syncTimeRange, type TimeRange, type TimeScaleLike } from './syncTimeRange';

type Handler = (range: TimeRange | null) => void;

/**
 * lightweight-charts timeScale 흉내. setVisibleRange 를 받으면 자기 구독자에게 알린다.
 * mode 'sync' 는 호출 안에서 바로, 'async' 는 flush() 때 알린다(라이브러리가 다음 프레임에 알리는 경우).
 */
class FakeTimeScale implements TimeScaleLike {
  handlers = new Set<Handler>();
  setCalls: TimeRange[] = [];
  private pending: TimeRange[] = [];

  constructor(private readonly mode: 'sync' | 'async' = 'sync') {}

  subscribeVisibleTimeRangeChange(h: Handler) {
    this.handlers.add(h);
  }

  unsubscribeVisibleTimeRangeChange(h: Handler) {
    this.handlers.delete(h);
  }

  setVisibleRange(range: TimeRange) {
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
  emit(range: TimeRange | null) {
    this.handlers.forEach((h) => h(range));
  }
}

const t = (n: number) => 1_700_000_000 + n * 60;

describe('syncTimeRange', () => {
  it.each(['sync', 'async'] as const)(
    '한쪽 변경은 반대쪽을 정확히 한 번 같은 범위로 바꾸고 되돌아오지 않는다 (%s 알림)',
    (mode) => {
      const a = new FakeTimeScale(mode);
      const b = new FakeTimeScale(mode);
      syncTimeRange(a, b);

      a.emit({ from: t(1), to: t(5) });
      b.flush();
      a.flush();

      expect(b.setCalls).toEqual([{ from: t(1), to: t(5) }]);
      expect(a.setCalls).toEqual([]);
    },
  );

  it('반대 방향도 같다', () => {
    const a = new FakeTimeScale();
    const b = new FakeTimeScale();
    syncTimeRange(a, b);

    b.emit({ from: t(2), to: t(4) });

    expect(a.setCalls).toEqual([{ from: t(2), to: t(4) }]);
    expect(b.setCalls).toEqual([]);
  });

  it('비동기 echo 뒤 사용자가 같은 범위를 다시 알려도 다음 변경은 전달된다', () => {
    const a = new FakeTimeScale('async');
    const b = new FakeTimeScale('async');
    syncTimeRange(a, b);

    a.emit({ from: t(1), to: t(5) });
    b.flush();
    b.emit({ from: t(0), to: t(3) });

    expect(a.setCalls).toEqual([{ from: t(0), to: t(3) }]);
  });

  it('동기 echo 를 삼킨 뒤 같은 범위를 사용자가 다시 알리면 전달된다', () => {
    const a = new FakeTimeScale();
    const b = new FakeTimeScale();
    syncTimeRange(a, b);

    a.emit({ from: t(1), to: t(5) });
    b.emit({ from: t(1), to: t(5) });

    expect(a.setCalls).toEqual([{ from: t(1), to: t(5) }]);
  });

  it('null 범위는 넘기지 않는다', () => {
    const a = new FakeTimeScale();
    const b = new FakeTimeScale();
    syncTimeRange(a, b);

    a.emit(null);

    expect(b.setCalls).toEqual([]);
  });

  it('해제 뒤에는 넘기지 않는다', () => {
    const a = new FakeTimeScale();
    const b = new FakeTimeScale();
    const unsubscribe = syncTimeRange(a, b);

    unsubscribe();
    a.emit({ from: t(1), to: t(5) });

    expect(b.setCalls).toEqual([]);
    expect(a.handlers.size).toBe(0);
    expect(b.handlers.size).toBe(0);
  });

  it('환율이 t1 에 결손이어도 받은 시각 범위를 그대로 넘긴다', () => {
    // 김프 패널은 t1~t5 점, 환율 패널은 t1 이 결손(whitespace) — 동기화는 시각 범위만 다룬다
    const premium = new FakeTimeScale();
    const fx = new FakeTimeScale();
    syncTimeRange(premium, fx);

    premium.emit({ from: t(1), to: t(5) });

    expect(fx.setCalls).toEqual([{ from: t(1), to: t(5) }]);
  });
});

describe('setSharedTimeRange', () => {
  it('모든 패널을 같은 범위로 맞춘다', () => {
    const a = new FakeTimeScale();
    const b = new FakeTimeScale();

    setSharedTimeRange([a, b], { from: t(0), to: t(9) });

    expect(a.setCalls).toEqual([{ from: t(0), to: t(9) }]);
    expect(b.setCalls).toEqual([{ from: t(0), to: t(9) }]);
  });
});
