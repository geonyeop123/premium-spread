# cache·redis 정리: 미사용 Redisson·락·key·reader 제거와 옛 포맷 분기 정리 (issue #221)

쓰지 않는 Redisson·분산락·Redis key·cache reader/writer를 지우고, #214가 남긴 premium·ticker seconds 옛 포맷 분기와
v2 metadata 합성·legacy 이중 계수를 정리한다. ticker 시계열 key에 quote를 붙이고 시계열 쓰기를 Lua로 원자화한다.

## 문서

- [설계](design.md) — 삭제 목록(§1·§2), D1 quote key·이행, D2 Lua 원자화, D3·D4
- [실행 계획](plan.md) — T1~T7
- [완료 기준 계약서](dod.md) — AC1~AC11과 증거 로그
- [개발자 이해문서](understanding.md) — 배경·결정·함정·후속
- 이슈: #221 (상위 #210 wave 2, 선행 #214)
