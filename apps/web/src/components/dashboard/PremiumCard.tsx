'use client';

import { useEffect, useRef, useState, type CSSProperties } from 'react';
import { fetchTodayBox, levelLabel, type BoxToday } from '@/lib/box/boxApi';
import {
  boxGauge,
  entryComparison,
  LABEL_OVERHANG,
  marketLine,
  NO_BOX_TEXT,
  positionBadge,
  premiumStatus,
  type GaugeMarker,
  type LabelAlign,
  type Zone,
} from '@/lib/dashboard/premiumCard';
import { fetchCurrentPremium, type CurrentPremium } from '@/lib/dashboard/premiumCardApi';
import { formatSignedPercent, TONE_TEXT_CLASS, toneOf } from '@/lib/format';
import { serverNow } from '@/lib/serverClock';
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
  start: `translateX(-${LABEL_OVERHANG}px)`,
  center: 'translateX(-50%)',
  end: `translateX(calc(-100% + ${LABEL_OVERHANG}px))`,
};

/** 표식 라벨·삼각형·막대·눈금 라벨이 들어가는 높이(px) */
const BAR_AREA_HEIGHT = 54;
/** ▼진입 라벨을 한 줄 올릴 때 늘리는 높이(px) */
const ROW_HEIGHT = 14;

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
  // 진입 대비는 큰 숫자 옆에 붙으므로 큰 숫자와 같은 값으로만 계산한다(박스 API 값으로 대신하지 않는다)
  const comparison = entryComparison(premium?.premiumRate ?? null, entryPremium);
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
  return <Gauge box={today.box} rate={rate} entryPremium={entryPremium} />;
}

/** 요소 폭(px). ResizeObserver 가 없거나 아직 재지 못했으면 0 — 계산 쪽이 기본 폭을 쓴다. */
function useElementWidth<T extends HTMLElement>() {
  const ref = useRef<T>(null);
  const [width, setWidth] = useState(0);
  useEffect(() => {
    const el = ref.current;
    if (el == null || typeof ResizeObserver === 'undefined') return;
    const observer = new ResizeObserver(() => setWidth(el.clientWidth));
    observer.observe(el);
    return () => observer.disconnect();
  }, []);
  return [ref, width] as const;
}

function Gauge({ box, rate, entryPremium }: { box: NonNullable<BoxToday['box']>; rate: number | null; entryPremium?: number }) {
  const [ref, width] = useElementWidth<HTMLDivElement>();
  const gauge = boxGauge(
    {
      p30: box.entry.value,
      p50: box.mid.value,
      p80: box.exit.value,
      names: { p30: levelLabel(box.entry), p50: levelLabel(box.mid), p80: levelLabel(box.exit) },
    },
    rate,
    entryPremium,
    width,
  );
  const pos = (pct: number): CSSProperties => ({ left: `${pct}%` });
  const extra = gauge.entry?.row === 1 ? ROW_HEIGHT : 0;

  return (
    <div data-testid="box-gauge" className="mx-1 mt-3 font-mono text-[11px] tabular-nums">
      <div ref={ref} className="relative" style={{ height: BAR_AREA_HEIGHT + extra }}>
        <div className="absolute inset-x-0 bottom-0" style={{ height: BAR_AREA_HEIGHT }}>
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
              {tick.label && (
                <div
                  className={cn('absolute top-[38px] -translate-x-1/2 whitespace-nowrap', TICK_CLASS[tick.kind].text)}
                  style={pos(tick.pct)}
                >
                  {tick.label}
                </div>
              )}
            </div>
          ))}

          {gauge.entry && <Marker marker={gauge.entry} textClass="text-status-warn" arrowClass="border-t-status-warn" />}
          {gauge.current && (
            <Marker marker={gauge.current} textClass="text-chart-premium" arrowClass="border-t-chart-premium" />
          )}
        </div>
      </div>
      {/* 좁은 카드에서는 줄바꿈되도록 흐름 배치 */}
      <div className="mt-1 flex flex-wrap justify-between gap-x-3 text-muted-foreground">
        {gauge.toEntry && (
          <span>
            진입선까지 <span className="text-entry">{gauge.toEntry}</span>
          </span>
        )}
        {gauge.toExit && (
          <span className="ml-auto">
            정리선까지 <span className="text-exit">{gauge.toExit}</span>
          </span>
        )}
      </div>
    </div>
  );
}

function Marker({ marker, textClass, arrowClass }: { marker: GaugeMarker; textClass: string; arrowClass: string }) {
  return (
    <>
      <div
        className={cn('absolute font-semibold whitespace-nowrap', textClass)}
        style={{ left: `${marker.pct}%`, top: -marker.row * ROW_HEIGHT, transform: ALIGN_TRANSLATE[marker.align] }}
      >
        {marker.label}
      </div>
      <div
        aria-hidden
        className={cn('absolute top-[15px] size-0 -translate-x-1/2 border-x-[5px] border-t-[6px] border-x-transparent', arrowClass)}
        style={{ left: `${marker.pct}%` }}
      />
    </>
  );
}

/** 1초마다 흐르는 시계. 조회가 멈춰 있어도 신선도 판정이 늦어지지 않게 한다. */
/** 서버 기준 흐르는 시계 — PC 시계가 어긋나도 신선도가 맞게(#223 D1). */
function useServerNow(intervalMs = 1000): number {
  const [now, setNow] = useState(() => serverNow());
  useEffect(() => {
    const id = setInterval(() => setNow(serverNow()), intervalMs);
    return () => clearInterval(id);
  }, [intervalMs]);
  return now;
}

/**
 * 김프 카드 — 현재 김프와 오늘 박스를 5초마다 조회해 `PremiumCardView` 에 넘긴다. 진입 김프는 조립하는 쪽이 준다.
 * 신선도는 서버 시각으로 흐르는 시계로 판정한다 — 다음 응답이 멈춰 있어도 10초가 지나면 지연으로 바뀐다.
 */
export function PremiumCard({ symbol = 'BTC', entryPremium }: { symbol?: string; entryPremium?: number }) {
  const current = usePolling(() => fetchCurrentPremium(symbol), POLL_MS, `premium-card-current:${symbol}`);
  const today = usePolling(() => fetchTodayBox(symbol), POLL_MS, `premium-card-today:${symbol}`);
  const now = useServerNow();

  return (
    <PremiumCardView
      premium={current.data}
      premiumError={current.error}
      today={today.data}
      todayError={today.error}
      entryPremium={entryPremium}
      now={now}
    />
  );
}
