import { loadBoxChart, loadBoxHistory, type BoxChartData, type BoxChartDeps, type BoxInterval } from './boxChartData';

/**
 * 박스 차트 한 화면의 데이터 세션(#181 H7). 스냅숏·봉 간격 세대·과거 조회 진행 중 표시를 들고, 폴링과 과거 조회를
 * **한 줄로 직렬화**한다 — 각 작업은 앞 작업이 끝난 뒤의 최신 스냅숏으로 시작한다. 직렬화하지 않으면 과거를 붙이기
 * 전 스냅숏으로 계산한 폴링 결과가 붙인 과거를 덮는다.
 *
 * - `loadHistory()`: 진행 중·끝(`historyEnd`)·데이터 없음이면 fetch 없이 `null`. 세대가 바뀐 뒤 끝난 결과도 `null`
 * - `switchInterval()`: 세대를 올리고 스냅숏을 비운다 — 새 간격은 과거 상태를 처음부터 시작한다
 * - `poll()`: 결과를 그대로 돌려준다. 세대가 바뀐 뒤 끝난 결과는 스냅숏에 쓰지 않고, 세대가 바뀐 뒤 차례가 온 폴링은
 *   fetch 없이 거부한다(usePolling 이 key 로 버린다). 간격을 바꾸면 줄을 새로 시작한다
 */
export class BoxChartSession {
  private queue: Promise<unknown> = Promise.resolve();
  private generation = 0;
  private current: BoxChartData | null = null;
  private loadingHistory = false;

  constructor(
    private readonly deps: BoxChartDeps,
    private readonly clock: () => Date,
    private interval: BoxInterval,
  ) {}

  get snapshot(): BoxChartData | null {
    return this.current;
  }

  get historyLoading(): boolean {
    return this.loadingHistory;
  }

  switchInterval(interval: BoxInterval): void {
    // 이전 간격의 작업은 결과를 버리므로 순서를 지킬 필요가 없다 — 새 간격 첫 폴링이 기다리지 않게 줄을 끊는다
    this.queue = Promise.resolve();
    this.generation += 1;
    this.interval = interval;
    this.current = null;
    this.loadingHistory = false;
  }

  poll(): Promise<BoxChartData> {
    const generation = this.generation;
    const interval = this.interval;
    return this.enqueue(async () => {
      // 이전 간격의 대기 폴링은 fetch 하지 않는다(usePolling 이 key 로 이미 버렸다)
      if (generation !== this.generation) throw new Error('stale interval');
      const next = await loadBoxChart(interval, this.clock(), this.current, this.deps);
      if (generation === this.generation) this.current = next;
      return next;
    });
  }

  loadHistory(): Promise<BoxChartData | null> {
    const snapshot = this.current;
    if (this.loadingHistory || snapshot == null || snapshot.rows.length === 0 || snapshot.historyEnd) {
      return Promise.resolve(null);
    }
    const generation = this.generation;
    const interval = this.interval;
    this.loadingHistory = true;
    return this.enqueue(async () => {
      try {
        if (generation !== this.generation || this.current == null) return null;
        const next = await loadBoxHistory(interval, this.clock(), this.current, this.deps);
        if (generation !== this.generation) return null;
        this.current = next;
        return next;
      } finally {
        if (generation === this.generation) this.loadingHistory = false;
      }
    });
  }

  /** 앞 작업이 끝난 뒤 실행한다. 앞 작업의 실패는 뒤 작업을 막지 않는다. */
  private enqueue<T>(task: () => Promise<T>): Promise<T> {
    const run = this.queue.then(task);
    this.queue = run.catch(() => undefined);
    return run;
  }
}
