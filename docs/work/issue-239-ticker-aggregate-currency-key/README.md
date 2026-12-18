# issue-239-ticker-aggregate-currency-key

ticker 분·시·일 집계의 unique key에 currency를 넣고(V35), upsert와 캐시 miss 조회가 currency identity를 지키도록 고친 작업(#239).

- [design.md](design.md) — 결정 D1~D6과 근거
- [plan.md](plan.md) — 태스크별 결정
- [dod.md](dod.md) — 완료 기준 4개와 증거
- [understanding.md](understanding.md) — 개발자 이해문서
