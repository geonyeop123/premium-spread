import type { LogicalRangeChangeEventHandler } from 'lightweight-charts';
import type { VisibleRange } from './syncVisibleRange';

/**
 * 과거 구간을 앞에 붙인 뒤 보던 자리 유지(#181 H9).
 *
 * logical 인덱스 0 은 첫 점이라 앞에 N 점이 생기면 같은 시각의 인덱스가 N 만큼 커진다. 라이브러리의 오른쪽 여백 유지에
 * 기대지 않고 다시 그리기 전 범위에 N 을 더해 두 패널에 직접 넣는다. 두 패널 시각 합집합이 같으므로(#174 I3
 * `timeAnchor`) 같은 N 이 두 패널 모두에 맞다.
 */

/** `nextTimes` 중 이전 첫 시각보다 이른 점 수. 두 배열 모두 오름차순·중복 없음. */
export function prependedCount(prevTimes: number[], nextTimes: number[]): number {
  if (prevTimes.length === 0) return 0;
  const first = prevTimes[0];
  let count = 0;
  while (count < nextTimes.length && nextTimes[count] < first) count += 1;
  return count;
}

/** 모든 패널을 `{from + n, to + n}` 으로 둔다. `n` 이 0 이거나 이전 범위가 없으면 건드리지 않는다. */
export function keepViewAfterPrepend(
  scales: Array<{ setVisibleLogicalRange(range: VisibleRange): void }>,
  before: VisibleRange | null,
  n: number,
): void {
  if (before == null || n <= 0) return;
  const range = { from: before.from + n, to: before.to + n };
  scales.forEach((scale) => scale.setVisibleLogicalRange(range));
}

export interface HistoryTriggerScale {
  getVisibleLogicalRange(): VisibleRange | null;
  subscribeVisibleLogicalRangeChange(handler: LogicalRangeChangeEventHandler): void;
  unsubscribeVisibleLogicalRangeChange(handler: LogicalRangeChangeEventHandler): void;
}

/** 대시보드 차트와 같은 기준(H8): 왼쪽 끝에서 이 인덱스 안쪽이면 과거를 더 받는다. */
export const HISTORY_TRIGGER = { threshold: 10, debounceMs: 300 } as const;

/**
 * 왼쪽 끝 트리거(H8). visible logical range `from < threshold` 알림이 오면 `debounceMs` 뒤 `onTrigger` 를 한 번 부른다.
 * 그 사이 `from ≥ threshold` 알림이 오면 취소하고, 발화 때 현재 범위를 다시 확인한다 — 앞에 붙인 뒤 다시 그리기가
 * 옛 범위를 한 번 더 알려도 위치 유지로 밀린 범위에서는 트리거가 이어지지 않는다(연쇄 방지). 반환 함수가 구독과
 * 대기 중인 타이머를 정리한다.
 */
export function bindHistoryTrigger(
  scale: HistoryTriggerScale,
  onTrigger: () => void,
  { threshold, debounceMs }: { threshold: number; debounceMs: number } = HISTORY_TRIGGER,
): () => void {
  let timer: ReturnType<typeof setTimeout> | null = null;
  const cancel = () => {
    if (timer != null) clearTimeout(timer);
    timer = null;
  };
  const nearLeftEdge = (range: VisibleRange | null) => range != null && range.from < threshold;

  const handler: LogicalRangeChangeEventHandler = (range) => {
    cancel();
    if (!nearLeftEdge(range)) return;
    timer = setTimeout(() => {
      timer = null;
      if (nearLeftEdge(scale.getVisibleLogicalRange())) onTrigger();
    }, debounceMs);
  };

  scale.subscribeVisibleLogicalRangeChange(handler);
  return () => {
    cancel();
    scale.unsubscribeVisibleLogicalRangeChange(handler);
  };
}
