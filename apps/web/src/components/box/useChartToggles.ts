'use client';

import { useEffect, useState } from 'react';
import { DEFAULT_TOGGLES, loadToggles, saveToggles, type ToggleKey, type Toggles } from '@/lib/chart/chartToggles';

/** 브라우저 저장소. 접근 자체가 던지는 환경(차단된 쿠키·저장소)에서는 없다고 본다 */
function browserStorage(): Storage | null {
  try {
    return window.localStorage;
  } catch {
    return null;
  }
}

/** 박스 차트 표시 토글(#199 D1). 바꿀 때마다 저장소에 남긴다 */
export function useChartToggles() {
  /** 서버 렌더·첫 렌더는 기본값, 마운트 뒤 저장값(하이드레이션 불일치 방지, #199 D1) */
  const [toggles, setToggles] = useState<Toggles>(() => ({ ...DEFAULT_TOGGLES }));

  useEffect(() => {
    // 마운트 뒤 저장값을 한 번 읽는다 — 서버 렌더에는 저장소가 없어 첫 렌더는 기본값이어야 하이드레이션이 맞는다
    // eslint-disable-next-line react-hooks/set-state-in-effect -- 외부 저장소(localStorage) 동기화, 마운트 1회
    setToggles(loadToggles(browserStorage()));
  }, []);

  const toggle = (key: ToggleKey) => {
    const next = { ...toggles, [key]: !toggles[key] };
    setToggles(next);
    saveToggles(browserStorage(), next);
  };

  return { toggles, toggle };
}
