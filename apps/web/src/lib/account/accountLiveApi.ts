import { apiClient } from '@/lib/api';
import type { LedgerState } from '@/lib/pnl/pnlApi';

/**
 * 실계정 열린 포지션 조회(#198 design D7, `http/api/account-pnl.http`). owner 전용 — 비로그인 401, 비 owner 404.
 * 금액·가격은 JSON number, 시각은 ISO-8601 UTC 문자열. NULL 은 필드를 빼지 않고 null 로 온다.
 */

export type HedgeStatus = 'HEDGED' | 'UNHEDGED' | 'BROKEN';

export interface LiveCash {
  bithumbKrwBalance: number | null;
  binanceAvailableUsdt: number | null;
  bithumbUsdtPriceKrw: number | null;
  observedAt: string;
}

export interface LivePremium {
  entryPercent: number;
  currentPercent: number;
  gapPercentPoint: number;
  observedAt: string;
}

/** 수수료는 크기(양수), 펀딩은 받은 돈이 + 다. `*Unrecovered` 면 그 값은 null(미확보) */
export interface LiveCosts {
  koreaEntryFeeKrw: number | null;
  foreignEntryFeeKrw: number | null;
  koreaExitFeeKrw: number;
  foreignExitFeeKrw: number;
  fundingKrw: number | null;
  koreaEntryFeeUnrecovered: boolean;
  foreignEntryFeeUnrecovered: boolean;
  fundingUnrecovered: boolean;
}

export interface LiveKoreaLeg {
  quantity: number;
  averagePrice: number;
  exitPrice: number;
  pnlKrw: number;
}

export interface LiveForeignLeg {
  /** 절댓값(숏) */
  quantity: number;
  entryPrice: number;
  exitPrice: number;
  pnlUsdt: number;
  pnlKrw: number;
  entryFeeUsdt: number | null;
  exitFeeUsdt: number;
  fundingUsdt: number | null;
}

/** `koreaPnlKrw + foreignPnlKrw + costKrw = netKrw` (서버가 costKrw 를 잔차로 맞춘다, #198 D4) */
export interface LiveBreakdown {
  koreaPnlKrw: number;
  foreignPnlKrw: number;
  costKrw: number;
  grossKrw: number;
  koreaValueKrw: number;
  costs: LiveCosts;
  korea: LiveKoreaLeg;
  foreign: LiveForeignLeg;
}

export interface LiveRisk {
  leverage: number | null;
  marginType: string | null;
  markPrice: number | null;
  liquidationPrice: number | null;
  liquidationProgressPercent: number | null;
  nextAlertLevel: number | null;
  isolatedMargin: number | null;
  maintMargin: number | null;
}

export interface LiveObservation {
  observedAt: string;
  stale: boolean;
  netKrw: number;
  netPercent: number;
  fxRate: number;
  premium: LivePremium;
  breakdown: LiveBreakdown | null;
  risk: LiveRisk | null;
}

export interface LiveEvent {
  seq: number;
  type: string;
  occurredAt: string;
  koreaQuantity: number;
  koreaAveragePrice: number;
  foreignSignedQuantity: number;
  foreignEntryPrice: number;
  hedged: boolean;
}

export interface LiveHolding {
  episodeId: number;
  openedAt: string;
  hedgeStatus: HedgeStatus;
  observation: LiveObservation | null;
  /** seq 오름차순 */
  events: LiveEvent[];
}

export interface LiveLastClosed {
  episodeId: number;
  openedAt: string;
  closedAt: string | null;
  ledgerState: LedgerState;
  /** CONFIRMED 가 아니면 금액 넷이 null */
  koreaKrw: number | null;
  foreignKrw: number | null;
  costKrw: number | null;
  totalKrw: number | null;
}

export interface LiveFlat {
  lastClosed: LiveLastClosed | null;
  reentryPremium: LivePremium | null;
}

export interface AccountLive {
  state: 'HOLDING' | 'FLAT';
  asOf: string;
  cash: LiveCash | null;
  holding: LiveHolding | null;
  flat: LiveFlat | null;
}

export interface LiveSeriesPoint {
  observedAt: string;
  netKrw: number;
  netPercent: number;
  premiumGapPercentPoint: number;
}

export interface AccountLiveSeries {
  episodeId: number | null;
  from: string | null;
  to: string | null;
  bucketSeconds: number | null;
  points: LiveSeriesPoint[];
}

export function fetchAccountLive(): Promise<AccountLive> {
  return apiClient<AccountLive>('/account-pnl/live');
}

/** 범위를 주지 않으면 서버 기본값(열린 건 진입 이후 ~ 지금, 최대 1440점)이다. */
export function fetchAccountLiveSeries(): Promise<AccountLiveSeries> {
  return apiClient<AccountLiveSeries>('/account-pnl/live/series');
}
