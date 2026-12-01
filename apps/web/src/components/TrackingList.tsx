'use client';

import { useState, useEffect } from 'react';
import Link from 'next/link';
import { Button } from '@/components/ui/button';
import { apiClient } from '@/lib/api';
import {
  NonOrderNotice,
  GrossPnlFootnote,
  DenominatorLabel,
  PriceBasisBadge,
} from '@/components/TrackingNotices';
import { cn } from '@/lib/utils';
import {
  formatKrw,
  formatSignedPercent,
  formatSignedPercentPoint,
  toneOf,
  TONE_TEXT_CLASS,
} from '@/lib/format';

export interface Tracking {
  id: number;
  symbol: string;
  koreaExchange: string;
  koreaQuantity: number;
  koreaEntryPrice: number;
  foreignExchange: string;
  foreignQuantity: number;
  foreignEntryPrice: number;
  foreignLeverage: number;
  entryFxRate: number;
  entryPremiumRate: number;
  entryObservedAt: string;
  status: 'ACTIVE' | 'ARCHIVED';
  closedAt: string | null;
  closePriceSource: string | null;
  hasConfirmedClose: boolean;
}

export interface GrossPnlData {
  trackingId: number;
  priceBasis: string;
  pnlBasis: string;
  observedAt: string;
  fxObservedAt: string;
  premiumRateDelta: number;
  entryPremiumRate: number;
  referencePremiumRate: number;
  koreaLegGrossPnlKrw: number;
  foreignLegGrossPnlKrw: number;
  totalGrossPnlKrw: number;
  koreaLegNotionalKrw: number;
  grossPnlPercentOfKoreaNotional: number;
  isGrossProfit: boolean;
  calculatedAt: string;
}

interface TrackingListProps {
  trackings: Tracking[];
}

const formatSignedKrw = (n: number) => `${n > 0 ? '+' : ''}${formatKrw(n)}`;
const formatDate = (iso: string) =>
  new Date(iso).toLocaleString('ko-KR', {
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
  });

/** 추적 상태 배지. 색 점만으로 뜻을 전하지 않도록 문구를 함께 보인다(목록·상세 공용). */
export function TrackingStatusBadge({ status }: { status: Tracking['status'] }) {
  const active = status === 'ACTIVE';
  return (
    <span className="inline-flex items-center gap-1.5 text-xs text-muted-foreground">
      <span
        aria-hidden
        className={cn('inline-block size-1.5 rounded-full', active ? 'bg-status-ok' : 'bg-muted-foreground/50')}
      />
      {active ? '추적 중' : '종료됨'}
    </span>
  );
}

const TH = 'px-3 py-2 align-bottom text-xs font-medium break-keep';
const TD = 'px-3 whitespace-nowrap';
const NUM = 'text-right font-mono tabular-nums';

