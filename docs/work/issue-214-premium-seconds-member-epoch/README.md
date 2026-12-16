# issue-214-premium-seconds-member-epoch

premium seconds ZSet member 에 관측 epoch ms 를 붙여 같은 값 재관측이 덮어써지지 않게 하고, 쓰지 않던 premium history ZSet 을 제거한 작업(#214).

- [design.md](design.md) — 결정과 롤링·롤백
- [plan.md](plan.md) — 태스크 계획
- [dod.md](dod.md) — 완료 기준과 증거
- [understanding.md](understanding.md) — 개발자 이해문서
