import {
  EMPTY_AMOUNT,
  formatKrw,
  formatSignedAmount,
  formatSignedKrw,
  formatSignedUsdt,
  toneOf,
  type Tone,
} from '@/lib/format';
import type { AccountLive, HedgeStatus, LiveCosts } from './accountLiveApi';
import type { StatusKind } from '@/lib/status';

/**
 * 내 포지션 카드·거래통계 현재 탭의 순수 표시 함수 (docs/work/issue-201-position-stats/design.md D3·D4·D9).
 * 금액은 API 가 준 값을 그대로 보인다 — 여기서 더하거나 다시 계산하지 않는다.
 */

export interface LegBar {
  label: string;
  /** 부호 있는 원화(`+10,425원`), 값이 없으면 "—" */
  text: string;
  tone: Tone;
  /** 셋 중 최대 크기 대비 막대 길이(0~100, 소수 2자리) */
  widthPct: number;
}

export type LiveStatusKind = StatusKind | 'failed';

export interface LiveStatus {
  kind: LiveStatusKind;
  label: string;
}

/** 거래소별 손익 막대. 길이 = |값| / 최대 |값|, 색 = 부호(D4). 0 을 가운데 두지 않는다(시안 legsHtml). */
export function legBars(rows: { label: string; value: number | null }[]): LegBar[] {
  const max = Math.max(0, ...rows.map((r) => (r.value == null ? 0 : Math.abs(r.value))));
  return rows.map(({ label, value }) => {
    if (value == null) return { label, text: EMPTY_AMOUNT, tone: 'neutral', widthPct: 0 };
    const widthPct = max === 0 ? 0 : Math.round((Math.abs(value) / max) * 10000) / 100;
    return { label, text: formatSignedKrw(value), tone: toneOf(value, 0), widthPct };
  });
}

/**
 * 대시보드 김프 카드·차트에 넘길 내 진입 김프(#202 design D2): 보유 중이고 관측이 있을 때 최신 관측의 진입 김프(%).
 * 보유 없음·관측 대기·응답 없음이면 undefined.
 */
export function entryPremiumOf(live: AccountLive | null): number | undefined {
  if (live?.state !== 'HOLDING') return undefined;
  return live.holding?.observation?.premium.entryPercent ?? undefined;
}

/**
 * 조회 상태(D3). 지연 기준(180초)은 서버가 `stale` 로 정한다 — 시계를 보지 않는다.
 * 데이터 없이 실패면 `failed`(화면이 따로 그린다), 첫 응답 전이면 null.
 */
export function liveStatus(hasData: boolean, error: boolean, stale: boolean): LiveStatus | null {
  if (!hasData) return error ? { kind: 'failed', label: '불러오기 실패' } : null;
  if (error) return { kind: 'crit', label: '갱신 실패' };
  if (stale) return { kind: 'warn', label: '지연' };
  return { kind: 'ok', label: '실시간' };
}

/** 보유 기간 표시(`holdingDuration`)를 다시 그리는 주기 */
export const HOLDING_CLOCK_MS = 30_000;

/** 보유 기간: `n일 n시간` / `n시간 n분` / `n분` / `1분 미만`. */
export function holdingDuration(openedAt: string, now: number): string {
  const minutes = Math.floor(Math.max(0, now - Date.parse(openedAt)) / 60000);
  if (minutes < 1) return '1분 미만';
  const days = Math.floor(minutes / 1440);
  const hours = Math.floor((minutes % 1440) / 60);
  const mins = minutes % 60;
  if (days > 0) return `${days}일 ${hours}시간`;
  if (hours > 0) return `${hours}시간 ${mins}분`;
  return `${mins}분`;
}

const HEDGE: Record<HedgeStatus, { text: string; kind: StatusKind }> = {
  HEDGED: { text: '정상', kind: 'ok' },
  UNHEDGED: { text: '미헤지', kind: 'warn' },
  BROKEN: { text: '깨짐', kind: 'crit' },
};

export function hedgeText(status: HedgeStatus): { text: string; kind: StatusKind } {
  return HEDGE[status] ?? { text: status, kind: 'warn' };
}

const EVENT_TYPES: Record<string, string> = {
  OPENED: '진입',
  INCREASED: '늘림',
  REDUCED: '줄임',
  ADJUSTED: '조정',
  CLOSED: '정리',
};

/** 모르는 값은 원문 그대로(새 이벤트 종류가 생겨도 행이 사라지지 않게). */
export function eventTypeText(type: string): string {
  return EVENT_TYPES[type] ?? type;
}

