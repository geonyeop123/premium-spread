import { describe, it, expect } from 'vitest';
import { getPathMatch } from 'next/dist/shared/lib/router/utils/path-match';
import nextConfig from '../../next.config';

/** 경로가 걸리는 첫 redirect(Next 와 같은 순서·매처). 없으면 null */
async function redirectOf(pathname: string) {
  const redirects = await nextConfig.redirects!();
  return redirects.find((r) => getPathMatch(r.source, { removeUnnamedParams: true, strict: true })(pathname)) ?? null;
}

describe('옛 주소 이동 (#202 AC4)', () => {
  it.each([
    ['/box', '/'],
    ['/pnl', '/stats/history'],
    ['/trackings', '/stats'],
    ['/trackings/1', '/stats'],
  ])('%s 는 %s 로 임시 이동(307)한다', async (from, to) => {
    expect(await redirectOf(from)).toMatchObject({ destination: to, permanent: false });
  });

  it.each(['/', '/stats', '/stats/history', '/boxes'])('%s 는 이동하지 않는다', async (path) => {
    expect(await redirectOf(path)).toBeNull();
  });
});
