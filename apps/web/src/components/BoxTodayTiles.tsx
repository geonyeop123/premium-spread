'use client';

import { StatTile } from '@/components/StatTile';
import { fetchTodayBox } from '@/lib/box/boxApi';
import { boxTodayTiles } from '@/lib/box/boxTiles';
import { usePolling } from '@/lib/usePolling';

const SYMBOL = 'BTC';
const PLACEHOLDER_LABELS = [`${SYMBOL} 현재 김프`, '박스 안 위치', 'P30 까지', 'P80 까지'];

/** 박스 화면 지표 줄(design I10·D14). 5초마다 `/today` 를 읽는다. 박스가 없으면 두 타일이다. */
export function BoxTodayTiles() {
  const { data, error } = usePolling(() => fetchTodayBox(SYMBOL), 5000, 'today');

  if (data == null) {
    const value = error ? '—' : '…';
    return (
      <div className="grid grid-cols-2 gap-2 lg:grid-cols-4" aria-busy={!error}>
        {PLACEHOLDER_LABELS.map((label, i) => (
          <StatTile
            key={label}
            label={label}
            value={value}
            sub={' '} // 보조 줄 높이를 미리 잡아 데이터가 와도 줄 높이가 흔들리지 않게 한다
            status={error && i === 0 ? { kind: 'crit', label: '불러올 수 없음' } : undefined}
          />
        ))}
      </div>
    );
  }

  return (
    <div className="grid grid-cols-2 gap-2 lg:grid-cols-4">
      {boxTodayTiles(data, SYMBOL, error).map((tile) => (
        <StatTile key={tile.label} {...tile} />
      ))}
    </div>
  );
}
