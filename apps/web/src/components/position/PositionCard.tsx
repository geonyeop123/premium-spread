'use client';

import Link from 'next/link';
import { useCallback, useEffect, useState, type ReactNode } from 'react';
import { ApiError } from '@/lib/api';
import { useAuth } from '@/lib/auth';
import { fetchAccountLive, type AccountLive, type LiveFlat, type LiveHolding } from '@/lib/account/accountLiveApi';
import {
  hedgeText,
  holdingDuration,
  kstClock,
  kstDate,
  legBars,
  liveStatus,
  progressText,
  type LiveStatus,
} from '@/lib/account/positionView';
import { formatSignedPercent, TONE_TEXT_CLASS, toneOf, type Tone } from '@/lib/format';
import { fetchPnlSummary, type PnlSummary } from '@/lib/pnl/pnlApi';
import { formatSignedKrw } from '@/lib/pnl/pnlView';
import { reportPnlAccess, usePnlAccess } from '@/lib/pnl/usePnlAccess';
import { usePolling } from '@/lib/usePolling';
import { cn } from '@/lib/utils';
import { LegBars } from './LegBars';
import { LiveStatusMark, STATUS_TEXT_CLASS } from './LiveStatusMark';

/** 60초 갱신(design D1, 사용자 승인 Q1) — batch 관측 주기와 같다 */
export const POSITION_POLL_MS = 60_000;

const LEDGER_TEXT: Record<string, string> = { MANUAL: '수동', PENDING: '미확정', NONE: '미정리' };

function krwTone(v: number): Tone {
  return v > 0 ? 'up' : v < 0 ? 'down' : 'neutral';
}

export interface PositionCardViewProps {
  /** `/account-pnl/live` 마지막 응답 */
  live: AccountLive | null;
  /** 마지막 `/live` 조회가 실패했는지(404 제외) */
  liveError: boolean;
  /** 보유 없음일 때 `/account-pnl/summary` 응답(누적 확정 손익·시드 대비) */
  summary: PnlSummary | null;
  /** owner 로 알려져 있는지. 데이터 없이 실패했을 때 실패 카드를 owner 에게만 보인다 */
  ownerKnown: boolean;
  /** 보유 기간 기준 시각(epoch ms) */
  now: number;
}

function CardShell({ children, testId = 'position-card' }: { children: ReactNode; testId?: string }) {
  return (
    <Link
      href="/stats"
      data-testid={testId}
      className="block rounded-md border bg-card px-3.5 py-3 text-card-foreground transition-colors hover:bg-accent"
    >
      {children}
    </Link>
  );
}

function Sep() {
  return (
    <span aria-hidden className="mx-1.5 text-muted-foreground/50">
      ·
    </span>
  );
}

/**
 * 대시보드 내 포지션 카드 (docs/work/issue-201-position-stats/design.md D3~D5). 제목 없이 순손익(또는 "보유 없음")이 주인공이고,
 * 한 줄 요약과 빗썸 / 바이낸스 / 비용 3줄 막대. 카드 전체가 거래통계 › 현재 링크다. 데이터는 props 로만 받는다 — 폴링은 `PositionCard`.
 */
export function PositionCardView({ live, liveError, summary, ownerKnown, now }: PositionCardViewProps) {
  if (live == null) {
    if (!liveError || !ownerKnown) return null;
    return (
      <CardShell>
        <div className="flex items-baseline gap-2.5">
          <span className="text-sm text-muted-foreground">내 포지션을 불러오지 못함</span>
          <span className="ml-auto text-xs text-muted-foreground">거래통계 ›</span>
        </div>
      </CardShell>
    );
  }
  const stale = live.holding?.observation?.stale ?? false;
  const status = liveStatus(true, liveError, stale);
  if (live.state === 'HOLDING' && live.holding) {
    return <HoldingCard holding={live.holding} status={status} now={now} />;
  }
  return <FlatCard flat={live.flat} summary={summary} status={status} />;
}

function HoldingCard({ holding, status, now }: { holding: LiveHolding; status: LiveStatus | null; now: number }) {
  const obs = holding.observation;
  const hedge = hedgeText(holding.hedgeStatus);
  const bars = obs?.breakdown
    ? legBars([
        { label: '빗썸', value: obs.breakdown.koreaPnlKrw },
        { label: '바이낸스', value: obs.breakdown.foreignPnlKrw },
        { label: '비용', value: obs.breakdown.costKrw },
      ])
    : null;

  return (
    <CardShell>
      <div className="flex flex-wrap items-baseline gap-x-2.5 gap-y-1">
        {obs ? (
          <>
            <span
              data-testid="net-krw"
              className={cn('font-mono text-xl font-semibold whitespace-nowrap tabular-nums', TONE_TEXT_CLASS[krwTone(obs.netKrw)])}
            >
              {formatSignedKrw(obs.netKrw)}
            </span>
            <span data-testid="net-percent" className={cn('font-mono text-xs tabular-nums', TONE_TEXT_CLASS[toneOf(obs.netPercent)])}>
              {formatSignedPercent(obs.netPercent)}
            </span>
          </>
        ) : (
          <span data-testid="net-krw" className="text-xl font-semibold text-muted-foreground">
            관측 대기
          </span>
        )}
        <span
          data-testid="card-right"
          className="ml-auto flex items-center gap-1.5 self-center font-mono text-xs whitespace-nowrap text-muted-foreground"
        >
          <LiveStatusMark status={status} />
          {obs && <span>{kstClock(obs.observedAt)}</span>}
          {obs && <span aria-hidden>·</span>}
          <span>거래통계 ›</span>
        </span>
      </div>

      <div data-testid="position-meta" className="mt-1.5 font-mono text-xs text-muted-foreground tabular-nums">
        <span className="whitespace-nowrap">
          보유 <span className="font-medium text-foreground">{holdingDuration(holding.openedAt, now)}</span>
        </span>
        {obs && (
          <>
            <Sep />
            <span className="whitespace-nowrap">
              강제청산 <span className="font-medium text-foreground">{progressText(obs.risk?.liquidationProgressPercent ?? null)}</span>
            </span>
          </>
        )}
        <Sep />
        <span className={cn('whitespace-nowrap', STATUS_TEXT_CLASS[hedge.kind])}>헤지 {hedge.text}</span>
      </div>

      {bars && <LegBars bars={bars} />}
      {obs && !obs.breakdown && <div className="mt-2.5 font-mono text-xs text-muted-foreground">거래소별 손익 없음</div>}
    </CardShell>
  );
}

