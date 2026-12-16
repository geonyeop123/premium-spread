'use client';

import Link from 'next/link';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { ApiError } from '@/lib/api';
import { useAuth } from '@/lib/auth';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { Button } from '@/components/ui/button';
import { StatTile } from '@/components/StatTile';
import { PnlLineChart } from '@/components/chart/PnlLineChart';
import { toLinePoints } from '@/lib/chart/linePoints';
import { formatFxRate, formatKrw, formatSignedKrw, formatUsd, orDash, TONE_TEXT_CLASS, toneOf } from '@/lib/format';
import { cn } from '@/lib/utils';
import {
  fetchPnlEpisodes,
  fetchPnlSummary,
  type PnlEpisode,
  type PnlSummary,
} from '@/lib/pnl/pnlApi';
import { reportPnlAccess } from '@/lib/pnl/usePnlAccess';
import {
  foreignNetPnlUsdt,
  monthRows,
  settlementBadge,
  summaryTiles,
} from '@/lib/pnl/pnlView';
import { formatKstDateTime } from '@/lib/time';

/** 누적 확정 손익 차트 높이 */
const CURVE_CHART_HEIGHT = 240;
const formatCurveValue = (v: number) => `${formatKrw(v)}원`;

export const PNL_FOOTNOTE =
  '전용 계좌 전제 — 같은 계좌의 다른 BTC 거래도 건 손익에 섞입니다 · 이체 비용(테더 프리미엄·출금 수수료)은 반영하지 않습니다.';

type View =
  | { kind: 'loading' }
  | { kind: 'denied' }
  | { kind: 'error' }
  | { kind: 'ready'; summary: PnlSummary };

function Notice({ children }: { children: React.ReactNode }) {
  return (
    <div className="mx-auto max-w-6xl px-4 py-4">
      <Card>
        <CardContent className="py-12 text-center">{children}</CardContent>
      </Card>
    </div>
  );
}

