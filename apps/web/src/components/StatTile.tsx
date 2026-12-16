import type { ReactNode } from 'react';
import { cn } from '@/lib/utils';
import { TONE_TEXT_CLASS, type Tone } from '@/lib/format';

export interface StatTileProps {
  label: string;
  value: ReactNode;
  sub?: ReactNode;
  /** 값 글자 색. up=상승(빨강) down=하락(파랑) neutral=기본 글자색 */
  tone?: Tone;
  className?: string;
}

/** 지표 타일 (design D10): 라벨 · 값 · 보조값. */
export function StatTile({ label, value, sub, tone = 'neutral', className }: StatTileProps) {
  return (
    <div className={cn('block rounded-md border bg-card px-3 py-2.5', className)}>
      <span className="text-xs text-muted-foreground">{label}</span>
      <div className={cn('mt-1 font-mono text-xl font-semibold tabular-nums', TONE_TEXT_CLASS[tone])}>
        {value}
      </div>
      {sub != null && <div className="mt-0.5 font-mono text-xs text-muted-foreground tabular-nums">{sub}</div>}
    </div>
  );
}
