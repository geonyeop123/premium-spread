import { describe, it, expect, beforeEach } from 'vitest';
import {
  THEME_INIT_SCRIPT,
  THEME_STORAGE_KEY,
  applyTheme,
  currentTheme,
  resolveTheme,
  toggleTheme,
} from './theme';

function runInitScript() {
  new Function(THEME_INIT_SCRIPT)();
}

describe('theme', () => {
  const root = document.documentElement;

  beforeEach(() => {
    localStorage.clear();
    root.className = '';
    root.style.colorScheme = '';
  });

  it('저장값이 없거나 알 수 없는 값이면 다크다', () => {
    expect(resolveTheme(null)).toBe('dark');
    expect(resolveTheme('garbage')).toBe('dark');
    expect(resolveTheme('dark')).toBe('dark');
    expect(resolveTheme('light')).toBe('light');
  });

  it('첫 그림 스크립트는 저장값이 없으면 dark 클래스를 단다', () => {
    runInitScript();
    expect(root.classList.contains('dark')).toBe(true);
  });

  it('첫 그림 스크립트는 저장값 light 면 dark 클래스를 떼어 둔다', () => {
    root.classList.add('dark');
    localStorage.setItem(THEME_STORAGE_KEY, 'light');
    runInitScript();
    expect(root.classList.contains('dark')).toBe(false);
  });

  it('applyTheme 은 클래스와 저장값을 함께 바꾼다', () => {
    applyTheme('light');
    expect(root.classList.contains('dark')).toBe(false);
    expect(localStorage.getItem(THEME_STORAGE_KEY)).toBe('light');
    applyTheme('dark');
    expect(root.classList.contains('dark')).toBe(true);
    expect(localStorage.getItem(THEME_STORAGE_KEY)).toBe('dark');
  });

  it('toggleTheme 은 현재 클래스 기준으로 뒤집는다', () => {
    root.classList.add('dark');
    expect(currentTheme()).toBe('dark');
    expect(toggleTheme()).toBe('light');
    expect(currentTheme()).toBe('light');
    expect(toggleTheme()).toBe('dark');
  });
});
