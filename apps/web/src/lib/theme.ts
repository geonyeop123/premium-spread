/**
 * 테마 (design D7·I1·I2). 다크가 기본이고 헤더 토글로 라이트를 고른다.
 * 선택은 localStorage `ps-theme` 에 남기고, 저장값이 없거나 알 수 없으면 다크다(시스템 설정은 보지 않는다).
 */

export type Theme = 'dark' | 'light';

export const THEME_STORAGE_KEY = 'ps-theme';

/** applyTheme 이 테마를 바꾼 뒤 window 에 보내는 이벤트 이름. */
export const THEME_CHANGE_EVENT = 'ps-theme-change';

export function resolveTheme(stored: string | null): Theme {
  return stored === 'light' ? 'light' : 'dark';
}

function defaultRoot(): HTMLElement {
  return document.documentElement;
}

function defaultStorage(): Storage | null {
  try {
    return window.localStorage;
  } catch {
    return null;
  }
}

export function currentTheme(root: HTMLElement = defaultRoot()): Theme {
  return root.classList.contains('dark') ? 'dark' : 'light';
}

export function applyTheme(
  theme: Theme,
  root: HTMLElement = defaultRoot(),
  storage: Storage | null = defaultStorage(),
): void {
  root.classList.toggle('dark', theme === 'dark');
  root.style.colorScheme = theme;
  try {
    storage?.setItem(THEME_STORAGE_KEY, theme);
  } catch {
    // 저장 실패(사생활 모드 등)는 이번 화면에만 적용하고 넘어간다
  }
  if (typeof window !== 'undefined') window.dispatchEvent(new Event(THEME_CHANGE_EVENT));
}

export function toggleTheme(
  root: HTMLElement = defaultRoot(),
  storage: Storage | null = defaultStorage(),
): Theme {
  const next: Theme = currentTheme(root) === 'dark' ? 'light' : 'dark';
  applyTheme(next, root, storage);
  return next;
}

/**
 * 첫 그림 전에 `<head>` 에서 도는 인라인 스크립트. hydration 전에 클래스를 맞춰 깜빡임을 막는다.
 * 규칙은 resolveTheme 와 같다(테스트가 이 문자열을 실행해 확인한다).
 */
export const THEME_INIT_SCRIPT = `(function(){var t='dark';try{if(localStorage.getItem('${THEME_STORAGE_KEY}')==='light')t='light'}catch(e){}var r=document.documentElement;r.classList.toggle('dark',t==='dark');r.style.colorScheme=t})();`;
