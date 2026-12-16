# batch Job 실행 정책·테스트 전용 경로 제거·중복 통합 (issue #220)

Job 실패 알림을 같은 원인 10분 억제 + 복구(RECOVERED) 알림으로 바꾸고, 업무 zone·lock 기본값을 한 곳에서 주입한다.
테스트에서만 쓰던 운영 경로(`MarketTickerStream`·`start(sink)` 등)를 지우고, isCancellation·WebSocket client·MutableClock
같은 중복을 한 벌로 모은다.

## 문서

- [설계](design.md) — D1~D18 결정과 삭제 목록
- [실행 계획](plan.md) — T1~T7, W, I, T10
- [완료 기준 계약서](dod.md) — AC1~AC12, 변경 요청 1건, 증거 로그
- [개발자 이해문서](understanding.md) — 배경·결정·함정·후속
- [실행 기록](run.json) — feature-track 실행 지표
- 이슈: #220 (상위 #210)
