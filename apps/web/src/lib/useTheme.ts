'use client';

import { useSyncExternalStore } from 'react';
import { THEME_CHANGE_EVENT, currentTheme, type Theme } from './theme';

function subscribe(onChange: () => void): () => void {
  // applyTheme 이 보내는 이벤트(동기) + 다른 경로로 <html class> 가 바뀌는 경우(MutationObserver)
  window.addEventListener(THEME_CHANGE_EVENT, onChange);
  const observer = new MutationObserver(onChange);
  observer.observe(document.documentElement, { attributes: true, attributeFilter: ['class'] });
  return () => {
    window.removeEventListener(THEME_CHANGE_EVENT, onChange);
    observer.disconnect();
  };
}

/** 지금 `<html>` 에 적용된 테마. 서버 렌더와 첫 hydration 은 다크(SSR 기본)로 본다. */
export function useTheme(): Theme {
  return useSyncExternalStore(subscribe, () => currentTheme(), () => 'dark');
}
