'use client';

import { Moon, Sun } from 'lucide-react';
import { Button } from '@/components/ui/button';
import { toggleTheme } from '@/lib/theme';
import { useTheme } from '@/lib/useTheme';

/** 헤더 테마 토글. 지금 테마의 반대 모드로 바꾼다. */
export function ThemeToggle() {
  const theme = useTheme();
  const label = theme === 'dark' ? '라이트 모드로 전환' : '다크 모드로 전환';

  return (
    <Button variant="ghost" size="icon-sm" aria-label={label} title={label} onClick={() => toggleTheme()}>
      {theme === 'dark' ? <Sun className="size-4" /> : <Moon className="size-4" />}
    </Button>
  );
}
