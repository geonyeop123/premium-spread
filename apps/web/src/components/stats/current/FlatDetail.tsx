import { Card, CardContent } from '@/components/ui/card';
import type { LiveCash, LiveFlat } from '@/lib/account/accountLiveApi';
import { EMPTY_AMOUNT, formatPercent, formatSignedKrw, formatSignedPercentPoint, orDash, TONE_TEXT_CLASS, toneOf } from '@/lib/format';
import { settlementBadge } from '@/lib/pnl/pnlView';
import { kstShort } from '@/lib/time';
import { cn } from '@/lib/utils';
import { Kv, Panel } from './Panel';
import { CashLine } from './panels';

/** 보유 없음 상세 — 재진입 김프·마지막 정리·잔고. */
export function FlatDetail({ flat, cash }: { flat: LiveFlat | null; cash: LiveCash | null }) {
  const last = flat?.lastClosed ?? null;
  const reentry = flat?.reentryPremium ?? null;
  const badge = last ? settlementBadge(last) : null;
  const amount = (v: number | null) => ({ value: orDash(v, formatSignedKrw), className: TONE_TEXT_CLASS[toneOf(v, 0)] });
  return (
    <>
      <Card>
        <CardContent className="py-6 text-center">
          <p className="text-lg font-semibold text-muted-foreground">보유 없음</p>
          {reentry && (
            <p data-testid="reentry-premium" className="mt-2 font-mono text-xs text-muted-foreground tabular-nums">
              지금 다시 들어가면 김프 차이{' '}
              <span className={TONE_TEXT_CLASS[toneOf(reentry.gapPercentPoint)]}>{formatSignedPercentPoint(reentry.gapPercentPoint)}</span>{' '}
              (진입 {formatPercent(reentry.entryPercent)} → 현재 {formatPercent(reentry.currentPercent)})
            </p>
          )}
        </CardContent>
      </Card>
      <div className="grid gap-3 md:grid-cols-2">
        <Panel title="마지막 정리">
          {last == null ? (
            <p className="text-sm text-muted-foreground">정리 기록 없음</p>
          ) : (
            <Kv
              rows={[
                {
                  label: '보유 구간',
                  value: `${kstShort(last.openedAt)} ~ ${last.closedAt ? kstShort(last.closedAt) : EMPTY_AMOUNT}`,
                  testId: 'last-period',
                },
                {
                  label: '장부',
                  value: badge ? (
                    <span className={cn('rounded-sm border px-1.5 py-0.5 font-sans text-xs', badge.className)}>{badge.label}</span>
                  ) : (
                    last.ledgerState
                  ),
                },
                { label: '빗썸', ...amount(last.koreaKrw), testId: 'last-korea' },
                { label: '바이낸스', ...amount(last.foreignKrw), testId: 'last-foreign' },
                { label: '비용', ...amount(last.costKrw), testId: 'last-cost' },
                { label: '확정 손익', ...amount(last.totalKrw), testId: 'last-total', strong: true },
              ]}
            />
          )}
        </Panel>
        <Panel title="잔고">
          {cash ? <CashLine cash={cash} prefix={false} /> : <p className="text-sm text-muted-foreground">잔고 관측 없음</p>}
        </Panel>
      </div>
    </>
  );
}
