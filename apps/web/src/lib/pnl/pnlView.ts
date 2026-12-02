import { formatKrw, formatSignedPercent, toneOf, type Tone } from '@/lib/format';
import { KST_OFFSET_SEC, toKstChartTime } from '@/lib/chart/time';
import type { PnlEpisode, PnlSummary } from './pnlApi';

/** 순수 변환(design D8). 금액이 없으면(null) 0 이 아니라 "—" 로 보인다. */
export const EMPTY_AMOUNT = '—';

export interface Tile {
  label: string;
  value: string;
  sub?: string;
  tone: Tone;
}

export interface MonthRow {
  month: string;
  total: string;
  count: number;
  tone: Tone;
}

export interface CurvePoint {
  time: ReturnType<typeof toKstChartTime>;
  value: number;
}

export interface Badge {
  label: string;
  tone: Tone;
  /** 배지 색(토큰 클래스). 색만으로 뜻을 전하지 않도록 라벨을 함께 보인다 */
  className: string;
}

/** 부호 있는 원화. 0 은 부호 없이 `0원`. */
export function formatSignedKrw(v: number): string {
  const body = formatKrw(Math.abs(v));
  if (v > 0) return `+${body}원`;
  if (v < 0) return `-${body}원`;
  return '0원';
}

export function formatKrwOrDash(v: number | null | undefined): string {
  return v == null ? EMPTY_AMOUNT : formatSignedKrw(v);
}

function krwTone(v: number): Tone {
  return v > 0 ? 'up' : v < 0 ? 'down' : 'neutral';
}

/** `now` 의 KST 달력 월 `YYYY-MM`. */
export function kstMonthOf(now: Date): string {
  const shifted = new Date(now.getTime() + KST_OFFSET_SEC * 1000);
  return `${shifted.getUTCFullYear()}-${String(shifted.getUTCMonth() + 1).padStart(2, '0')}`;
}

export function summaryTiles(summary: PnlSummary, now: Date): Tile[] {
  const month = kstMonthOf(now);
  const thisMonth = summary.months.find((m) => m.month === month)?.totalKrw ?? 0;
  const { manual, pending } = summary.counts;

  const seedTile: Tile =
    summary.returnPercent == null
      ? { label: '시드 대비', value: '시드 미설정', tone: 'neutral' }
      : {
          label: '시드 대비',
          value: formatSignedPercent(summary.returnPercent),
          tone: toneOf(summary.returnPercent),
        };

  return [
    {
      label: '누적 확정 손익',
      value: formatSignedKrw(summary.confirmedTotalKrw),
      tone: krwTone(summary.confirmedTotalKrw),
    },
    seedTile,
    { label: '이번 달', value: formatSignedKrw(thisMonth), tone: krwTone(thisMonth) },
    {
      label: '미확정',
      value: `${pending}건`,
      ...(manual > 0 ? { sub: `별도: 수동 ${manual}건(합계 제외)` } : {}),
      tone: 'neutral',
    },
  ];
}

/** 최신 월이 위로 오게 낸다. */
export function monthRows(summary: PnlSummary): MonthRow[] {
  return [...summary.months]
    .sort((a, b) => (a.month < b.month ? 1 : a.month > b.month ? -1 : 0))
    .map((m) => ({
      month: m.month,
      total: formatSignedKrw(m.totalKrw),
      count: m.count,
      tone: krwTone(m.totalKrw),
    }));
}

/**
 * 누적 곡선 점. 시각은 기존 차트와 같은 KST 보정 초(`toKstChartTime`)이고, 같은 초에 여러 점이 있으면
 * 뒤 점이 이긴다(lightweight-charts 는 시각이 엄격 오름차순이어야 한다 — `toPremiumSeries` 와 같은 규칙).
 */
export function curvePoints(summary: PnlSummary): CurvePoint[] {
  const byTime = new Map<number, number>();
  for (const p of summary.curve) byTime.set(toKstChartTime(p.at), p.cumulativeKrw);
  return [...byTime.keys()]
    .sort((a, b) => a - b)
    .map((time) => ({ time: time as CurvePoint['time'], value: byTime.get(time) as number }));
}

const BADGES: Record<PnlEpisode['ledgerState'], Badge> = {
  CONFIRMED: { label: '확정', tone: 'neutral', className: 'border-status-ok text-foreground' },
  MANUAL: { label: '수동(합계 제외)', tone: 'neutral', className: 'border-status-warn text-foreground' },
  PENDING: { label: '미확정', tone: 'neutral', className: 'border-status-crit text-foreground' },
  NONE: { label: '보유 중', tone: 'neutral', className: 'border-border text-muted-foreground' },
};

export function settlementBadge(episode: Pick<PnlEpisode, 'ledgerState'>): Badge {
  return BADGES[episode.ledgerState];
}

/** 건별 표 시각. ISO(UTC) 를 KST `YYYY-MM-DD HH:mm` 로 보인다. 없으면 "—". */
export function formatKstDateTime(iso: string | null): string {
  if (!iso) return EMPTY_AMOUNT;
  const d = new Date(toKstChartTime(iso) * 1000);
  const p = (n: number) => String(n).padStart(2, '0');
  return `${d.getUTCFullYear()}-${p(d.getUTCMonth() + 1)}-${p(d.getUTCDate())} ${p(d.getUTCHours())}:${p(d.getUTCMinutes())}`;
}

/** 바이낸스 순손익(USDT) = 실현 − 수수료 + 펀딩. Discord 알림과 같은 식이며 하나라도 null 이면 null. */
export function foreignNetPnlUsdt(
  e: Pick<PnlEpisode, 'foreignRealizedPnlUsdt' | 'foreignCommissionUsdt' | 'foreignFundingUsdt'>,
): number | null {
  const { foreignRealizedPnlUsdt: pnl, foreignCommissionUsdt: fee, foreignFundingUsdt: funding } = e;
  if (pnl == null || fee == null || funding == null) return null;
  return pnl - fee + funding;
}
