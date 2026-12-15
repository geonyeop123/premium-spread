import type { NextConfig } from "next";

const nextConfig: NextConfig = {
  output: 'standalone',
  async rewrites() {
    return [
      {
        source: '/api/:path*',
        destination: 'http://localhost:8080/api/:path*',
      },
    ];
  },
  // 화면 개편(#196)으로 없앤 옛 화면 주소를 새 화면으로 보낸다(#202 design D4). 307(임시) — 308 은 브라우저가 영구 캐시해
  // 나중에 같은 경로를 다시 쓰기 어렵다. `:path*` 는 `/trackings` 자체도 맞는다. 쿼리는 Next 가 그대로 넘긴다.
  async redirects() {
    return [
      { source: '/box', destination: '/', permanent: false },
      { source: '/pnl', destination: '/stats/history', permanent: false },
      { source: '/trackings/:path*', destination: '/stats', permanent: false },
    ];
  },
};

export default nextConfig;
