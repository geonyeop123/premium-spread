import { describe, expect, it } from 'vitest';
import { DEFAULT_TOGGLES, seriesVisibility } from './chartToggles';

const ALL_ON = { ...DEFAULT_TOGGLES, extreme: true };

describe('seriesVisibility — 꺼진 선은 숨긴다(= 축 범위에서도 빠진다, #199 D2)', () => {
  it('봉이면 김프 봉만, 선이면 김프 선만 보인다', () => {
    expect(seriesVisibility(ALL_ON, 'candle', true)).toMatchObject({ premiumCandle: true, premiumLine: false });
    expect(seriesVisibility(ALL_ON, 'line', true)).toMatchObject({ premiumCandle: false, premiumLine: true });
  });

  it('김프를 끄면 봉·선·백필 표시가 모두 꺼진다', () => {
    for (const style of ['candle', 'line'] as const) {
      expect(seriesVisibility({ ...ALL_ON, premium: false }, style, true)).toMatchObject({
        premiumCandle: false,
        premiumLine: false,
        backfill: false,
      });
    }
    expect(seriesVisibility(ALL_ON, 'line', true).backfill).toBe(true);
  });

  it('최고/최저 토글이 최고·최저 두 줄을 함께 켜고 끈다(기본 꺼짐)', () => {
    expect(seriesVisibility(DEFAULT_TOGGLES, 'candle', false)).toMatchObject({ high: false, low: false });
    expect(seriesVisibility(ALL_ON, 'candle', false)).toMatchObject({ high: true, low: true });
  });

  it('P30·P50·P80 은 각 토글을 따르고 진입·정리 음영은 P30·P80 토글을 따른다', () => {
    const v = seriesVisibility({ ...ALL_ON, entry: false, mid: true, exit: true }, 'candle', true);
    expect(v).toMatchObject({ entry: false, mid: true, exit: true, entryZone: false, exitZone: true });
    const w = seriesVisibility({ ...ALL_ON, mid: false, exit: false }, 'candle', true);
    expect(w).toMatchObject({ entry: true, mid: false, exit: false, entryZone: true, exitZone: false });
  });

  it('내 진입 김프는 진입 값이 없으면 토글과 무관하게 숨긴다', () => {
    expect(seriesVisibility(ALL_ON, 'candle', false).mine).toBe(false);
    expect(seriesVisibility(ALL_ON, 'candle', true).mine).toBe(true);
    expect(seriesVisibility({ ...ALL_ON, mine: false }, 'candle', true).mine).toBe(false);
  });
});
