import type { LiveStatus, StatusKind } from '@/lib/account/positionView';
import { cn } from '@/lib/utils';

export const STATUS_DOT_CLASS: Record<StatusKind, string> = {
  ok: 'bg-status-ok',
  warn: 'bg-status-warn',
  crit: 'bg-status-crit',
};

export const STATUS_TEXT_CLASS: Record<StatusKind, string> = {
  ok: 'text-status-ok',
  warn: 'text-status-warn',
  crit: 'text-status-crit',
};

/**
 * 상태 점(design D3). 실시간은 점만, 지연·갱신 실패는 점 + 문구 — 카드 텍스트를 늘리지 않으려고 정상일 때는 문구를 뺀다.
 * `withOkLabel` 이면 실시간도 문구를 보인다(거래통계 상태 줄).
 */
export function LiveStatusMark({ status, withOkLabel = false }: { status: LiveStatus | null; withOkLabel?: boolean }) {
  if (status == null || status.kind === 'failed') return null;
  const kind = status.kind;
  return (
    <span data-testid="live-status" className="inline-flex items-center gap-1.5">
      <span aria-hidden className={cn('inline-block size-1.5 rounded-full', STATUS_DOT_CLASS[kind])} />
      {(kind !== 'ok' || withOkLabel) && <span className={cn(kind !== 'ok' && STATUS_TEXT_CLASS[kind])}>{status.label}</span>}
      {kind === 'ok' && !withOkLabel && <span className="sr-only">{status.label}</span>}
    </span>
  );
}