function FlatCard({ flat, summary, status }: { flat: LiveFlat | null; summary: PnlSummary | null; status: LiveStatus | null }) {
  const last = flat?.lastClosed ?? null;
  const confirmed =
    last != null && last.koreaKrw != null && last.foreignKrw != null && last.costKrw != null ? last : null;

  return (
    <CardShell>
      <div className="flex flex-wrap items-baseline gap-x-2.5 gap-y-1">
        <span data-testid="net-krw" className="text-xl font-semibold text-muted-foreground">
          보유 없음
        </span>
        <span data-testid="card-right" className="ml-auto flex items-center gap-1.5 self-center text-xs whitespace-nowrap text-muted-foreground">
          {status?.kind !== 'ok' && <LiveStatusMark status={status} />}
          <span>거래통계 ›</span>
        </span>
      </div>

      <div data-testid="position-meta" className="mt-1.5 font-mono text-xs text-muted-foreground tabular-nums">
        {summary && (
          <>
            <span className="whitespace-nowrap">
              누적 확정{' '}
              <span className={cn('font-medium', TONE_TEXT_CLASS[krwTone(summary.confirmedTotalKrw)])}>
                {formatSignedKrw(summary.confirmedTotalKrw)}
              </span>
              {summary.returnPercent != null && (
                <span className={cn('ml-1', TONE_TEXT_CLASS[toneOf(summary.returnPercent)])}>
                  {formatSignedPercent(summary.returnPercent)}
                </span>
              )}
            </span>
            <Sep />
          </>
        )}
        <span className="whitespace-nowrap">
          {last == null ? '정리 기록 없음' : last.closedAt ? `마지막 정리 ${kstDate(last.closedAt)}` : '마지막 정리'}
        </span>
      </div>

      {confirmed && (
        <LegBars
          caption="마지막 정리 확정 손익"
          bars={legBars([
            { label: '빗썸', value: confirmed.koreaKrw },
            { label: '바이낸스', value: confirmed.foreignKrw },
            { label: '비용', value: confirmed.costKrw },
          ])}
        />
      )}
      {last != null && confirmed == null && (
        <div className="mt-2.5 font-mono text-xs text-muted-foreground">
          마지막 정리 손익 {LEDGER_TEXT[last.ledgerState] ?? last.ledgerState}
        </div>
      )}
    </CardShell>
  );
}

/** 보유 기간을 위해 30초마다 흐르는 시계 */
function useMinuteClock(): number {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const id = setInterval(() => setNow(Date.now()), 30_000);
    return () => clearInterval(id);
  }, []);
  return now;
}

/**
 * 내 포지션 카드 — 로그인한 owner 에게만 보인다(design D2). `/account-pnl/live` 를 60초마다 읽고,
 * 404(비 owner)면 아무것도 그리지 않는다. 대시보드에 붙이는 것은 #202.
 */
export function PositionCard() {
  const { user } = useAuth();
  if (!user) return null;
  return <PositionCardLoader key={user.id} userId={user.id} />;
}

function PositionCardLoader({ userId }: { userId: number }) {
  const [denied, setDenied] = useState(false);
  const now = useMinuteClock();
  const fetcher = useCallback(async () => {
    try {
      const live = await fetchAccountLive();
      reportPnlAccess(userId, 'owner');
      return live;
    } catch (error) {
      if (error instanceof ApiError && error.status === 404) {
        reportPnlAccess(userId, 'denied');
        setDenied(true);
      }
      throw error;
    }
  }, [userId]);
  const live = usePolling(fetcher, POSITION_POLL_MS, `position-card-live:${userId}`);

  if (denied || live.data == null) {
    return denied || !live.error ? null : <FailureIfOwner />;
  }
  if (live.data.state === 'FLAT') {
    return <FlatWithSummary userId={userId} live={live.data} liveError={live.error} now={now} />;
  }
  return <PositionCardView live={live.data} liveError={live.error} summary={null} ownerKnown now={now} />;
}

/** 보유 없음일 때만 누적 확정 손익을 읽는다(보유 중이면 부르지 않는다). */
function FlatWithSummary({ userId, live, liveError, now }: { userId: number; live: AccountLive; liveError: boolean; now: number }) {
  const summary = usePolling(fetchPnlSummary, POSITION_POLL_MS, `position-card-summary:${userId}`);
  return <PositionCardView live={live} liveError={liveError} summary={summary.data} ownerKnown now={now} />;
}

/**
 * 데이터 없이 실패했을 때 — owner 로 알려졌을 때만 실패 카드를 보인다. 비 owner 방문자에게 빈 "내 포지션" 카드를 보이지 않으려는 것.
 * 판정은 공용 캐시(`usePnlAccess`, 헤더와 공유)를 쓴다.
 */
function FailureIfOwner() {
  const access = usePnlAccess();
  return <PositionCardView live={null} liveError summary={null} ownerKnown={access === 'owner'} now={0} />;
}
