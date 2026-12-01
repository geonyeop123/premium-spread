import { formatPercent } from '@/lib/format';
import { levelLabel, type Box } from './boxApi';

export interface LegendItem {
  key: string;
  label: string;
  swatch: 'premium' | 'entry' | 'mid' | 'exit' | 'extreme' | null;
}

const PREMIUM: LegendItem = { key: 'premium', label: '김프', swatch: 'premium' };

/** 박스 차트 범례 항목(design I7·I14). 조회 실패가 0건보다 우선한다. */
export function boxLegend(boxCount: number, boxError: boolean): LegendItem[] {
  if (boxError) return [PREMIUM, { key: 'error', label: '박스 불러올 수 없음', swatch: null }];
  if (boxCount === 0) return [PREMIUM, { key: 'empty', label: '박스 없음', swatch: null }];
  return [
    PREMIUM,
    { key: 'entry', label: 'P30', swatch: 'entry' },
    { key: 'mid', label: 'P50', swatch: 'mid' },
    { key: 'exit', label: 'P80', swatch: 'exit' },
    { key: 'extreme', label: '최고/최저', swatch: 'extreme' },
  ];
}

/**
 * 김프 패널 툴팁의 박스 줄(design I4). 그 시각이 속한 날 박스의 P30·P50·P80, 없으면 "박스 없음" 한 줄.
 * `unavailable` 은 박스 조회가 실패해 박스 정보가 아예 없을 때다 — 범례와 같은 "박스 불러올 수 없음" 을 낸다.
 */
export function boxTooltipRows(box: Box | null, unavailable = false): string[] {
  if (box == null) return [unavailable ? '박스 불러올 수 없음' : '박스 없음'];
  return [box.entry, box.mid, box.exit].map((level) => `${levelLabel(level)} ${formatPercent(level.value)}`);
}
