import { describe, it, expect } from 'vitest';
import nextConfig from '../../next.config';

describe('옛 주소 이동 (#202 AC4)', () => {
  it('/box·/pnl·/trackings(하위 포함)를 새 화면으로 임시 이동(307)시킨다', async () => {
    expect(nextConfig.redirects).toBeTypeOf('function');
    expect(await nextConfig.redirects!()).toEqual([
      { source: '/box', destination: '/', permanent: false },
      { source: '/pnl', destination: '/stats/history', permanent: false },
      { source: '/trackings/:path*', destination: '/stats', permanent: false },
    ]);
  });
});
