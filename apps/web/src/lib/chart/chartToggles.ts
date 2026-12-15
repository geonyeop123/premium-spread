/**
 * 박스 차트 표시 토글 칩(#199 D1·D2). 김프 · P30 · P50 · P80 · 최고/최저 · 내 진입 김프 · 환율.
 * 선택은 localStorage 에 두고 다음 방문에도 쓴다. 저장소가 없거나 깨졌거나 막혀도 기본값으로 그린다.
 */
export const TOGGLE_KEYS = ['premium', 'entry', 'mid', 'exit', 'extreme', 'mine', 'fx'] as const;
export type ToggleKey = (typeof TOGGLE_KEYS)[number];
export type Toggles = Record<ToggleKey, boolean>;

/** 김프를 봉으로 그릴지 선으로 그릴지(기본 봉). 저장하지 않는다 */
export type ChartStyle = 'candle' | 'line';

export const TOGGLES_STORAGE_KEY = 'premium-spread.box-chart.toggles.v1';

/** 최고/최저만 기본 꺼짐 — 켜면 축이 30일 최고·최저까지 넓어져 김프 움직임이 납작해진다 */
export const DEFAULT_TOGGLES: Readonly<Toggles> = {
  premium: true,
  entry: true,
  mid: true,
  exit: true,
  extreme: false,
  mine: true,
  fx: true,
};

/** 저장값 해석. JSON 객체가 아니면 기본값, 키별로 boolean 이 아니면 그 키만 기본값, 모르는 키는 버린다. */
export function parseToggles(raw: string | null): Toggles {
  const toggles = { ...DEFAULT_TOGGLES };
  if (raw == null) return toggles;
  let parsed: unknown;
  try {
    parsed = JSON.parse(raw);
  } catch {
    return toggles;
  }
  if (parsed == null || typeof parsed !== 'object' || Array.isArray(parsed)) return toggles;
  const record = parsed as Record<string, unknown>;
  for (const key of TOGGLE_KEYS) {
    if (typeof record[key] === 'boolean') toggles[key] = record[key];
  }
  return toggles;
}

/** 저장소 접근이 던지면(사생활 모드·차단) 기본값. */
export function loadToggles(storage: Pick<Storage, 'getItem'> | null | undefined): Toggles {
  try {
    return parseToggles(storage?.getItem(TOGGLES_STORAGE_KEY) ?? null);
  } catch {
    return { ...DEFAULT_TOGGLES };
  }
}

/** 쓰기 실패(용량 초과·차단)는 삼킨다 — 이번 방문의 화면은 그대로 동작한다. */
export function saveToggles(storage: Pick<Storage, 'setItem'> | null | undefined, toggles: Toggles): void {
  try {
    storage?.setItem(TOGGLES_STORAGE_KEY, JSON.stringify(toggles));
  } catch {
    // 저장만 못 했다
  }
}

export interface SeriesVisibility {
  premiumLine: boolean;
  premiumCandle: boolean;
  entry: boolean;
  mid: boolean;
  exit: boolean;
  high: boolean;
  low: boolean;
  mine: boolean;
  /** 진입(P30 아래)·정리(P80 위) 음영 */
  entryZone: boolean;
  exitZone: boolean;
  /** 백필 구간 배경·라벨 */
  backfill: boolean;
}

/**
 * 계열별 표시 여부(#199 D2). 숨긴 계열은 lightweight-charts 가 가격 축 자동 범위에서도 빼므로 "꺼진 선은 축 범위에서 빠진다"는
 * 이 값 하나로 된다. 내 진입 김프는 진입 값이 있을 때만 보인다.
 */
export function seriesVisibility(toggles: Toggles, style: ChartStyle, hasEntry: boolean): SeriesVisibility {
  return {
    premiumLine: toggles.premium && style === 'line',
    premiumCandle: toggles.premium && style === 'candle',
    entry: toggles.entry,
    mid: toggles.mid,
    exit: toggles.exit,
    high: toggles.extreme,
    low: toggles.extreme,
    mine: toggles.mine && hasEntry,
    entryZone: toggles.entry,
    exitZone: toggles.exit,
    backfill: toggles.premium,
  };
}
