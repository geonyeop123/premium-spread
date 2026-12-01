import Link from 'next/link';
import type { ReactNode } from 'react';
import { cn } from '@/lib/utils';
import { TONE_TEXT_CLASS, type Tone } from '@/lib/format';

export type StatusKind = 'ok' | 'warn' | 'crit';

const STATUS_DOT_CLASS: Record<StatusKind, string> = {
  ok: 'bg-status-ok',
  warn: 'bg-status-warn',
  crit: 'bg-status-crit',
};

export interface StatTileProps {
  label: string;
  value: ReactNode;
  sub?: ReactNode;
  /** 값 글자 색. up=상승(빨강) down=하락(파랑) neutral=기본 글자색 */
  tone?: Tone;
  /** 상태 점. 색만으로 뜻을 전하지 않도록 문구를 함께 보인다 */
  status?: { kind: StatusKind; label: string };
  href?: string;
  className?: string;
}

/** 지표 타일 (design D10): 라벨 · 값 · 보조값 · 상태 점. */
export function StatTile({ label, value, sub, tone = 'neutral', status, href, className }: StatTileProps) {
  const body = (
    <>
      <div className="flex items-center justify-between gap-2">
        <span className="text-xs text-muted-foreground">{label}</span>
        {status && (
          <span className="flex items-center gap-1.5 text-xs text-muted-foreground">
            <span
              data-testid="stat-tile-status-dot"
              aria-hidden
              className={cn('inline-block size-1.5 rounded-full', STATUS_DOT_CLASS[status.kind])}
            />
            {status.label}
          </span>
        )}
      </div>
      <div className={cn('mt-1 font-mono text-xl font-semibold tabular-nums', TONE_TEXT_CLASS[tone])}>
        {value}
      </div>
      {sub != null && <div className="mt-0.5 font-mono text-xs text-muted-foreground tabular-nums">{sub}</div>}
    </>
  );

  const frame = cn('block rounded-md border bg-card px-3 py-2.5', className);

  if (href) {
    return (
      <Link href={href} className={cn(frame, 'transition-colors hover:bg-accent')}>
        {body}
      </Link>
    );
  }
  return <div className={frame}>{body}</div>;
}
