import type { StatTileProps } from '@/components/StatTile';
import { formatPercent, formatSignedPercent, formatSignedPercentPoint, toneOf } from '@/lib/format';
import { levelLabel, type BoxCurrent, type BoxPosition, type BoxToday } from './boxApi';

export type TileSpec = Pick<StatTileProps, 'label' | 'value' | 'sub' | 'tone' | 'status' | 'href'>;

const NONE = '—';
const NO_BOX_VALUE = '오늘 박스 없음';
const NO_BOX_SUB = '00:05 계산';

export function positionText(p: BoxPosition): string {
  switch (p.kind) {
    case 'ABOVE_HIGH':
      return '30일 최고 위';
    case 'BELOW_LOW':
      return '30일 최저 아래';
    case 'WITHIN':
      return p.percentile == null ? NONE : `약 P${p.percentile}`;
  }
}

/** position 이 null 인 사유 (D2). 시세가 없거나 지연일 때만 사유를 낸다. */
function unavailableReason(current: BoxCurrent | null): string | undefined {
  if (current == null) return '시세 없음';
  if (!current.fresh) return '시세 지연';
  return undefined;
}

function currentTile(current: BoxCurrent | null, symbol: string): TileSpec {
  const label = `${symbol} 현재 김프`;
  if (current == null) {
    return { label, value: NONE, status: { kind: 'crit', label: '시세 없음' } };
  }
  return {
    label,
    value: formatSignedPercent(current.rate),
    tone: toneOf(current.rate),
    status: current.fresh ? { kind: 'ok', label: '실시간' } : { kind: 'warn', label: '지연' },
  };
}

export function boxTodayTiles(today: BoxToday, symbol = 'BTC'): TileSpec[] {
  const current = currentTile(today.current, symbol);
  const { box, position } = today;
  if (box == null) {
    return [current, { label: '박스', value: NO_BOX_VALUE, sub: NO_BOX_SUB }];
  }

  const reason = position == null ? unavailableReason(today.current) : undefined;
  const distance = (label: string, value: number | null, level: string): TileSpec => ({
    label,
    value: position == null || value == null ? NONE : formatSignedPercentPoint(value),
    sub: position == null ? reason : level,
  });

  return [
    current,
    {
      label: '박스 안 위치',
      value: position == null ? NONE : positionText(position),
      sub: reason,
    },
    distance(`${levelLabel(box.entry)} 까지`, today.distanceToEntry, `${levelLabel(box.entry)} ${formatPercent(box.entry.value)}`),
    distance(`${levelLabel(box.exit)} 까지`, today.distanceToExit, `${levelLabel(box.exit)} ${formatPercent(box.exit.value)}`),
  ];
}

export function dashboardBoxTile(today: BoxToday | null, error: boolean): TileSpec {
  const base = { label: '박스 안 위치', href: '/box' };
  if (error || today == null) return { ...base, value: NONE, sub: error ? '불러오지 못함' : undefined };
  if (today.box == null) return { ...base, value: NO_BOX_VALUE, sub: NO_BOX_SUB };
  if (today.position == null) return { ...base, value: NONE, sub: unavailableReason(today.current) };
  return { ...base, value: positionText(today.position) };
}
