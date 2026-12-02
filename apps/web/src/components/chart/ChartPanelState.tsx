export interface ChartPanelStateProps {
  status: 'loading' | 'error' | 'empty';
  /** 차트 패널과 같은 높이(px) — 상태가 바뀌어도 레이아웃이 흔들리지 않게 한다 */
  height: number;
}

/** 차트 패널의 로딩 스켈레톤·오류 문구·빈 데이터 문구(design I14·D20). */
export function ChartPanelState({ status, height }: ChartPanelStateProps) {
  if (status === 'loading') {
    return (
      <div
        data-testid="chart-panel-skeleton"
        aria-busy="true"
        aria-label="차트 불러오는 중"
        className="w-full animate-pulse rounded-md bg-muted"
        style={{ height }}
      />
    );
  }
  return (
    <div
      data-testid={`chart-panel-${status}`}
      role="status"
      className="flex w-full items-center justify-center rounded-md border bg-card text-sm text-muted-foreground"
      style={{ height }}
    >
      {status === 'empty' ? '데이터 없음' : '불러올 수 없음 — 다음 갱신 때 다시 시도합니다'}
    </div>
  );
}
