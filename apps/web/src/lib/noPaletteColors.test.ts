import { describe, it, expect } from 'vitest';
import { readdirSync, readFileSync, statSync } from 'node:fs';
import path from 'node:path';

/**
 * Tailwind 기본 팔레트 색 클래스(`text-red-500`, `bg-green-100` …) 직기입을 막는다(design D8·D21·D22).
 * 색은 globals.css 토큰(`text-up`, `text-destructive`, `bg-status-ok` …)으로만 쓴다.
 * hex 직기입은 noHexColors.test.ts 가 따로 본다.
 */
const PALETTE =
  'red|orange|amber|yellow|lime|green|emerald|teal|cyan|sky|blue|indigo|violet|purple|fuchsia|pink|rose|slate|gray|zinc|neutral|stone';
const PALETTE_CLASS = new RegExp(
  `(?<![\\w-])(?:[a-z-]+:)*(?:text|bg|border|ring|outline|fill|stroke|from|via|to|decoration|divide|accent|caret|shadow)-(?:${PALETTE})-\\d{2,3}(?:/\\d+)?(?![\\w-])`,
  'g',
);

function findPaletteClasses(text: string): string[] {
  return text.match(PALETTE_CLASS) ?? [];
}

const SRC = path.resolve(__dirname, '..');

function sourceFiles(dir: string): string[] {
  return readdirSync(dir).flatMap((name) => {
    const full = path.join(dir, name);
    if (statSync(full).isDirectory()) return sourceFiles(full);
    if (!/\.(ts|tsx)$/.test(name) || /\.test\.(ts|tsx)$/.test(name)) return [];
    return [full];
  });
}

describe('Tailwind 기본 팔레트 색 클래스 금지', () => {
  it('검사 함수는 위반 표본을 잡고 토큰 클래스는 통과시킨다', () => {
    expect(findPaletteClasses('className="text-sm text-red-500"')).toEqual(['text-red-500']);
    expect(findPaletteClasses("'bg-green-100 dark:bg-green-900/30'")).toEqual(['bg-green-100', 'dark:bg-green-900/30']);
    expect(findPaletteClasses('`hover:text-gray-600`')).toEqual(['hover:text-gray-600']);

    expect(findPaletteClasses('className="text-up text-down text-destructive bg-status-ok/15"')).toEqual([]);
    expect(findPaletteClasses('className="text-muted-foreground border-border"')).toEqual([]);
    expect(findPaletteClasses('const label = "red-500";')).toEqual([]);
  });

  it('src 의 ts·tsx(테스트 제외)에 팔레트 색 클래스가 없다', () => {
    const files = sourceFiles(SRC);
    expect(files.length).toBeGreaterThan(10);

    const violations = files.flatMap((file) =>
      findPaletteClasses(readFileSync(file, 'utf8')).map((cls) => `${path.relative(SRC, file)}: ${cls}`),
    );

    expect(violations).toEqual([]);
  });
});
