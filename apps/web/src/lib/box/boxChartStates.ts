import { formatPercent } from '@/lib/format';
import { levelLabel, type Box } from './boxApi';
import type { BoxChartData } from './boxChartData';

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

export interface BoxChartView {
  /** 차트 패널을 덮는 상태. null 이면 차트를 그대로 보인다 */
  panel: 'loading' | 'error' | 'empty' | null;
  legend: LegendItem[];
  /** 박스 조회가 실패했고 들고 있는 박스도 없다 — 범례·툴팁이 "박스 불러올 수 없음" 을 쓴다 */
  boxUnavailable: boolean;
  /** 이전 데이터를 그리는 중 갱신 실패 안내(패널 안 작은 표시). 없으면 null */
  note: string | null;
}

/**
 * 박스 차트 화면 상태 선택(design I14·D20). `data` 는 마지막 폴링 결과, `error` 는 첫 데이터 전 폴링 실패.
 * - 첫 데이터 전: 로딩 / 오류. 집계 0행: 데이터 없음
 * - 박스 조회가 일시 실패해도 이전 박스를 들고 있으면 선이 그 박스를 그리므로 평소 범례를 두고 안내만 띄운다
 * - 집계 갱신 실패 안내가 박스 갱신 실패 안내보다 우선한다(차트 전체가 멈췄다)
 */
export function boxChartView(data: BoxChartData | null, error: boolean): BoxChartView {
  if (data == null) return { panel: error ? 'error' : 'loading', legend: [], boxUnavailable: false, note: null };
  const boxUnavailable = data.boxError && data.range == null;
  const note = data.aggregationError
    ? '갱신 실패 — 다음 갱신 때 다시 시도합니다'
    : data.boxError && !boxUnavailable
      ? '박스 갱신 실패 — 다음 갱신 때 다시 시도합니다'
      : null;
  return {
    panel: data.rows.length === 0 ? 'empty' : null,
    legend: boxLegend(data.range?.boxes.length ?? 0, boxUnavailable),
    boxUnavailable,
    note,
  };
}

/**
 * 과거 구간 조회 상태 문구(#181 H11, D20). 김프 패널 안 작은 오버레이로 띄워 차트 높이를 바꾸지 않는다.
 * 다시 시도 중이면 실패보다 진행 중을 보인다.
 */
export function boxHistoryNote(loading: boolean, error: boolean): string | null {
  if (loading) return '과거 구간 불러오는 중';
  if (error) return '과거 구간 불러오기 실패 — 왼쪽으로 다시 끌면 다시 시도합니다';
  return null;
}
