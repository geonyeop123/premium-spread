import { useId, type ReactNode } from 'react';
import { cn } from '@/lib/utils';

/** 제목이 접근 가능한 이름이 되는 패널(`role=region`). */
export function Panel({ title, right, children, className }: { title: string; right?: ReactNode; children: ReactNode; className?: string }) {
  const id = useId();
  return (
    <section aria-labelledby={id} className={cn('rounded-md border bg-card p-3 text-card-foreground', className)}>
      <div className="mb-2 flex flex-wrap items-baseline justify-between gap-2">
        <h3 id={id} className="text-[13px] font-semibold">
          {title}
        </h3>
        {right}
      </div>
      {children}
    </section>
  );
}

/** 왼쪽 이름, 오른쪽 값의 두 칸 목록. */
export function Kv({ rows }: { rows: { label: ReactNode; value: ReactNode; testId?: string; strong?: boolean; className?: string }[] }) {
  return (
    <dl className="grid grid-cols-[auto_1fr] gap-x-4 gap-y-1.5 font-mono text-[13px] tabular-nums">
      {rows.map((r, i) => (
        <div key={i} className="contents">
          <dt className={cn('font-sans', r.strong ? 'text-foreground' : 'text-muted-foreground')}>{r.label}</dt>
          <dd data-testid={r.testId} className={cn('m-0 text-right', r.strong && 'font-semibold', r.className)}>
            {r.value}
          </dd>
        </div>
      ))}
    </dl>
  );
}
