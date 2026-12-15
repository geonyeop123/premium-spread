'use client';

import Link from 'next/link';
import { useId, useMemo, useState, type ReactNode } from 'react';
import { useAuth } from '@/lib/auth';
import { Button } from '@/components/ui/button';
import { Card, CardContent } from '@/components/ui/card';
import { ChartPanelState } from '@/components/chart/ChartPanelState';
import { LiveStatusMark, STATUS_TEXT_CLASS } from '@/components/position/LiveStatusMark';
import { NET_PNL_CHART_HEIGHT, NetPnlChart } from './NetPnlChart';
import { POSITION_POLL_MS, useAccountLive } from '@/lib/account/useAccountLive';
import {
  fetchAccountLiveSeries,
  type AccountLive,
  type AccountLiveSeries,
  type LiveBreakdown,
  type LiveCash,
  type LiveEvent,
  type LiveFlat,
  type LiveHolding,
  type LiveObservation,
  type LiveRisk,
} from '@/lib/account/accountLiveApi';
import {
  bucketText,
  eventTypeText,
  feeText,
  formatQuantity,
  formatUsdtPrice,
  fundingText,
  hedgeText,
  kstClock,
  kstDate,
  kstShort,
  liveStatus,
  marginTypeText,
  netPnlPoints,
  progressText,
  signedAmount,
  type LiveStatus,
} from '@/lib/account/positionView';
import { formatKrw, formatPercent, formatSignedPercentPoint, formatUsd, TONE_TEXT_CLASS, toneOf, type Tone } from '@/lib/format';
import { EMPTY_AMOUNT, formatKrwOrDash, formatSignedKrw, settlementBadge } from '@/lib/pnl/pnlView';
import type { LedgerState } from '@/lib/pnl/pnlApi';
import { usePolling } from '@/lib/usePolling';
import { cn } from '@/lib/utils';

function krwTone(v: number | null): Tone {
  if (v == null) return 'neutral';
  return v > 0 ? 'up' : v < 0 ? 'down' : 'neutral';
}

/** 부호 있는 USDT 금액. 소수 2자리로 반올림해 0 이면 부호 없이 `0.00`(−0.004 가 "-0.00" 이 되지 않게). */
export function signedUsdt(v: number): string {
  const cents = Math.round(v * 100);
  if (cents === 0) return `${formatUsd(0)} USDT`;
  return `${cents > 0 ? '+' : '-'}${formatUsd(Math.abs(cents) / 100)} USDT`;
}

function Notice({ children }: { children: ReactNode }) {
  return (
    <div className="mx-auto max-w-6xl px-4 py-4">
      <Card>
        <CardContent className="py-12 text-center">{children}</CardContent>
      </Card>
    </div>
  );
}

