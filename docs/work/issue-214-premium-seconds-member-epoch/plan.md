# 이슈 #214 구현 계획 (결정 수준)

DoD: `dod.md` (FROZEN). 설계: `design.md`. 구현은 메인 세션이 한다(위임 없음 — 태스크 3개, 파일 겹침).

## T1. seconds member에 관측 epoch 추가 (AC1·AC2·AC3·AC4)

- 바꿀 파일: `infrastructure/batch/.../cache/PremiumCacheOperations.kt` (`PremiumSecondsCacheOperationsImpl`)
- 쓰기 `saveToSeconds`: member = `"${observedAt.toEpochMilli()}:${rate}:${koreaPrice}:${foreignPrice}:${fxRate}"`,
  score·TTL·`TimeSeriesCacheSupport.add` 호출은 그대로.
- 읽기 `parseSeconds`: segment 수로 분기.
  - 4개 = 옛 형식. 전부 BigDecimal 이어야 한다. 옛 분기 위에 "#214 배포 후 SECONDS_DATA(5분)가 지나면 삭제 가능" 주석.
  - 5개 = 새 형식. 첫 segment `toLongOrNull()` 이 score(`toLong()`)와 같아야 하고, 나머지 4개가 BigDecimal.
  - 그 밖, value null, score null → corrupt(범위 전체 버림, CORRUPT 기록).
  - timestamp 는 score 에서 읽는다. rate=숫자 segment[0], fxRate=숫자 segment[3].
- 테스트
  - `PremiumCacheOperationsBranchTest`
    - `seconds save writes pair aware key payload timestamp and ttl`: 기대 member 를 `"${from.toEpochMilli()}:1.25:100:90:1400"` 로 바꾼다.
    - 신규 `seconds new format member with epoch is parsed with score timestamp` (5 segment 정상 HIT).
    - 신규 `seconds new format corrupt members are rejected atomically` — (a) epoch 비정수 (b) epoch≠score (c) trailing 비숫자 (d) segment 6개 (e) score null 각각 빈 결과·CORRUPT 1회·HIT 0회 (AC4).
  - 신규 `apps/batch/src/integrationTest/.../cache/PremiumSecondsCacheIntegrationTest` (`BatchIntegrationTestBase` + `FixedClockTestConfig`, 시각은 고정 Clock 근처라 retention 에 안 지워진다)
    - `같은 값이 다른 시각에 다시 관측되면 seconds 3건과 분봉 open·count·avg가 모두 반영된다` (AC1)
    - `옛 형식과 새 형식 member가 섞여 있어도 score 순서로 모두 읽는다` (AC2) — 옛 형식은 `redisTemplate.opsForZSet().add` 로 직접 seed
    - `같은 관측 시각에 다른 값이 두 번 저장되면 뒤의 값 1건만 남는다` (AC3)
- 검증: `./gradlew :infrastructure:batch:test --tests '*PremiumCacheOperationsBranchTest'`,
  `./gradlew :apps:batch:integrationTest --tests 'io.premiumspread.cache.PremiumSecondsCacheIntegrationTest'`

## T2. premium history ZSet 제거 (AC5·AC6)

- 바꿀 파일
  - `domain/.../premium/PremiumPorts.kt`: `PremiumRealtimeWritePort.saveHistory` 삭제, KDoc 에서 history 제거
  - `apps/batch/.../job/premium/PremiumRealtimeJob.kt`: `runCatching { saveHistory }` 블록 삭제
  - `infrastructure/batch/.../cache/PremiumCacheService.kt`: `saveHistory` override 삭제
  - `infrastructure/common/.../cache/premium/PremiumCacheWriter.kt`: `saveHistory`, `saveHistoryAfterCommit` 삭제(쓰이지 않게 된 의존도 정리)
  - `infrastructure/common/.../cache/premium/PremiumCacheReader.kt`: `PremiumHistoryEntry`, `findAllArchived` 2개, `getBtcHistory` 와 history 전용 private 함수·상수 삭제
  - `modules/redis/.../RedisKeyGenerator.kt`: `premiumHistoryKey`, `premiumV2HistoryKey` 삭제. `RedisTtl.kt`: `PREMIUM_HISTORY` 삭제
- 테스트
  - 기존 테스트 정리: `RedisKeyGeneratorTest`(history key 단언), `PremiumRealtimeJobTest`(saveHistory verify), `PremiumCacheCutoverTest`(history 2건)
  - `PremiumSchedulerE2ETest`: seconds 테스트를 5 segment·`parts[0] == score` 로, history 테스트를 `hasKey(premium:bithumb:binance:btc:history) == false` 로 (AC5)
  - 신규 `infrastructure/batch/src/test/.../cache/PremiumRedisContractTest` (Java reflection, kotlin-reflect 불필요) (AC6)
    - `history key 와 TTL 정의가 없다`, `history 쓰기·읽기 메서드가 없다`
- 검증: 바꾼 모듈 `test`, `:apps:batch:integrationTest --tests '*PremiumSchedulerE2ETest'`

## T3. runbook 갱신과 대조 테스트 (AC7)

- `docs/runbooks/redis-contract.md`: history 행·legacy history 줄 삭제, seconds 행 member 를 `{epochMs}:rate:koreaPrice:foreignPrice:fxRate`,
  옛 형식 읽기 분기 삭제 시점, 롤백 절차(새 batch 정지 → `premium:bithumb:binance:btc:seconds` 등 운영 pair 의 실제 key `DEL` → 옛 batch 기동, 빠진 분봉은 #195 백필).
- `PremiumRedisContractTest` 에 `runbook seconds 행과 history 부재와 롤백 절차가 코드와 맞다` 추가 —
  runbook 을 읽어 단언하고, `saveToSeconds` 가 실제로 넘긴 member 의 segment 수가 문서 형식의 segment 수(5)와 같은지 대조.
- 검증: `./gradlew :infrastructure:batch:test --tests '*PremiumRedisContractTest'`, `bash docs/check-documentation.sh`

## 최종

전체 1회: `./gradlew test architectureTest :infrastructure:common:integrationTest :apps:batch:integrationTest --offline --no-daemon` (AC8), ktlint·detekt (quality-gate.yml 명령).
