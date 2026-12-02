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

const REFRESH_FAILED = '갱신 실패';

function currentTile(current: BoxCurrent | null, symbol: string, error: boolean): TileSpec {
  const label = `${symbol} 현재 김프`;
  // 대시보드 PremiumDisplay 와 같은 관례: 갱신이 실패하면 값은 두고 상태 점만 바꾼다
  if (error) {
    return current == null
      ? { label, value: NONE, status: { kind: 'crit', label: REFRESH_FAILED } }
      : { label, value: formatSignedPercent(current.rate), tone: toneOf(current.rate), status: { kind: 'crit', label: REFRESH_FAILED } };
  }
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

/** `error` 는 마지막 폴링이 실패했다는 뜻이다 — `today` 는 마지막으로 받은 값이다. */
export function boxTodayTiles(today: BoxToday, symbol = 'BTC', error = false): TileSpec[] {
  const current = currentTile(today.current, symbol, error);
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

/**
 * 대시보드 박스 위치 타일. 데이터가 없으면 `—`(오류면 보조 `불러오지 못함`), 데이터가 있는데 마지막 갱신이 실패했으면
 * 마지막 값을 두고 보조 문구를 `갱신 실패` 로 바꾼다.
 */
export function dashboardBoxTile(today: BoxToday | null, error: boolean): TileSpec {
  const base = { label: '박스 안 위치', href: '/box' };
  if (today == null) return { ...base, value: NONE, sub: error ? '불러오지 못함' : undefined };
  const tile: TileSpec =
    today.box == null
      ? { ...base, value: NO_BOX_VALUE, sub: NO_BOX_SUB }
      : today.position == null
        ? { ...base, value: NONE, sub: unavailableReason(today.current) }
        : { ...base, value: positionText(today.position) };
  return error ? { ...tile, sub: REFRESH_FAILED } : tile;
}
