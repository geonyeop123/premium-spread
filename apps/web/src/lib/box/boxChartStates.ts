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
