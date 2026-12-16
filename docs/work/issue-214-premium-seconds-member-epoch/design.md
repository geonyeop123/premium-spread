# #214 premium seconds member에 관측 epoch 추가 · premium history ZSet 제거

- 이슈: https://github.com/geonyeop123/premium-spread/issues/214 (상위 #210 wave 1)
- 트랙: **L** — 근거: `modules:redis`·`domain`·`infrastructure:common`·`infrastructure:batch`·`apps:batch` 5개 모듈에 걸친다.
  로직 자체는 member 포맷 1곳과 미사용 경로 삭제다.

## 문제

`premium:{korea}:{foreign}:{symbol}:seconds` ZSet member가 `rate:koreaPrice:foreignPrice:fxRate`라 관측 시각이
member에 없다. `TimeSeriesCacheSupport.add`는 같은 score만 지우고 `ZADD`하므로, 5분 안에 같은 값이 다시 오면
새 entry가 생기지 않고 기존 member의 score만 옮겨진다. X→Y→X가 오면 ZSet에는 Y, X 두 건만 남고, 분봉
집계(`aggregateSecondsData`)의 open·count·avg가 틀린 채 `premium_minute`과 Redis minutes에 저장된다.

## 결정

| # | 결정 | 근거 |
|---|---|---|
| D1 | seconds member를 `{epochMs}:{rate}:{koreaPrice}:{foreignPrice}:{fxRate}`로 쓴다. `epochMs`는 `snapshot.observedAt`이고 score와 같은 값이다 | 이슈 "정해진 것". ticker seconds(`{epochMs}:{price}`)와 같은 방식 |
| D2 | 쓰기는 계속 `TimeSeriesCacheSupport.add`(같은 score 삭제 후 ZADD)를 쓴다 | 같은 `observedAt`이 다시 저장되면(ticker가 갱신되지 않은 채 Job이 돈 경우) 한 건으로 남아야 count가 부풀지 않는다. 지금 동작 그대로다 |
| D3 | reader(`parseSeconds`)는 segment 수로 형식을 가른다. 4개 = 옛 형식(`rate:korea:foreign:fx`), 5개 = 새 형식(첫 segment가 `Long`인 epoch, 나머지 4개가 숫자). 그 밖은 corrupt. 시각은 두 형식 모두 score에서 읽는다 | 옛 형식 member는 배포 직후 TTL(5분) 동안 남는다. 둘 다 숫자 segment라 4·5개가 섞일 여지가 없다. member epoch와 score 일치 검사는 ticker reader와 맞춰 하지 않는다 |
| D4 | 옛 형식(4 segment) 분기에 "#214 배포 후 `RedisTtl.SECONDS_DATA`(5분)가 지나면 삭제 가능" 주석을 달고 runbook에도 적는다 | 이슈 "정해진 것" |
| D5 | premium history 쓰기·읽기를 모두 지운다: `PremiumRealtimeJob`의 `saveHistory` 호출, `PremiumRealtimeWritePort.saveHistory`, `PremiumCacheService.saveHistory`, `PremiumCacheWriter.saveHistory`·`saveHistoryAfterCommit`, `PremiumCacheReader.findAllArchived`·`getBtcHistory`와 그 private helper·`PremiumHistoryEntry`·`premium_history` metric 이름, `RedisKeyGenerator.premiumHistoryKey`·`premiumV2HistoryKey`, `RedisTtl.PREMIUM_HISTORY` | 이슈 "정해진 것". 운영에서 읽는 곳이 없는데 tick마다 Redis를 4회 왕복했다. API `/history`는 DB를 읽는다(`PremiumController.findAllArchived` → `premiumFacade.findByPeriod`) |
| D6 | 이미 Redis에 있는 history key는 지우지 않는다. 마지막 쓰기 뒤 TTL 1시간이 지나면 사라진다 | 손으로 지울 이유가 없고, 로컬 Redis에 쓰지 않는다는 작업 제약과도 맞다 |
| D7 | minutes·hours·days 포맷과 집계 Job은 바꾸지 않는다 | #195 백필이 minutes 포맷에 의존한다. 집계 Job은 W1-e 소관 |
| D8 | `docs/runbooks/redis-contract.md`의 seconds 행·history 행·legacy history 줄·옛 형식 삭제 시점을 같은 PR에서 고친다 | `.ai/rules/architecture.md` Persistence와 Cache |

## 롤링·롤백

- premium seconds를 읽는 것은 batch뿐이다(api는 이 key를 읽지 않는다). 상시 batch는 한 프로세스라, 배포 때 옛 batch가
  멈춘 뒤 새 batch가 쓰기를 시작한다. 새 batch는 두 형식을 다 읽으므로 배포 직후 5분 동안 옛 member가 섞여도
  분봉이 끊기지 않는다(통합 테스트로 확인).
- **롤백**(새→옛 batch)하면 옛 reader는 5-segment member를 corrupt로 보고 해당 구간 seconds 전체를 버린다.
  롤백 직후 최대 5분 동안 분봉 집계가 비거나 summary 1m·10m가 없을 수 있다. 옛 코드는 이미 배포돼 있어 이
  PR로 막을 수 없으므로 runbook에 적는다.

## 영향 밖

- ticker seconds, premium current Hash, summary Hash, aggregation ZSet: 변경 없음.
- `PremiumPorts.kt`의 `PremiumWritePort`(W2-1), 그 밖의 미사용 Redis key·Redisson(W2-4)은 건드리지 않는다.
