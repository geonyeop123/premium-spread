import { formatKrw, type Tone } from '@/lib/format';
import { toKstChartTime } from '@/lib/chart/time';
import { EMPTY_AMOUNT, formatSignedKrw } from '@/lib/pnl/pnlView';
import type { AccountLive, HedgeStatus, LiveSeriesPoint } from './accountLiveApi';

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

export type LiveStatusKind = 'ok' | 'warn' | 'crit' | 'failed';

export interface LiveStatus {
  kind: LiveStatusKind;
  label: string;
}

export type StatusKind = 'ok' | 'warn' | 'crit';

function signTone(v: number): Tone {
  return v > 0 ? 'up' : v < 0 ? 'down' : 'neutral';
}

/** 거래소별 손익 막대. 길이 = |값| / 최대 |값|, 색 = 부호(D4). 0 을 가운데 두지 않는다(시안 legsHtml). */
export function legBars(rows: { label: string; value: number | null }[]): LegBar[] {
  const max = Math.max(0, ...rows.map((r) => (r.value == null ? 0 : Math.abs(r.value))));
  return rows.map(({ label, value }) => {
    if (value == null) return { label, text: EMPTY_AMOUNT, tone: 'neutral', widthPct: 0 };
    const widthPct = max === 0 ? 0 : Math.round((Math.abs(value) / max) * 10000) / 100;
    return { label, text: formatSignedKrw(value), tone: signTone(value), widthPct };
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

/** ISO(UTC) 를 KST 로 보정한 Date — UTC getter 로만 읽는다(시스템 시간대 무관). */
function kst(iso: string): Date {
  return new Date(toKstChartTime(iso) * 1000);
}

const p2 = (n: number) => String(n).padStart(2, '0');

export function kstClock(iso: string): string {
  const d = kst(iso);
  return `${p2(d.getUTCHours())}:${p2(d.getUTCMinutes())}:${p2(d.getUTCSeconds())}`;
}

export function kstDate(iso: string): string {
  const d = kst(iso);
  return `${p2(d.getUTCMonth() + 1)}/${p2(d.getUTCDate())}`;
}

export function kstShort(iso: string): string {
  const d = kst(iso);
  return `${kstDate(iso)} ${p2(d.getUTCHours())}:${p2(d.getUTCMinutes())}`;
}

/** BTC 수량: 소수 최대 8자리, 뒤 0 없음. */
export function formatQuantity(v: number): string {
  return v.toLocaleString('en-US', { maximumFractionDigits: 8 });
}

/** USDT 가격: 소수 최대 2자리. */
export function formatUsdtPrice(v: number): string {
  return v.toLocaleString('en-US', { maximumFractionDigits: 2 });
}

/** 원 없이 부호와 천 단위(`+86,163`). 표 제목에 단위를 쓰는 칸에 쓴다. */
export function signedAmount(v: number): string {
  const body = formatKrw(Math.abs(v));
  if (body === '0') return '0';
  return v > 0 ? `+${body}` : `-${body}`;
}

/** 수수료(크기, 양수)는 나간 돈이라 −로 보인다. 미확보면 "미확보". */
export function feeText(fee: number | null, unrecovered: boolean): string {
  if (unrecovered || fee == null) return '미확보';
  return signedAmount(-fee);
}

/** 펀딩은 받은 돈이 + 라 부호 그대로. 미확보면 "미확보". */
export function fundingText(funding: number | null, unrecovered: boolean): string {
  if (unrecovered || funding == null) return '미확보';
  return signedAmount(funding);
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

export interface NetPnlPoint {
  time: ReturnType<typeof toKstChartTime>;
  value: number;
}

/**
 * 순손익 추이 점. 시각은 기존 차트와 같은 KST 보정 초(`toKstChartTime`)이고, 같은 초에 여러 점이 있으면
 * 뒤 점이 이긴다(lightweight-charts 는 시각이 엄격 오름차순이어야 한다 — `curvePoints` 와 같은 규칙).
 */
export function netPnlPoints(points: LiveSeriesPoint[]): NetPnlPoint[] {
  const byTime = new Map<number, number>();
  const sorted = [...points].sort((a, b) => Date.parse(a.observedAt) - Date.parse(b.observedAt));
  for (const p of sorted) byTime.set(toKstChartTime(p.observedAt), p.netKrw);
  return [...byTime.keys()]
    .sort((a, b) => a - b)
    .map((time) => ({ time: time as NetPnlPoint['time'], value: byTime.get(time) as number }));
}
