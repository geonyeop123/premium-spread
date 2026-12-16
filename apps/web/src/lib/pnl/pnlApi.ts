import { apiClient } from '@/lib/api';

export type LedgerState = 'CONFIRMED' | 'MANUAL' | 'PENDING' | 'NONE';

export interface PnlMonth {
  month: string;
  totalKrw: number;
  count: number;
}

export interface PnlCurvePoint {
  at: string;
  episodeId: number;
  totalKrw: number;
  cumulativeKrw: number;
}

export interface PnlSummary {
  confirmedTotalKrw: number;
  counts: { confirmed: number; manual: number; pending: number };
  months: PnlMonth[];
  curve: PnlCurvePoint[];
  seedKrw: number | null;
  returnPercent: number | null;
}

export interface PnlEpisode {
  id: number;
  status: string;
  openedAt: string;
  closedAt: string | null;
  koreaSettlement: string | null;
  foreignSettlement: string | null;
  settlementFailure: string | null;
  settledSeq: number | null;
  settledAt: string | null;
  koreaRealizedKrw: number | null;
  foreignRealizedPnlUsdt: number | null;
  foreignCommissionUsdt: number | null;
  foreignFundingUsdt: number | null;
  fxRate: number | null;
  fxObservedAt: string | null;
  totalRealizedKrw: number | null;
  ledgerState: LedgerState;
}

export interface PnlEpisodePage {
  episodes: PnlEpisode[];
  nextCursor: string | null;
}

export function fetchPnlSummary(): Promise<PnlSummary> {
  return apiClient<PnlSummary>('/account-pnl/summary');
}

/** 건 목록 한 페이지 크기 */
export const EPISODE_PAGE_SIZE = 20;

/** cursor 가 없으면 파라미터를 통째로 뺀다(빈 `cursor=` 는 400). */
export function fetchPnlEpisodes(cursor?: string | null): Promise<PnlEpisodePage> {
  const params = new URLSearchParams({ size: String(EPISODE_PAGE_SIZE) });
  if (cursor) params.set('cursor', cursor);
  return apiClient<PnlEpisodePage>(`/account-pnl/episodes?${params.toString()}`);
}
