# web

Premium Spread 화면이다. Next.js(App Router) 앱이며 대시보드(`/`), 거래통계(`/stats`), 손익 장부(`/stats/history`), 로그인(`/login`)·가입(`/register`) 화면을 그린다.

## 실행

Node 버전은 `package.json` `engines.node`를 따른다(24.x).

```bash
npm ci
npm run dev    # http://localhost:3000
npm run lint
npm test       # vitest
npm run build  # 프로덕션 빌드(standalone)
```

## API 연결

화면은 API를 같은 출처의 `/api/...`로 부른다. `next.config.ts`의 rewrite가 `/api/:path*`를 `http://localhost:8080/api/:path*`로
넘기므로, 개발 중에는 API 서버(8080)를 함께 띄운다. 옛 화면 주소(`/box`, `/pnl`, `/trackings/*`)는 같은 파일의 redirect가
새 화면으로 보낸다.

## 배포

`next.config.ts`가 `output: 'standalone'`이라 `npm run build`가 `.next/standalone`에 `server.js`와 필요한 의존성만 묶는다.
`Dockerfile`은 저장소 루트를 컨텍스트로 이 산출물과 `.next/static`만 런타임 이미지에 복사하고 `node server.js`(3000)로 띄운다.

```bash
docker build -f apps/web/Dockerfile .   # 저장소 루트에서
```

이미지 태그와 CI 빌드는 [`docs/runbooks/deployment.md`](../../docs/runbooks/deployment.md)가 정본이다.

## 의존성 overrides 정책

`package.json`에는 주석을 쓸 수 없어 `overrides` 정책은 저장소 runbook에 둔다.

- 정본: [`docs/runbooks/deployment.md`](../../docs/runbooks/deployment.md)의 "apps/web 의존성 갱신 (Dependabot)" 절
- 현재 `overrides`는 없다. #97에서 14개를 모두 제거했고, 항목별 판정은 [`docs/work/issue-97-web-npm-overrides/design.md`](../../docs/work/issue-97-web-npm-overrides/design.md) §3에 있다
- `overrides`를 다시 넣을 때는 같은 PR에서 runbook의 overrides 표에 행을 추가한다