export function marginTypeText(type: string | null): string {
  if (type == null) return EMPTY_AMOUNT;
  return type === 'ISOLATED' ? '격리' : type === 'CROSSED' ? '교차' : type;
}

/** BTC 수량: 소수 최대 8자리, 뒤 0 없음. */
export function formatQuantity(v: number): string {
  return v.toLocaleString('en-US', { maximumFractionDigits: 8 });
}

/** 수수료(크기, 양수)는 나간 돈이라 −로 보인다. 미확보면 "미확보". */
export function feeText(fee: number | null, unrecovered: boolean): string {
  if (unrecovered || fee == null) return '미확보';
  return formatSignedAmount(-fee);
}

/** 펀딩은 받은 돈이 + 라 부호 그대로. 미확보면 "미확보". */
export function fundingText(funding: number | null, unrecovered: boolean): string {
  if (unrecovered || funding == null) return '미확보';
  return formatSignedAmount(funding);
}

/**
 * 강제청산 진행률 소수 1자리. 없으면 "—"(수동 모드·청산가 없음).
 * 서버 값은 (마크 − 진입) / (청산가 − 진입) 이라 숏이 이익이면(마크 < 진입) 음수다 — 진입가보다 청산에서 멀다는 뜻이므로 0.0% 로 보인다.
 */
export function progressText(v: number | null): string {
  if (v == null) return EMPTY_AMOUNT;
  return `${Math.max(0, v).toFixed(1)}%`;
}

/** 추이 버킷 간격. */
export function bucketText(seconds: number): string {
  if (seconds % 3600 === 0) return `${seconds / 3600}시간`;
  if (seconds % 60 === 0) return `${seconds / 60}분`;
  return `${seconds}초`;
}


/** 회수율 게이지: 채움(0~100, 소수 2자리)과 캡션 왼쪽·오른쪽. 오른쪽이 null 이면 왼쪽만 그린다. */
export interface FundingGaugeFill {
  fillPct: number;
  left: string;
  right: string | null;
}

/** 카드 펀딩 블록(#235 design D2). `gauge` 가 null 이면 게이지와 캡션을 그리지 않는다. */
export interface FundingGauge {
  /** 부호 있는 원화(`+7,660원`), 미확보면 "미확보" */
  text: string;
  tone: Tone;
  /** 부호 있는 USDT 원값(`+5.61 USDT`), 없으면 null */
  usdtText: string | null;
  gauge: FundingGaugeFill | null;
}

/**
 * 펀딩 수익과 수수료 합계 대비 회수율(#235 design D3·D4). 펀딩은 받은 돈이 + 이고(D1) 서버가 원으로 환산한 값을 그대로 쓴다.
 * 수수료 합계를 모르면(진입 수수료 미확보) 추정하지 않고 게이지를 숨긴다. 합계가 0 이하면 비율을 정할 수 없어 숨긴다.
 */
export function fundingGauge(costs: LiveCosts, fundingUsdt: number | null): FundingGauge {
  const funding = costs.fundingKrw;
  if (costs.fundingUnrecovered || funding == null) {
    return { text: '미확보', tone: 'neutral', usdtText: null, gauge: null };
  }
  const base = {
    text: formatSignedKrw(funding),
    tone: toneOf(funding, 0),
    usdtText: fundingUsdt == null ? null : formatSignedUsdt(fundingUsdt),
  };
  const { koreaEntryFeeKrw, foreignEntryFeeKrw } = costs;
  if (costs.koreaEntryFeeUnrecovered || costs.foreignEntryFeeUnrecovered || koreaEntryFeeKrw == null || foreignEntryFeeKrw == null) {
    return { ...base, gauge: null };
  }
  const feeTotal = koreaEntryFeeKrw + foreignEntryFeeKrw + costs.koreaExitFeeKrw + costs.foreignExitFeeKrw;
  if (feeTotal <= 0) return { ...base, gauge: null };
  if (funding <= 0) return { ...base, gauge: { fillPct: 0, left: '회수 없음', right: null } };

  const ratePct = (funding / feeTotal) * 100;
  const remaining = feeTotal - funding;
  return {
    ...base,
    gauge: {
      fillPct: Math.round(Math.min(100, ratePct) * 100) / 100,
      left: `수수료 ${formatKrw(feeTotal)}원 중 ${ratePct.toFixed(1)}% 회수`,
      right: remaining <= 0 ? '수수료 전액 회수' : `수수료 전액 회수까지 ${formatKrw(remaining)}원`,
    },
  };
}