export function TrackingList({ trackings }: TrackingListProps) {
  const [grossPnlMap, setPnlMap] = useState<Record<number, GrossPnlData>>({});

  useEffect(() => {
    let active = true;
    const activeTrackings = trackings.filter((p) => p.status === 'ACTIVE');

    const fetchPnls = async () => {
      if (activeTrackings.length === 0) return;

      const results = await Promise.allSettled(
        activeTrackings.map((p) =>
          apiClient<GrossPnlData>(`/trackings/${p.id}/gross-pnl`)
        ),
      );
      if (!active) return;

      const newMap: Record<number, GrossPnlData> = {};
      results.forEach((result, index) => {
        if (result.status === 'fulfilled') {
          newMap[activeTrackings[index].id] = result.value;
        }
      });
      setPnlMap((previous) => ({ ...previous, ...newMap }));
    };

    const initialTimer = window.setTimeout(() => void fetchPnls(), 0);
    const pollingTimer = window.setInterval(() => void fetchPnls(), 5000);
    return () => {
      active = false;
      window.clearTimeout(initialTimer);
      window.clearInterval(pollingTimer);
    };
  }, [trackings]);

  if (trackings.length === 0) {
    return (
      <p className="py-8 text-center text-muted-foreground">
        기록이 없습니다.
      </p>
    );
  }

  return (
    <div>
      <div className="mb-3 space-y-1">
        <NonOrderNotice />
        <GrossPnlFootnote />
      </div>
      <div className="overflow-x-auto">
        <table className="w-full text-sm">
          <thead>
            <tr className="border-b text-left text-muted-foreground">
              <th className={TH}>심볼</th>
              <th className={TH}>상태</th>
              <th className={cn(TH, 'text-right')}>한국 수량</th>
              <th className={cn(TH, 'text-right')}>한국 진입가 (KRW)</th>
              <th className={cn(TH, 'text-right')}>진입 프리미엄</th>
              <th className={cn(TH, 'text-right')}>프리미엄 차이</th>
              <th className={cn(TH, 'text-right')}>gross 손익 (원)</th>
              <th className={cn(TH, 'text-right')}>
                손익률 <DenominatorLabel />
              </th>
              <th className={TH}>기준</th>
              <th className={TH}>진입 시각</th>
              <th className={TH}>
                <span className="sr-only">상세</span>
              </th>
            </tr>
          </thead>
          <tbody>
            {trackings.map((p) => {
              const pnl = p.status === 'ACTIVE' ? grossPnlMap[p.id] : undefined;
              // 손익 열(gross 손익·손익률)만 총 손익 부호로 칠한다: 이익 --up, 손실 --down. 프리미엄 차이는 방향에 따라 부호와 손익이 뒤집혀 중립 — design D22
              const pnlTone = TONE_TEXT_CLASS[toneOf(pnl?.totalGrossPnlKrw ?? 0)];
              return (
                <tr key={p.id} className="h-9 border-b transition-colors last:border-0 hover:bg-accent/50">
                  <td className={cn(TD, 'font-medium')}>{p.symbol}</td>
                  <td className={TD}>
                    <TrackingStatusBadge status={p.status} />
                  </td>
                  <td className={cn(TD, NUM)}>{p.koreaQuantity}</td>
                  <td className={cn(TD, NUM)}>{formatKrw(p.koreaEntryPrice)}</td>
                  <td className={cn(TD, NUM, TONE_TEXT_CLASS[toneOf(p.entryPremiumRate)])}>
                    {formatSignedPercent(p.entryPremiumRate)}
                  </td>
                  {pnl ? (
                    <>
                      <td className={cn(TD, NUM)}>{formatSignedPercentPoint(pnl.premiumRateDelta)}</td>
                      <td className={cn(TD, NUM, 'font-semibold', pnlTone)}>{formatSignedKrw(pnl.totalGrossPnlKrw)}</td>
                      <td className={cn(TD, NUM, pnlTone)}>{formatSignedPercent(pnl.grossPnlPercentOfKoreaNotional)}</td>
                      {/* 기준 문구는 길어 두 줄(text-xs 32px)까지 허용한다 — 행 높이 36px 안 */}
                      <td className="min-w-44 px-3 leading-4 break-keep">
                        <PriceBasisBadge priceBasis={pnl.priceBasis} observedAt={pnl.observedAt} />
                      </td>
                    </>
                  ) : (
                    <td colSpan={4} className={cn(TD, 'text-right text-muted-foreground')}>
                      {p.status === 'ACTIVE' ? '-' : '종료'}
                    </td>
                  )}
                  <td className={cn(TD, 'font-mono text-xs text-muted-foreground tabular-nums')}>
                    {formatDate(p.entryObservedAt)}
                  </td>
                  <td className={cn(TD, 'text-right')}>
                    <Button variant="outline" size="xs" asChild>
                      <Link href={`/trackings/${p.id}`}>상세</Link>
                    </Button>
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
    </div>
  );
}
