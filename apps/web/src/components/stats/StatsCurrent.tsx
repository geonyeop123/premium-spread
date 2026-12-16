'use client';

import { useState } from 'react';
import { AuthGate, ScreenMessage } from '@/components/ScreenNotice';
import { LiveStatusMark } from '@/components/position/LiveStatusMark';
import { fetchAccountLiveSeries, type AccountLive, type AccountLiveSeries } from '@/lib/account/accountLiveApi';
import { liveStatus, type LiveStatus } from '@/lib/account/positionView';
import { POSITION_POLL_MS, POSITION_POLL_TEXT, useAccountLive } from '@/lib/account/useAccountLive';
import { kstClock, kstMonthDay } from '@/lib/time';
import { usePolling } from '@/lib/usePolling';
import { FlatDetail } from './current/FlatDetail';
import { HoldingDetail } from './current/HoldingDetail';

function StatusLine({ status, at, atLabel }: { status: LiveStatus | null; at: string; atLabel: string }) {
  return (
    <div data-testid="status-line" className="flex flex-wrap items-center gap-x-1.5 font-mono text-xs text-muted-foreground tabular-nums">
      <LiveStatusMark status={status} withOkLabel />
      <span aria-hidden>·</span>
      <span>
        {atLabel} {kstMonthDay(at)} {kstClock(at)}
      </span>
      <span aria-hidden>·</span>
      <span>{POSITION_POLL_TEXT} 갱신</span>
    </div>
  );
}

interface StatsCurrentViewProps {
  live: AccountLive;
  /** 마지막 `/live` 조회가 실패했는지 */
  liveError: boolean;
  /** 보유 중일 때 `/live/series` 마지막 응답 */
  series: AccountLiveSeries | null;
  seriesError: boolean;
}

/**
 * 거래통계 › 현재 (docs/work/issue-201-position-stats/design.md D6·D7). 대시보드 카드의 요약을 반복하지 않고 상세만 보인다.
 * 데이터는 props 로만 받는다 — 접근 판정과 폴링은 `StatsCurrent`.
 */
function StatsCurrentView({ live, liveError, series, seriesError }: StatsCurrentViewProps) {
  const obs = live.holding?.observation ?? null;
  const status = liveStatus(true, liveError, obs?.stale ?? false);
  return (
    <div className="mx-auto max-w-6xl space-y-3 px-4 py-4">
      <StatusLine
        status={status}
        at={obs?.observedAt ?? live.asOf}
        atLabel={obs ? '관측' : '조회'}
      />
      {live.state === 'HOLDING' && live.holding ? (
        <HoldingDetail holding={live.holding} cash={live.cash} series={series} seriesError={seriesError} />
      ) : (
        <FlatDetail flat={live.flat} cash={live.cash} />
      )}
    </div>
  );
}

/** 거래통계 › 현재 — 로그인한 owner 만 본다(design D2). 사용자가 바뀌면 key 로 상태를 통째로 새로 시작한다. */
export function StatsCurrent() {
  return <AuthGate subject="거래통계">{(userId) => <StatsCurrentLoader key={userId} userId={userId} />}</AuthGate>;
}

/** 404 가 확정되면 폴링하는 하위 컴포넌트를 내려 더 부르지 않는다(design D2). */
function StatsCurrentLoader({ userId }: { userId: number }) {
  const [denied, setDenied] = useState(false);
  if (denied) return <ScreenMessage kind="denied" />;
  return <StatsCurrentPoller userId={userId} onDenied={() => setDenied(true)} />;
}

function StatsCurrentPoller({ userId, onDenied }: { userId: number; onDenied: () => void }) {
  const live = useAccountLive(userId, onDenied);
  if (live.data == null) return <ScreenMessage kind={live.error ? 'error' : 'loading'} />;
  if (live.data.state === 'HOLDING' && live.data.holding) {
    return <HoldingWithSeries live={live.data} liveError={live.error} episodeId={live.data.holding.episodeId} />;
  }
  return <StatsCurrentView live={live.data} liveError={live.error} series={null} seriesError={false} />;
}

/**
 * 보유 중일 때만 추이를 읽는다. 포지션이 바뀌면(episodeId) 이전 추이를 비운다. `/live` 와 `/live/series` 는 따로 돌므로
 * 그 사이에 포지션이 바뀌면 다른 건의 추이가 올 수 있다 — episodeId 가 다르면 받지 않은 것으로 본다(로딩).
 */
function HoldingWithSeries({ live, liveError, episodeId }: { live: AccountLive; liveError: boolean; episodeId: number }) {
  const series = usePolling(fetchAccountLiveSeries, POSITION_POLL_MS, `stats-current-series:${episodeId}`);
  const matched = series.data?.episodeId === episodeId ? series.data : null;
  return <StatsCurrentView live={live} liveError={liveError} series={matched} seriesError={series.error} />;
}
