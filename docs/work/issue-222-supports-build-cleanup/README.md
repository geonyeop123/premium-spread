# issue-222-supports-build-cleanup

이슈 #222 작업이다. 쓰지 않는 metric·health·logger를 지웠다. 텍스트 로그의 stack trace에 마스킹을 적용했고, readiness는 앱 이름을 검증한다. 테스트 JVM의 기본 timezone을 UTC로 바꿨다. TestIsolation 아키텍처 테스트의 구멍을 막았고 coverage exclusion을 정정했다.

- [design.md](design.md) — 결정과 근거
- [plan.md](plan.md) — 태스크 계획
- [dod.md](dod.md) — 완료 기준과 증거
- [understanding.md](understanding.md) — 개발자 이해문서
- [run.json](run.json) — feature-track 실행 기록
