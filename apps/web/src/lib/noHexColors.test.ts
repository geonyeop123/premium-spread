import { describe, it, expect } from 'vitest';
import { readdirSync, readFileSync, statSync } from 'node:fs';
import path from 'node:path';

/**
 * 컴포넌트·라이브러리 코드의 hex 색 직기입을 막는다(design D8·I14).
 * 색은 globals.css 토큰으로만 정의하고 코드는 토큰(CSS 변수·Tailwind 클래스)으로 쓴다.
 */
const HEX_COLOR = /#(?:[0-9a-fA-F]{8}|[0-9a-fA-F]{6}|[0-9a-fA-F]{3,4})(?![0-9a-zA-Z_-])/g;
// 색은 코드에서 항상 문자열(따옴표·백틱)로 들어간다. 주석·본문의 "#173" 같은 이슈 번호는 문자열 밖이라 보지 않는다.
const STRING_LITERAL = /'(?:\\.|[^'\\\n])*'|"(?:\\.|[^"\\\n])*"|`(?:\\.|[^`\\])*`/g;

function findHexColors(text: string): string[] {
  return (text.match(STRING_LITERAL) ?? []).flatMap((literal) => literal.match(HEX_COLOR) ?? []);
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

describe('hex 색 직기입 금지', () => {
  it('검사 함수는 위반 표본을 잡고 정상 표본은 통과시킨다', () => {
    expect(findHexColors("color: '#2563eb'")).toEqual(['#2563eb']);
    expect(findHexColors("{ color: '#eee' }")).toEqual(['#eee']);
    expect(findHexColors("'#ffffff80'")).toEqual(['#ffffff80']);
    expect(findHexColors("'#abcd'")).toEqual(['#abcd']);
    expect(findHexColors('<path fill="#0f0" />')).toEqual(['#0f0']);
    expect(findHexColors('const css = `\n  border: 1px solid #c0ffee;\n`;')).toEqual(['#c0ffee']);

    expect(findHexColors("'var(--chart-premium)'")).toEqual([]);
    expect(findHexColors("href='#main'")).toEqual([]);
    expect(findHexColors('issue #173')).toEqual([]);
  });

  it('src 의 ts·tsx(테스트 제외)에 hex 색이 없다', () => {
    const files = sourceFiles(SRC);
    expect(files.length).toBeGreaterThan(10);

    const violations = files.flatMap((file) =>
      findHexColors(readFileSync(file, 'utf8')).map((hex) => `${path.relative(SRC, file)}: ${hex}`),
    );

    expect(violations).toEqual([]);
  });
});
