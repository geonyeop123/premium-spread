'use client';

import type { CSSProperties } from 'react';
import { fetchTodayBox, levelLabel, type BoxToday } from '@/lib/box/boxApi';
import {
  boxGauge,
  entryComparison,
  marketLine,
  markerNumber,
  NO_BOX_TEXT,
  positionBadge,
  premiumStatus,
  type GaugeMarker,
  type LabelAlign,
  type Zone,
} from '@/lib/dashboard/premiumCard';
import { fetchCurrentPremium, type CurrentPremium } from '@/lib/dashboard/premiumCardApi';
import { formatSignedPercent, TONE_TEXT_CLASS, toneOf } from '@/lib/format';
import { usePolling } from '@/lib/usePolling';
import { cn } from '@/lib/utils';

const POLL_MS = 5000;

const STATUS_DOT_CLASS = { ok: 'bg-status-ok', warn: 'bg-status-warn', crit: 'bg-status-crit' } as const;

const BADGE_CLASS: Record<Zone | 'none', string> = {
  entry: 'border-entry/40 bg-entry/10 text-entry',
  exit: 'border-exit/40 bg-exit/10 text-exit',
  inside: 'text-muted-foreground',
  none: 'text-muted-foreground',
};

const TICK_CLASS = {
  p30: { bar: 'bg-entry', text: 'text-entry' },
  p50: { bar: 'bg-muted-foreground', text: 'text-muted-foreground' },
  p80: { bar: 'bg-exit', text: 'text-exit' },
} as const;

/** 라벨을 삼각형(=pct 지점) 기준으로 어디 둘지. start 는 오른쪽으로, end 는 왼쪽으로 뻗는다 */
const ALIGN_TRANSLATE: Record<LabelAlign, string> = {
  start: 'translateX(-5px)',
  center: 'translateX(-50%)',
  end: 'translateX(calc(-100% + 5px))',
};

export interface PremiumCardViewProps {
  /** `/premiums/current` 마지막 응답 */
  premium: CurrentPremium | null;
  /** 마지막 `/premiums/current` 조회가 실패했는지 */
  premiumError: boolean;
  /** `/premiums/box/{symbol}/today` 마지막 응답 */
  today: BoxToday | null;
  todayError: boolean;
  /** 보유 중이면 진입 김프(%). 없으면 진입 대비 줄과 ▼진입이 없다 */
  entryPremium?: number;
  /** 시세 신선도 판정 기준 시각(epoch ms) */
  now: number;
}

/**
 * 대시보드 김프 카드 (docs/work/issue-200-premium-card/design.md). 제목 없이 현재 김프 큰 숫자, 진입 대비, 위치 배지,
 * 상태 점, 박스 위치 가로 막대, 시세 한 줄. 데이터는 props 로만 받는다 — 폴링은 `PremiumCard`.
 */
export function PremiumCardView({ premium, premiumError, today, todayError, entryPremium, now }: PremiumCardViewProps) {
  const rate = premium?.premiumRate ?? today?.current?.rate ?? null;
  const status = premiumStatus(premium, premiumError, now);
  const comparison = entryComparison(rate, entryPremium);
  const badge = today?.box ? positionBadge(today, rate) : null;

  return (
    <div className="rounded-md border bg-card px-3.5 py-3">
      <div className="flex flex-wrap items-baseline gap-x-2.5 gap-y-1">
        <span
          data-testid="premium-rate"
          className={cn(
            'font-mono text-[28px] leading-tight font-semibold tabular-nums',
            premium ? TONE_TEXT_CLASS[toneOf(premium.premiumRate)] : 'text-muted-foreground',
          )}
        >
          {premium ? formatSignedPercent(premium.premiumRate) : premiumError ? '—' : '…'}
        </span>
        {comparison && (
          <span data-testid="entry-comparison" className="font-mono text-xs text-muted-foreground tabular-nums">
            진입 <span className="font-medium text-status-warn">{comparison.entryText}</span> 대비{' '}
            <span className={TONE_TEXT_CLASS[comparison.tone]}>{comparison.diffText}</span>
          </span>
        )}
        {badge && (
          <span
            data-testid="position-badge"
            className={cn('rounded-full border px-2 py-0.5 font-mono text-xs', BADGE_CLASS[badge.zone ?? 'none'])}
          >
            {badge.text}
          </span>
        )}
        {status && (
          <span data-testid="premium-status" className="ml-auto flex items-center gap-1.5 self-center text-xs text-muted-foreground">
            <span
              data-testid="premium-status-dot"
              aria-hidden
              className={cn('inline-block size-1.5 rounded-full', STATUS_DOT_CLASS[status.kind])}
            />
            {status.label}
          </span>
        )}
      </div>

      <BoxSection today={today} todayError={todayError} rate={rate} entryPremium={entryPremium} />

      {premium && (
        <div data-testid="market-line" className="mt-1.5 font-mono text-xs text-muted-foreground tabular-nums">
          {marketLine(premium).map((part, i) => (
            <span key={part}>
              {i > 0 && (
                <span aria-hidden className="text-muted-foreground/50">
                  {' · '}
                </span>
              )}
              {part}
            </span>
          ))}
        </div>
      )}
    </div>
  );
}

