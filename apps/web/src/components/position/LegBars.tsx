import { Fragment } from 'react';
import { TONE_TEXT_CLASS, type Tone } from '@/lib/format';
import type { LegBar } from '@/lib/account/positionView';
import { cn } from '@/lib/utils';

const FILL_CLASS: Record<Tone, string> = { up: 'bg-up', down: 'bg-down', neutral: 'bg-muted-foreground' };

/**
 * 빗썸 / 바이낸스 / 비용 3줄 막대(design D4·D5). 막대 길이 = 금액 크기, 색 = 부호. 계산은 `legBars` 가 한다.
 * 0 을 가운데 두지 않고 모든 막대를 왼쪽에서 시작한다(시안 legsHtml).
 */
export function LegBars({ bars, caption }: { bars: LegBar[]; caption?: string }) {
  return (
    <div
      data-testid="leg-bars"
      className="mt-2.5 grid grid-cols-[auto_1fr_auto] items-center gap-x-2.5 gap-y-1.5 font-mono text-xs tabular-nums"
    >
      {caption && <span className="col-span-3 text-muted-foreground">{caption}</span>}
      {bars.map((bar) => (
        <Fragment key={bar.label}>
          <span data-testid="leg-label" className="whitespace-nowrap text-muted-foreground">
            {bar.label}
          </span>
          <span aria-hidden className="relative h-1.5 rounded-sm bg-muted">
            <span
              className={cn('absolute inset-y-0 left-0 rounded-sm opacity-75', FILL_CLASS[bar.tone])}
              style={{ width: `${bar.widthPct}%` }}
            />
          </span>
          <span data-testid="leg-value" className={cn('text-right font-medium whitespace-nowrap', TONE_TEXT_CLASS[bar.tone])}>
            {bar.text}
          </span>
        </Fragment>
      ))}
    </div>
  );
}
