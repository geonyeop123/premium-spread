'use client';

import { Button } from '@/components/ui/button';
import { cn } from '@/lib/utils';
import type { ChartStyle, ToggleKey, Toggles } from '@/lib/chart/chartToggles';
import { BOX_INTERVALS, type BoxInterval } from '@/lib/box/boxChartData';

/** 토글 칩(#199 D1): 라벨과 견본 모양. 내 진입 김프는 진입 값이 있을 때만 보인다 */
const CHIPS: { key: ToggleKey; label: string; swatch: string }[] = [
  { key: 'premium', label: '김프', swatch: 'h-0.5 rounded-full bg-chart-premium' },
  { key: 'entry', label: 'P30', swatch: 'h-0.5 bg-entry' },
  { key: 'mid', label: 'P50', swatch: 'h-0.5 bg-chart-axis' },
  { key: 'exit', label: 'P80', swatch: 'h-0.5 bg-exit' },
  { key: 'extreme', label: '최고/최저', swatch: 'h-0 border-t-2 border-dotted border-chart-crosshair' },
  { key: 'mine', label: '내 진입 김프', swatch: 'h-0 border-t-2 border-dashed border-status-warn' },
  { key: 'fx', label: '환율', swatch: 'h-0.5 rounded-full bg-chart-fx' },
];

const STYLES: { value: ChartStyle; label: string }[] = [
  { value: 'candle', label: '봉' },
  { value: 'line', label: '선' },
];

/** 카드 머리의 봉 모양·봉 간격 버튼 */
export function BoxChartModeButtons({
  style,
  onStyle,
  interval,
  onInterval,
}: {
  style: ChartStyle;
  onStyle: (style: ChartStyle) => void;
  interval: BoxInterval;
  onInterval: (interval: BoxInterval) => void;
}) {
  return (
    <div className="flex gap-2">
      <div className="flex gap-1" role="group" aria-label="봉 모양">
        {STYLES.map(({ label, value }) => (
          <Button
            key={value}
            variant={style === value ? 'secondary' : 'ghost'}
            size="xs"
            aria-pressed={style === value}
            onClick={() => onStyle(value)}
          >
            {label}
          </Button>
        ))}
      </div>
      <div className="flex gap-1" role="group" aria-label="봉 간격">
        {BOX_INTERVALS.map(({ label, value }) => (
          <Button
            key={value}
            variant={interval === value ? 'secondary' : 'ghost'}
            size="xs"
            aria-pressed={interval === value}
            onClick={() => onInterval(value)}
          >
            {label}
          </Button>
        ))}
      </div>
    </div>
  );
}

/** 김프 패널 위 표시 토글 칩. 진입 값이 없으면 내 진입 김프 칩을 뺀다 */
export function BoxChartChips({
  toggles,
  onToggle,
  hasEntry,
}: {
  toggles: Toggles;
  onToggle: (key: ToggleKey) => void;
  hasEntry: boolean;
}) {
  const chips = CHIPS.filter((chip) => chip.key !== 'mine' || hasEntry);
  return (
    <div className="flex flex-wrap items-center gap-1.5" role="group" aria-label="표시">
      {chips.map(({ key, label, swatch }) => (
        <button
          key={key}
          type="button"
          aria-pressed={toggles[key]}
          onClick={() => onToggle(key)}
          className={cn(
            'flex items-center gap-1.5 rounded-full border px-2 py-0.5 text-xs transition-colors hover:bg-accent',
            toggles[key] ? 'text-foreground' : 'text-muted-foreground opacity-60',
          )}
        >
          <span aria-hidden className={cn('inline-block w-3', swatch, !toggles[key] && 'grayscale')} />
          {label}
        </button>
      ))}
    </div>
  );
}
