# 실계정 열린 포지션 실시간 조회 API와 손익·비용 분해 저장 (issue #198)

batch PnL 모니터가 HOLDING 관측과 함께 거래소별 손익·비용 분해를 V34 테이블에 저장하고,
api 가 owner 전용 `GET /api/v1/account-pnl/live`·`/live/series` 로 화면(#201)이 쓸 값을 한 스냅샷으로 낸다.

## 문서

- [설계](design.md) — 결정 D1~D7, 응답 계약(D7), codex 스펙 리뷰
- [실행 계획](plan.md) — T1~T7
- [완료 기준 계약서](dod.md) — 수용기준 AC1~AC12와 증거 로그
- [개발자 이해문서](understanding.md) — 배경·결정·함정·후속
- [실행 기록](run.json)
- 이슈: #198 (상위 #196, 화면 #201)
