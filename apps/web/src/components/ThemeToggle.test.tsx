import { describe, it, expect, beforeEach } from 'vitest';
import { fireEvent, render, screen } from '@testing-library/react';
import { ThemeToggle } from './ThemeToggle';
import { THEME_STORAGE_KEY } from '@/lib/theme';

describe('ThemeToggle', () => {
  const root = document.documentElement;

  beforeEach(() => {
    localStorage.clear();
    root.className = 'dark';
  });

  it('클릭하면 다크와 라이트를 오가며 html class 와 저장값을 바꾼다', () => {
    render(<ThemeToggle />);

    fireEvent.click(screen.getByRole('button', { name: '라이트 모드로 전환' }));
    expect(root.classList.contains('dark')).toBe(false);
    expect(localStorage.getItem(THEME_STORAGE_KEY)).toBe('light');

    fireEvent.click(screen.getByRole('button', { name: '다크 모드로 전환' }));
    expect(root.classList.contains('dark')).toBe(true);
    expect(localStorage.getItem(THEME_STORAGE_KEY)).toBe('dark');
  });
});