function BoxSection({
  today,
  todayError,
  rate,
  entryPremium,
}: {
  today: BoxToday | null;
  todayError: boolean;
  rate: number | null;
  entryPremium?: number;
}) {
  if (today == null) {
    return (
      <div className="mt-3 text-xs text-muted-foreground" aria-busy={!todayError}>
        {todayError ? '박스를 불러오지 못함' : ' '}
      </div>
    );
  }
  if (today.box == null) {
    return <div className="mt-3 font-mono text-xs text-muted-foreground">{NO_BOX_TEXT}</div>;
  }
  const { box } = today;
  const gauge = boxGauge(
    {
      p30: box.entry.value,
      p50: box.mid.value,
      p80: box.exit.value,
      names: { p30: levelLabel(box.entry), p50: levelLabel(box.mid), p80: levelLabel(box.exit) },
    },
    rate,
    entryPremium,
  );
  const pos = (pct: number): CSSProperties => ({ left: `${pct}%` });

  return (
    <div data-testid="box-gauge" className="relative mx-1 mt-3 h-[74px] font-mono text-[11px] tabular-nums">
      <div className="absolute inset-x-0 top-[22px] flex h-2 overflow-hidden rounded bg-muted">
        <div className="h-full bg-entry/30" style={{ width: `${gauge.zones.entryPct}%` }} />
        <div className="h-full bg-input" style={{ width: `${gauge.zones.exitPct - gauge.zones.entryPct}%` }} />
        <div className="h-full flex-1 bg-exit/30" />
      </div>

      {gauge.ticks.map((tick) => (
        <div key={tick.kind}>
          <div
            className={cn('absolute top-[18px] h-4 w-0.5 -translate-x-1/2 rounded-sm', TICK_CLASS[tick.kind].bar)}
            style={pos(tick.pct)}
          />
          <div
            className={cn('absolute top-[38px] -translate-x-1/2 whitespace-nowrap', TICK_CLASS[tick.kind].text)}
            style={pos(tick.pct)}
          >
            {tick.label}
          </div>
        </div>
      ))}

      {gauge.entry && <Marker marker={gauge.entry} label="진입" textClass="text-status-warn" arrowClass="border-t-status-warn" />}
      {gauge.current && (
        <Marker marker={gauge.current} label="현재" textClass="text-chart-premium" arrowClass="border-t-chart-premium" />
      )}

      {gauge.toEntry && (
        <div className="absolute top-[58px] left-0 text-muted-foreground">
          진입선까지 <span className="text-entry">{gauge.toEntry}</span>
        </div>
      )}
      {gauge.toExit && (
        <div className="absolute top-[58px] right-0 text-muted-foreground">
          정리선까지 <span className="text-exit">{gauge.toExit}</span>
        </div>
      )}
    </div>
  );
}

function Marker({
  marker,
  label,
  textClass,
  arrowClass,
}: {
  marker: GaugeMarker;
  label: string;
  textClass: string;
  arrowClass: string;
}) {
  return (
    <>
      <div
        className={cn('absolute top-0 font-semibold whitespace-nowrap', textClass)}
        style={{ left: `${marker.pct}%`, transform: ALIGN_TRANSLATE[marker.align] }}
      >
        {`${label} ${markerNumber(marker.value)}`}
      </div>
      <div
        aria-hidden
        className={cn('absolute top-[15px] size-0 -translate-x-1/2 border-x-[5px] border-t-[6px] border-x-transparent', arrowClass)}
        style={{ left: `${marker.pct}%` }}
      />
    </>
  );
}

interface Received<T> {
  data: T;
  receivedAt: number;
}

async function received<T>(promise: Promise<T>): Promise<Received<T>> {
  const data = await promise;
  return { data, receivedAt: Date.now() };
}

/**
 * 김프 카드 — 현재 김프와 오늘 박스를 5초마다 조회해 `PremiumCardView` 에 넘긴다. 진입 김프는 조립하는 쪽이 준다.
 * 신선도는 응답을 받은 시각으로 판정한다(`PremiumDisplay` 관례).
 */
export function PremiumCard({ symbol = 'BTC', entryPremium }: { symbol?: string; entryPremium?: number }) {
  const current = usePolling(() => received(fetchCurrentPremium(symbol)), POLL_MS, `premium-card-current:${symbol}`);
  const today = usePolling(() => fetchTodayBox(symbol), POLL_MS, `premium-card-today:${symbol}`);

  return (
    <PremiumCardView
      premium={current.data?.data ?? null}
      premiumError={current.error}
      today={today.data}
      todayError={today.error}
      entryPremium={entryPremium}
      now={current.data?.receivedAt ?? 0}
    />
  );
}