function EpisodeTable({ episodes }: { episodes: PnlEpisode[] }) {
  if (episodes.length === 0) return <p className="py-6 text-center text-sm text-muted-foreground">기록 없음</p>;
  return (
    <div className="overflow-x-auto">
      <table className="w-full text-sm tabular-nums">
        <thead>
          <tr className="border-b text-left text-xs text-muted-foreground">
            <th className="py-1.5 pr-3 font-normal">열림</th>
            <th className="py-1.5 pr-3 font-normal">닫힘</th>
            <th className="py-1.5 pr-3 font-normal">상태</th>
            <th className="py-1.5 pr-3 text-right font-normal" title="최근 계산값 — 합계는 요약에서만 집계됩니다">
              빗썸 손익 (최근 계산값)
            </th>
            <th className="py-1.5 pr-3 text-right font-normal" title="최근 계산값 — 합계는 요약에서만 집계됩니다">
              바이낸스 순손익 USDT (최근 계산값)
            </th>
            <th className="py-1.5 pr-3 text-right font-normal">환율</th>
            <th className="py-1.5 text-right font-normal">합계</th>
          </tr>
        </thead>
        <tbody>
          {episodes.map((e) => {
            const badge = settlementBadge(e);
            const total = e.totalRealizedKrw;
            return (
              <tr key={e.id} className="border-b last:border-0">
                <td className="py-1.5 pr-3">{formatKstDateTime(e.openedAt)}</td>
                <td className="py-1.5 pr-3">{formatKstDateTime(e.closedAt)}</td>
                <td className="py-1.5 pr-3">
                  <span className={cn('rounded-sm border px-1.5 py-0.5 text-xs', badge.className)}>{badge.label}</span>
                </td>
                <td className="py-1.5 pr-3 text-right">{orDash(e.koreaRealizedKrw, formatSignedKrw)}</td>
                <td className="py-1.5 pr-3 text-right">{orDash(foreignNetPnlUsdt(e), formatUsd)}</td>
                <td className="py-1.5 pr-3 text-right">{orDash(e.fxRate, formatFxRate)}</td>
                <td
                  className={cn(
                    'py-1.5 text-right font-mono',
                    total == null ? '' : TONE_TEXT_CLASS[toneOf(total, 0)],
                  )}
                >
                  {orDash(total, formatSignedKrw)}
                </td>
              </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}

/** 확정 손익 장부 화면(#183 design D8). 사용자가 바뀌면 key 로 상태를 통째로 새로 시작한다. */
export function PnlScreen() {
  const { user, loading: authLoading } = useAuth();
  if (authLoading) return <Notice><p className="text-muted-foreground">로딩 중...</p></Notice>;
  if (!user) {
    return (
      <Notice>
        <p className="mb-4 text-muted-foreground">손익 장부를 보려면 로그인이 필요합니다.</p>
        <Button asChild>
          <Link href="/login">로그인</Link>
        </Button>
      </Notice>
    );
  }
  return <PnlLedger key={user.id} userId={user.id} />;
}

/** 상태: 로딩 · 404(owner 아님) · 오류 · 표시. */
function PnlLedger({ userId }: { userId: number }) {
  const [view, setView] = useState<View>({ kind: 'loading' });
  const [episodes, setEpisodes] = useState<PnlEpisode[]>([]);
  const [nextCursor, setNextCursor] = useState<string | null>(null);
  const [episodesBusy, setEpisodesBusy] = useState(false);
  /** 건 목록 요청이 실패했다. 다시 시도할 때 같은 페이지(cursor)를 다시 요청한다 */
  const [episodesFailure, setEpisodesFailure] = useState<{ cursor: string | null } | null>(null);
  const alive = useRef(true);

  useEffect(() => {
    alive.current = true;
    return () => {
      alive.current = false;
    };
  }, []);

  const loadEpisodes = useCallback(async (cursor: string | null) => {
    setEpisodesBusy(true);
    setEpisodesFailure(null);
    try {
      const page = await fetchPnlEpisodes(cursor);
      if (!alive.current) return;
      setEpisodes((prev) => (cursor === null ? page.episodes : [...prev, ...page.episodes]));
      setNextCursor(page.nextCursor);
    } catch {
      if (alive.current) setEpisodesFailure({ cursor });
    } finally {
      if (alive.current) setEpisodesBusy(false);
    }
  }, []);

  useEffect(() => {
    let cancelled = false;
    (async () => {
      try {
        const summary = await fetchPnlSummary();
        if (cancelled) return;
        reportPnlAccess(userId, 'owner');
        setView({ kind: 'ready', summary });
        void loadEpisodes(null);
      } catch (error) {
        if (cancelled) return;
        if (error instanceof ApiError && error.status === 404) {
          reportPnlAccess(userId, 'denied');
          setView({ kind: 'denied' });
        } else {
          setView({ kind: 'error' });
        }
      }
    })();
    return () => {
      cancelled = true;
    };
  }, [userId, loadEpisodes]);

  const summary = view.kind === 'ready' ? view.summary : null;
  const tiles = useMemo(() => (summary ? summaryTiles(summary, new Date()) : []), [summary]);
  const months = useMemo(() => (summary ? monthRows(summary) : []), [summary]);
  const points = useMemo(() => toLinePoints(summary?.curve ?? [], (c) => c.at, (c) => c.cumulativeKrw), [summary]);

  if (view.kind === 'loading') return <Notice><p className="text-muted-foreground">로딩 중...</p></Notice>;
  if (view.kind === 'denied') return <Notice><p className="text-muted-foreground">볼 수 없는 화면입니다</p></Notice>;
  if (view.kind === 'error') {
    return <Notice><p className="text-muted-foreground">불러올 수 없습니다 — 잠시 뒤 다시 시도해 주세요.</p></Notice>;
  }

  return (
    <div className="mx-auto max-w-6xl space-y-3 px-4 py-4">
      <div className="grid grid-cols-2 gap-3 md:grid-cols-4">
        {tiles.map((t) => (
          <StatTile key={t.label} label={t.label} value={t.value} sub={t.sub} tone={t.tone} />
        ))}
      </div>

      <Card>
        <CardHeader>
          <CardTitle>누적 확정 손익 추이</CardTitle>
        </CardHeader>
        <CardContent>
          <PnlLineChart points={points} height={CURVE_CHART_HEIGHT} formatValue={formatCurveValue} step />
        </CardContent>
      </Card>

      <Card>
        <CardHeader>
          <CardTitle>월별 손익 (KST)</CardTitle>
        </CardHeader>
        <CardContent>
          {months.length === 0 ? (
            <p className="py-6 text-center text-sm text-muted-foreground">기록 없음</p>
          ) : (
            <table className="w-full text-sm tabular-nums">
              <thead>
                <tr className="border-b text-left text-xs text-muted-foreground">
                  <th className="py-1.5 font-normal">월</th>
                  <th className="py-1.5 text-right font-normal">손익</th>
                  <th className="py-1.5 text-right font-normal">건수</th>
                </tr>
              </thead>
              <tbody>
                {months.map((m) => (
                  <tr key={m.month} className="border-b last:border-0">
                    <td className="py-1.5">{m.month}</td>
                    <td className={cn('py-1.5 text-right font-mono', TONE_TEXT_CLASS[m.tone])}>{m.total}</td>
                    <td className="py-1.5 text-right">{formatKrw(m.count)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </CardContent>
      </Card>

      <Card>
        <CardHeader>
          <CardTitle>건별 내역</CardTitle>
        </CardHeader>
        <CardContent>
          <EpisodeTable episodes={episodes} />
          {episodesFailure && (
            <div className="pt-3 text-center">
              <p className="pb-2 text-xs text-muted-foreground">건별 내역을 불러오지 못했습니다.</p>
              <Button variant="outline" size="sm" disabled={episodesBusy} onClick={() => void loadEpisodes(episodesFailure.cursor)}>
                다시 시도
              </Button>
            </div>
          )}
          {nextCursor && !episodesFailure && (
            <div className="pt-3 text-center">
              <Button variant="outline" size="sm" disabled={episodesBusy} onClick={() => void loadEpisodes(nextCursor)}>
                더 보기
              </Button>
            </div>
          )}
        </CardContent>
      </Card>

      <p className="text-xs text-muted-foreground">{PNL_FOOTNOTE}</p>
    </div>
  );
}