/** 제목이 접근 가능한 이름이 되는 패널(`role=region`). */
function Panel({ title, right, children, className }: { title: string; right?: ReactNode; children: ReactNode; className?: string }) {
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
function Kv({ rows }: { rows: { label: ReactNode; value: ReactNode; testId?: string; strong?: boolean; className?: string }[] }) {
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

function StatusLine({ status, at, atLabel }: { status: LiveStatus | null; at: string; atLabel: string }) {
  return (
    <div data-testid="status-line" className="flex flex-wrap items-center gap-x-1.5 font-mono text-xs text-muted-foreground tabular-nums">
      <LiveStatusMark status={status} withOkLabel />
      <span aria-hidden>·</span>
      <span>
        {atLabel} {kstDate(at)} {kstClock(at)}
      </span>
      <span aria-hidden>·</span>
      <span>60초 갱신</span>
    </div>
  );
}

function CashLine({ cash, prefix = true }: { cash: LiveCash | null; prefix?: boolean }) {
  if (cash == null) return null;
  const parts = [
    cash.bithumbKrwBalance != null ? `빗썸 ${formatKrw(cash.bithumbKrwBalance)}원` : null,
    cash.binanceAvailableUsdt != null ? `바이낸스 가용 ${formatUsd(cash.binanceAvailableUsdt)} USDT` : null,
    cash.bithumbUsdtPriceKrw != null ? `USDT ${formatKrw(cash.bithumbUsdtPriceKrw)}원` : null,
  ].filter((p): p is string => p != null);
  if (parts.length === 0) return null;
  return (
    <div data-testid="cash-line" className="mt-2 font-mono text-xs text-muted-foreground tabular-nums">
      {prefix ? `잔고 · ${parts.join(' · ')}` : parts.join(' · ')}
    </div>
  );
}

export interface StatsCurrentViewProps {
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
export function StatsCurrentView({ live, liveError, series, seriesError }: StatsCurrentViewProps) {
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

function HoldingDetail({
  holding,
  cash,
  series,
  seriesError,
}: {
  holding: LiveHolding;
  cash: LiveCash | null;
  series: AccountLiveSeries | null;
  seriesError: boolean;
}) {
  const obs = holding.observation;
  if (obs == null) {
    return (
      <>
        <Card>
          <CardContent className="py-8 text-center text-sm text-muted-foreground">
            아직 관측이 없습니다(헤지 전) — 헤지가 맞춰지면 60초 안에 보입니다.
          </CardContent>
        </Card>
        <HistoryPanel events={holding.events} cash={cash} />
      </>
    );
  }
  return (
    <>
      <TrendPanel obs={obs} series={series} seriesError={seriesError} />
      <div className="grid gap-3 md:grid-cols-2">
        {obs.breakdown ? (
          <>
            <LegsPanel breakdown={obs.breakdown} />
            <CostsPanel breakdown={obs.breakdown} netKrw={obs.netKrw} />
          </>
        ) : (
          <div className="rounded-md border bg-card p-3 text-sm text-muted-foreground md:col-span-2">
            거래소별 손익 없음(이전 관측) — 다음 관측부터 양쪽 포지션과 비용이 보입니다.
          </div>
        )}
        <RiskPanel risk={obs.risk} hedge={holding.hedgeStatus} />
        <HistoryPanel events={holding.events} cash={cash} />
      </div>
    </>
  );
}

function TrendPanel({ obs, series, seriesError }: { obs: LiveObservation; series: AccountLiveSeries | null; seriesError: boolean }) {
  const points = useMemo(() => netPnlPoints(series?.points ?? []), [series]);
  const p = obs.premium;
  return (
    <Panel
      title="순손익 추이"
      right={
        series?.bucketSeconds != null ? (
          <span className="font-mono text-xs text-muted-foreground tabular-nums">
            {seriesError && <span className="mr-1.5 text-status-crit">추이 갱신 실패 ·</span>}
            {`${series.points.length}점 · ${bucketText(series.bucketSeconds)} 간격`}
          </span>
        ) : undefined
      }
    >
      <div data-testid="exit-premium" className="mb-2 font-mono text-xs text-muted-foreground tabular-nums">
        호가창 정리 기준 김프 진입 {formatPercent(p.entryPercent)} → 현재 {formatPercent(p.currentPercent)} (
        <span className={TONE_TEXT_CLASS[toneOf(p.gapPercentPoint)]}>{formatSignedPercentPoint(p.gapPercentPoint)}</span>)
      </div>
      {series == null ? (
        seriesError ? (
          <div
            role="status"
            className="flex items-center justify-center rounded-md border text-sm text-muted-foreground"
            style={{ height: NET_PNL_CHART_HEIGHT }}
          >
            추이를 불러오지 못함
          </div>
        ) : (
          <ChartPanelState status="loading" height={NET_PNL_CHART_HEIGHT} />
        )
      ) : (
        <NetPnlChart points={points} />
      )}
    </Panel>
  );
}

function LegsPanel({ breakdown }: { breakdown: LiveBreakdown }) {
  const { korea, foreign } = breakdown;
  return (
    <Panel title="양쪽 포지션">
      <div className="overflow-x-auto">
      <table className="w-full font-mono text-[13px] whitespace-nowrap tabular-nums">
        <thead>
          <tr className="border-b text-left text-xs text-muted-foreground">
            <th className="py-1.5 pr-2 font-normal">
              <span className="sr-only">거래소</span>
            </th>
            <th className="py-1.5 pr-2 text-right font-normal">수량</th>
            <th className="py-1.5 pr-2 text-right font-normal">평균가</th>
            <th className="py-1.5 pr-2 text-right font-normal">정리 예상가</th>
            <th className="py-1.5 text-right font-normal">손익</th>
          </tr>
        </thead>
        <tbody>
          <tr className="border-b">
            <td className="py-1.5 pr-2 font-sans">빗썸 현물</td>
            <td className="py-1.5 pr-2 text-right">{formatQuantity(korea.quantity)}</td>
            <td className="py-1.5 pr-2 text-right">{formatKrw(korea.averagePrice)}</td>
            <td className="py-1.5 pr-2 text-right">{formatKrw(korea.exitPrice)}</td>
            <td className={cn('py-1.5 text-right', TONE_TEXT_CLASS[krwTone(korea.pnlKrw)])}>{formatSignedKrw(korea.pnlKrw)}</td>
          </tr>
          <tr>
            <td className="py-1.5 pr-2 font-sans">바이낸스 숏</td>
            <td className="py-1.5 pr-2 text-right">{formatQuantity(-foreign.quantity)}</td>
            <td className="py-1.5 pr-2 text-right">{formatUsdtPrice(foreign.entryPrice)}</td>
            <td className="py-1.5 pr-2 text-right">{formatUsdtPrice(foreign.exitPrice)}</td>
            <td className={cn('py-1.5 text-right', TONE_TEXT_CLASS[krwTone(foreign.pnlKrw)])}>
              {formatSignedKrw(foreign.pnlKrw)}
              <div className="text-xs text-muted-foreground">{signedUsdt(foreign.pnlUsdt)}</div>
            </td>
          </tr>
        </tbody>
      </table>
      </div>
      <p className="mt-2 text-xs text-muted-foreground">정리 예상가 = 호가창을 그 수량만큼 긁었을 때 평균가 · 손익은 수수료 전</p>
    </Panel>
  );
}

function CostsPanel({ breakdown, netKrw }: { breakdown: LiveBreakdown; netKrw: number }) {
  const c = breakdown.costs;
  return (
    <Panel title="비용 반영" right={<span className="text-xs text-muted-foreground">원</span>}>
      <Kv
        rows={[
          {
            label: 'gross (수수료 전)',
            value: signedAmount(breakdown.grossKrw),
            testId: 'cost-gross',
            className: TONE_TEXT_CLASS[krwTone(breakdown.grossKrw)],
          },
          {
            label: '진입 수수료 빗썸 / 바이낸스',
            value: `${feeText(c.koreaEntryFeeKrw, c.koreaEntryFeeUnrecovered)} / ${feeText(c.foreignEntryFeeKrw, c.foreignEntryFeeUnrecovered)}`,
            testId: 'cost-entry',
          },
          {
            label: '예상 정리 수수료 빗썸 / 바이낸스',
            value: `${feeText(c.koreaExitFeeKrw, false)} / ${feeText(c.foreignExitFeeKrw, false)}`,
            testId: 'cost-exit',
          },
          { label: '펀딩', value: fundingText(c.fundingKrw, c.fundingUnrecovered), testId: 'cost-funding' },
          {
            label: '순손익',
            value: signedAmount(netKrw),
            testId: 'cost-net',
            strong: true,
            className: TONE_TEXT_CLASS[krwTone(netKrw)],
          },
        ]}
      />
    </Panel>
  );
}

function alertText(risk: LiveRisk): string {
  const progress = progressText(risk.liquidationProgressPercent);
  if (risk.liquidationProgressPercent == null) return progress;
  return risk.nextAlertLevel == null ? `${progress} (마지막 단계 지남)` : `${progress} (다음 알림 ${risk.nextAlertLevel}%)`;
}

function RiskPanel({ risk, hedge }: { risk: LiveRisk | null; hedge: LiveHolding['hedgeStatus'] }) {
  const h = hedgeText(hedge);
  const hedgeBadge = <span className={cn('rounded-sm border px-1.5 py-0.5 font-sans text-xs', STATUS_TEXT_CLASS[h.kind])}>{h.text}</span>;
  if (risk == null) {
    return (
      <Panel title="바이낸스 위험">
        <p className="text-sm text-muted-foreground">바이낸스 위험 정보 없음(수동 입력 모드)</p>
        <div className="mt-2">
          <Kv rows={[{ label: '헤지', value: hedgeBadge, testId: 'risk-hedge' }]} />
        </div>
      </Panel>
    );
  }
  const usdt = (v: number | null) => (v == null ? EMPTY_AMOUNT : formatUsdtPrice(v));
  const usdtAmount = (v: number | null) => (v == null ? EMPTY_AMOUNT : formatUsd(v));
  return (
    <Panel title="바이낸스 위험">
      <Kv
        rows={[
          {
            label: '레버리지 · 마진',
            value: `${risk.leverage == null ? EMPTY_AMOUNT : `${risk.leverage}배`} · ${marginTypeText(risk.marginType)}`,
            testId: 'risk-leverage',
          },
          { label: '마크 가격', value: usdt(risk.markPrice), testId: 'risk-mark' },
          { label: '강제청산가', value: usdt(risk.liquidationPrice), testId: 'risk-liquidation' },
          { label: '진행률', value: alertText(risk), testId: 'risk-progress' },
          {
            label: '증거금 · 유지증거금',
            value: `${usdtAmount(risk.isolatedMargin)} · ${usdtAmount(risk.maintMargin)} USDT`,
            testId: 'risk-margin',
          },
          { label: '헤지', value: hedgeBadge, testId: 'risk-hedge' },
        ]}
      />
    </Panel>
  );
}

function HistoryPanel({ events, cash }: { events: LiveEvent[]; cash: LiveCash | null }) {
  const latestFirst = [...events].sort((a, b) => b.seq - a.seq);
  return (
    <Panel title="변경 이력 · 잔고">
      {latestFirst.length === 0 ? (
        <p className="text-sm text-muted-foreground">변경 이력 없음</p>
      ) : (
        <table className="w-full font-mono text-[13px] tabular-nums">
          <tbody>
            {latestFirst.map((e) => (
              <tr key={e.seq} className="border-b last:border-0">
                <td className="py-1.5 pr-2 text-muted-foreground">{kstShort(e.occurredAt)}</td>
                <td className="py-1.5 pr-2 font-sans">
                  {eventTypeText(e.type)}
                  {!e.hedged && <span className="ml-1.5 text-xs text-status-warn">미헤지</span>}
                </td>
                <td className="py-1.5 text-right">
                  빗썸 {formatQuantity(e.koreaQuantity)} · 바이낸스 {formatQuantity(e.foreignSignedQuantity)}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      <CashLine cash={cash} />
    </Panel>
  );
}

function FlatDetail({ flat, cash }: { flat: LiveFlat | null; cash: LiveCash | null }) {
  const last = flat?.lastClosed ?? null;
  const reentry = flat?.reentryPremium ?? null;
  const badge = last ? settlementBadge({ ledgerState: last.ledgerState as LedgerState }) : null;
  const amount = (v: number | null) => ({ value: formatKrwOrDash(v), className: TONE_TEXT_CLASS[krwTone(v)] });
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

/** 거래통계 › 현재 — 로그인한 owner 만 본다(design D2). 사용자가 바뀌면 key 로 상태를 통째로 새로 시작한다. */
export function StatsCurrent() {
  const { user, loading } = useAuth();
  if (loading) return <Notice><p className="text-muted-foreground">로딩 중...</p></Notice>;
  if (!user) {
    return (
      <Notice>
        <p className="mb-4 text-muted-foreground">거래통계를 보려면 로그인이 필요합니다.</p>
        <Button asChild>
          <Link href="/login">로그인</Link>
        </Button>
      </Notice>
    );
  }
  return <StatsCurrentLoader key={user.id} userId={user.id} />;
}

/** 404 가 확정되면 폴링하는 하위 컴포넌트를 내려 더 부르지 않는다(design D2). */
function StatsCurrentLoader({ userId }: { userId: number }) {
  const [denied, setDenied] = useState(false);
  if (denied) return <Notice><p className="text-muted-foreground">볼 수 없는 화면입니다</p></Notice>;
  return <StatsCurrentPoller userId={userId} onDenied={() => setDenied(true)} />;
}

function StatsCurrentPoller({ userId, onDenied }: { userId: number; onDenied: () => void }) {
  const live = useAccountLive(userId, onDenied);
  if (live.data == null) {
    if (live.error) {
      return <Notice><p className="text-muted-foreground">불러올 수 없습니다 — 잠시 뒤 다시 시도해 주세요.</p></Notice>;
    }
    return <Notice><p className="text-muted-foreground">로딩 중...</p></Notice>;
  }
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
