# web access token 만료 뒤 401 재발급·재시도 (#211)

web `apiClient`가 401을 받으면 refresh 후 원 요청을 한 번 다시 보내고, 세션 복원은 401일 때만 로그아웃한다.
refresh·로그인·로그아웃은 탭 안 순서 큐와 Web Locks로 줄 세운다. 백엔드 변경은 없다.

## 문서

- [설계](design.md) — 결정 D1~D12, 남는 위험, 스펙·코드 리뷰 판정
- [구현 계획](plan.md) — 태스크·시그니처·테스트 이름
- [완료 기준](dod.md) — 수용기준 AC1~AC16, 증거 로그, 판정
- [개발자 이해문서](understanding.md) — 배경·흐름도·결정·함정
- [화면 확인 증거](evidence/) — Playwright 스크린샷·mock api 요청 로그
