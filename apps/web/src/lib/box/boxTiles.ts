import type { BoxPosition } from './boxApi';

const NONE = '—';

/** 박스 안 위치 문구(약 P25 / 30일 최고 위 / 30일 최저 아래). 대시보드 김프 카드의 위치 배지가 쓴다(#200 D3). */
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
