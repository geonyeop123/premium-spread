# #195 인프라 정지 구간 김프 시세 자동 백필 — 설계

- 이슈: https://github.com/geonyeop123/premium-spread/issues/195
- 트랙: **L** — 근거: 4개 모듈(domain·infrastructure:common·infrastructure:batch·apps:batch)에 걸치고, 알림 Job 실행 순서(게이트)와 중복 쓰기 방지(insert-if-absent) 로직을 바꾼다.
- Flyway: 새 테이블·컬럼이 필요 없다. 예약 번호 V36은 쓰지 않는다.

## 1. 고정된 사실 (이슈 본문, 사용자 결정)

이 절은 이슈의 "수동 절차에서 확인된 사실"을 구현 단위로 옮긴 것이다. 설계가 바꾸지 않는다.

| # | 사실 | 구현 위치 |
|---|---|---|
| F1 | 원천은 빗썸 KRW-BTC 1분봉, 바이낸스 **선물** BTCUSDT 1분봉, Twelve Data USD/KRW 1min | `PremiumSourceHistoryAdapter` |
| F2 | Twelve Data는 요청당 5000개 한도 → 3일 단위로 나눠 받는다. 주말에도 값이 있다 | 같음 |
| F3 | 분봉 = 시가·고가·저가·종가 같은 시점 쌍 4개로 `PremiumPolicy.calculate`(4자리 HALF_UP). open=시가 쌍, close=종가 쌍, high/low=4개 최대·최소, avg=4개 평균(4자리 HALF_UP), **count=4** | `BackfillMinuteBars` |
| F4 | 빗썸 체결 없는 분은 직전 종가로 평탄 채움. 빗썸 원천이 대부분 비는 구간(점검)은 채우지 않는다 | 같음 (판정 규칙은 D5) |
| F5 | DB `premium_minute` + Redis `premium:bithumb:binance:btc:minutes` 둘 다. Redis는 최근 25시간분만, TTL을 다시 건다 | `PremiumBackfillWriteAdapter` |
| F6 | 놓친 시간봉·일봉(DB + Redis, 일봉 score=KST 자정)과 놓친 날짜의 박스 기준선을 다시 계산한다. 박스는 `PremiumBoxCalculator` 그대로, 이미 있는 박스 행은 덮어쓰지 않는다 | `PremiumBackfillJob` |
| F7 | 구간 끝은 재기동 뒤 첫 실시간 분봉 직전 | `MinuteGaps` |
| F8 | 백필보다 다른 Job이 먼저 돌면 "전일 집계 없음"·"박스 없음" 알림이 나간다 → 순서 설계 | `PremiumBackfillGate` (D3) |

## 2. 흐름

```text
PremiumBackfillScheduler (cron 40초, 매분)
  └ PremiumBackfillJob.run()  ── JobExecutor(lock:premium:backfill)
      1. 점검 주기 판정: 게이트가 열린 뒤에는 scan-interval(10분)마다만 스캔
      2. 분봉 스캔: PremiumAggregationReadPort.read(pair, [now-lookback, 현재 분), MINUTE)
      3. MinuteGaps.find → 양쪽이 실제 분봉으로 막힌 공백 목록 (오래된 것부터)
      4. 공백마다:
         a. PremiumSourceHistoryPort.load(market, gap)  ← 3원천 전부 받거나 예외 (all-or-nothing)
         b. BackfillMinuteBars.build → 분봉 목록 (count=4)
         c. PremiumBackfillWritePort.saveMinutesIfAbsent(DB) → 실제로 넣은 분 목록
            → 넣은 분 중 25시간 이내만 PremiumBackfillWritePort.cacheMinutes(Redis)
         d. 공백이 걸친 시간봉(끝나고 rollup-settle이 지난 것만) → PremiumRollup → PremiumAggregatePort.save(HOUR)
         e. 공백이 걸친 일봉(같은 조건) → PremiumRollup → PremiumAggregatePort.save(DAY)
         f. 공백이 걸친 지난 날짜 중 박스 행이 없는 날 → PremiumBoxCalculator.compute → saveIfAbsent
      5. DB 기준 정합 점검(D7): count=4 분봉이 든 시간봉·일봉·박스·Redis 분봉을 다시 맞춘다
      6. 4·5가 모두 성공하고 rollup-settle 대기로 남은 일이 없으면 게이트를 연다(D3)
```

## 3. 결정

### D1. 트리거 — **열린 결정**

| 안 | 내용 | 장점 | 단점 |
|---|---|---|---|
| **A. 기동 시 + 주기 점검 (추천)** | 매분 40초에 Job을 부른다. 기동 직후에는 첫 실시간 분봉이 나올 때까지 매분 확인하고, 한 번 정리된 뒤에는 10분(`premium-backfill.scan-interval`)마다 스캔한다 | batch는 살아 있고 MySQL·Redis만 멈췄던 경우(재기동 없음)도 잡는다 | 10분마다 7일치 분봉(약 1만 행)을 읽는다 |
| B. 기동 시 1회 | 기동 뒤 첫 성공 정리 1번만 | 가장 단순하다 | batch를 재기동하지 않은 인프라 정지는 놓친다 |
| C. A + 운영자 수동 엔드포인트 | batch에 HTTP 엔드포인트 추가 | 원하는 구간을 바로 채운다 | apps:batch는 지금 web 계층이 없다. 인증·포트 노출까지 새로 생긴다. 이번 범위에서 뺀다 |

### D2. 외부 API 실패·부분 응답 — **열린 결정**

| 안 | 내용 |
|---|---|
| **A. 공백 단위 all-or-nothing + 다음 스캔에서 재시도 (추천)** | 요청 하나마다 재시도(기본 3회, 지수 backoff). 그래도 실패하거나, Twelve Data `status != ok`, 페이지를 끝까지 받지 못하면 그 공백은 **아무것도 쓰지 않는다**. 3원천을 다 받은 뒤에만 쓴다. Job은 `Failure`를 돌려 기존 `BATCH_JOB_FAILED` 알림 경로를 탄다. 실패한 공백은 기억하지 않으므로 다음 스캔(10분 뒤)에 다시 시도한다 |
| B. 받은 만큼 채움 | 원천 하나가 일부만 와도 계산 가능한 분은 쓴다. 빨리 채우지만 공백 안에 구멍이 남고, 다음 스캔이 남은 구멍을 다시 공백으로 본다 |

어느 안이든 "원천에 그 분 데이터가 없는 것"(바이낸스 결측, 빗썸 점검)은 실패가 아니다. 그 분만 건너뛴다(수동 도구와 같다).

### D3. 알림 Job과의 순서 — **열린 결정**

| 안 | 내용 | 장점 | 단점 |
|---|---|---|---|
| **A. 프로세스 안 게이트 (추천)** | `PremiumBackfillGate`는 기동 시 닫혀 있다. 백필 Job의 스캔이 **성공으로 정리**되면(찾은 공백을 모두 처리했고 D7 정합 점검에 남은 일이 없음) 열린다. 원천·쓰기 실패가 있으면 닫힌 채로 다음 실행에서 다시 시도한다. 기동 후 `gate-max-wait`(기본 30분)이 지나면 degraded 모드로 강제로 연다 — warn 로그를 남기고, 그동안의 실패는 Job `Failure`가 기존 `BATCH_JOB_FAILED` 알림으로 이미 운영자에게 알렸다. 닫혀 있는 동안 `OwnerMarketSignalJob`은 **일일 요약·BOX_HOURLY 판정만** 미루고(상태를 바꾸지 않아 열린 뒤 그대로 나간다), `PremiumBoxBaselineJob`은 **마감 뒤 BOX_UNAVAILABLE 알림만** 미룬다(박스 계산 시도는 그대로) | 알림이 거짓 "없음"으로 나가지 않는다. 다른 Job 코드 변경은 게이트 확인 한 줄 | 게이트는 기동 직후만 지킨다. 재기동 없는 인프라 복구 직후에는 다음 스캔(최대 10분)까지 알림이 먼저 나갈 수 있다 |
| B. 백필이 끝날 때까지 스케줄러 전체를 늦춘다 | 모든 Job 시작을 미룬다 | 순서가 확실하다 | 첫 실시간 분봉이 있어야 공백 끝을 알 수 있는데, 실시간 분봉 Job까지 멈추면 끝을 알 수 없다(F7과 충돌) |
| C. 게이트 없음 | 알림이 먼저 나가는 것을 받아들인다 | 변경 없음 | 이슈가 막으려는 거짓 알림이 그대로 나간다 |

### D4. 공백 정의 (F7)

- 스캔 구간은 `[now − lookback, 현재 분 시작)`, lookback 기본 7일(`premium-backfill.lookback`).
- 공백 = 스캔 구간 안에서 **앞뒤 모두 실제 분봉이 있는** 연속 결측 분. 끝은 뒤쪽 첫 분봉 직전이다.
  - 마지막 분봉 뒤의 결측(아직 집계 전인 분, 또는 실시간이 아직 안 나온 기동 직후)은 공백이 아니다. 그래서 기동 직후에는 실시간 분봉이 하나 나올 때까지 공백 끝이 정해지지 않는다.
  - 스캔 구간 시작 쪽이 막혀 있지 않은 결측(정지가 7일보다 길었거나 새 환경)은 채우지 않는다.
- 기동 직후 첫 스캔은 "기동 시각 이후의 분봉"이 하나라도 있어야 정리로 친다. 없으면 `Skipped(awaiting-realtime-minute)`로 끝내고 게이트를 닫아 둔다.
- 한 프로세스 안에서 이미 처리한 공백(채움 완료 또는 원천에 데이터가 없어 0건)은 기억해 다시 받지 않는다. 재기동하면 기억이 사라지므로 채울 수 없는 공백(빗썸 점검)은 재기동마다 한 번 더 받아 본다.

### D5. 빗썸 점검 판정 (F4)

수동 도구는 점검 구간을 사람이 골라 뺐다. 자동화에는 규칙이 필요하다.

- 빗썸 결측이 **연속 `flat-fill-max-minutes`(기본 5)분 이하**면 직전 종가로 평탄 채움한다.
- 그보다 긴 연속 결측은 통째로 채우지 않는다(그 분들은 분봉을 만들지 않는다). BTC/KRW는 정상 시간에 5분 넘게 체결이 끊기지 않는다는 가정이다. 이슈 예시(47분 중 4개)는 결측 연속 구간이 길어 채우지 않는다.
- 직전 종가는 공백 시작 `flat-fill-max-minutes`분 전부터 빗썸을 받아 구한다. 그 안에도 없으면 공백 첫머리 결측은 채우지 않는다.

### D6. 분봉 계산 세부 (F3)

- 환율: 분 `m`에 쓰는 값은 시각 ≤ `m`인 Twelve Data 점 가운데 가장 늦은 값, 없으면 받은 첫 값(수동 도구와 같다). 받은 점이 하나도 없으면 그 공백은 실패(D2)다.
- 김프 4개는 `PremiumPolicy.calculate(빗썸 가격, 바이낸스 가격, 환율).storagePremiumRate`.
- 저장 `fx_rate`는 환율을 4자리 HALF_UP으로 맞춘 값.
- 바이낸스 분봉이 없는 분은 건너뛴다.

### D7. 쓰기 규칙

| 대상 | 방법 | 이유 |
|---|---|---|
| `premium_minute` | **insert-if-absent**(`INSERT IGNORE`, 행마다 결과를 보고 실제로 넣은 분만 돌려준다) | 실시간 분봉을 절대 덮지 않는다. 기존 `saveMinute`는 덮어쓰기(ON DUPLICATE KEY UPDATE)라 새 메서드가 필요하다 |
| Redis 분봉 | DB에 실제로 넣은 분 가운데 `now − 25h` 이후만 기존 `PremiumCacheService.saveAggregation(MINUTES)`로 쓴다(DB-first). 같은 score를 덮어쓰므로 다시 써도 결과가 같다 | 기존 경로가 같은 key·payload(`high:low:open:close:avg:count:fx`)를 쓰고 매번 TTL을 다시 건다. Redis 계약(key·TTL·payload)이 바뀌지 않아 `modules:redis` 변경이 없다 |
| 시간봉·일봉 | 기존 `PremiumAggregatePort.save`(DB upsert + Redis) | 파생값이라 같은 공식으로 다시 계산하면 결과가 정해진다. 행이 이미 있는 경우(원천 수집만 끊겨 일부 분으로 집계된 시간)는 백필 분을 넣어 다시 계산한 값이 맞다. 수동 SQL의 INSERT IGNORE와 다른 점이다 |
| 박스 | `PremiumBoxStore.saveIfAbsent` | 이미 있는 행은 그날 실제로 쓰인 값이다(F6) |

- 시간봉은 끝난 시간 H 가운데 `now ≥ H.to + rollup-settle`(기본 2분)인 것만, 일봉은 끝난 날 D 가운데 `now ≥ D.to + rollup-settle`인 것만 다시 계산한다. 정규 집계 Job은 `H.to + 5초`(일봉은 `D.to + 10초`)에 직전 구간 하나만 한 번 처리하고 lease가 60초라, 이 여유가 지나면 정규 Job이 그 구간을 다시 쓰지 않는다. 그래서 백필이 그 구간의 마지막 쓰기가 된다. 정규 Job이 백필 분봉을 넣는 도중의 Redis를 읽어 부분 값을 썼더라도 백필 재계산이 덮는다. 여유가 안 지난 구간은 다음 스캔의 정합 점검이 계산한다. 그런 구간이 남아 있으면 점검 주기(10분)를 기다리지 않고 다음 실행(매분)에서 다시 스캔한다.
- 일 창은 정규 `PremiumAggregationJob`과 같은 `AggregationWindowPolicy`(`aggregation.zone`, 기본 Asia/Seoul)로 만든다. 그래서 운영 설정에서 일봉 score는 KST 자정이고, zone 설정을 바꾼 배포에서도 정규 일봉과 같은 날짜 경계를 쓴다. 박스는 기존 `BOX_ZONE`(Asia/Seoul)을 그대로 쓴다.
- 시간봉 입력은 `PremiumAggregationReadPort.read(MINUTE)`(DB+Redis 병합), 일봉 입력은 `read(HOUR)`. 공식은 `PremiumCacheOperations.aggregateData`와 같다: high=max, low=min, open=첫 봉, close=마지막 봉, avg=Σ(avg·count)/Σcount 4자리 HALF_UP, count=Σcount, fx=마지막 봉 fx.
- 박스는 공백 시작 다음 날부터 어제까지 중 행이 없는 날만 계산한다. 오늘 박스는 기존 `PremiumBoxBaselineJob`이 계산한다(늦게 들어온 마지막 분도 저장하는 기존 동작).
- **DB 기준 정합 점검 (매 스캔):** 분봉 채움과 따로, 스캔마다 DB 분봉의 count=4 표식에서 다시 할 일을 찾는다. 프로세스 안 기억에 기대지 않으므로 중간 실패나 재기동 뒤에도 다음 스캔이 이어서 고친다.
  1. 시간봉: lookback 안의 끝나고 rollup-settle이 지난 시간 가운데 count=4 분봉이 하나라도 있는 시간에서, 시간봉 행이 없거나 `시간봉.count ≠ Σ분봉.count`이면 다시 계산해 쓴다.
  2. 일봉: 같은 조건의 날 가운데 count=4 분봉이 있는 날에서, 일봉 행이 없거나 `일봉.count ≠ Σ시간봉.count`이면 다시 계산해 쓴다(시간봉을 먼저 고친 뒤).
  3. 박스: lookback 안의 지난 날짜(어제까지) 가운데 count=4 분봉이 그 날의 박스 창에 있고 박스 행이 없는 날을 계산해 `saveIfAbsent`한다.
  4. Redis 분봉: 프로세스의 첫 스캔과, 직전 실행에서 Redis 쓰기가 실패한 뒤의 스캔에서 최근 25시간의 count=4 DB 분봉을 Redis에 다시 쓴다(같은 score 덮어쓰기라 결과가 같다). 첫 스캔이 재기동 전에 끊긴 Redis 쓰기를 메운다.
  - 한 스캔의 순서는 공백 채움(DB → Redis) → 1 → 2 → 3 → 4다. 어느 단계든 실패하면 Job은 `Failure`이고 게이트는 닫힌 채 남는다. 다음 스캔이 같은 판정으로 남은 일을 다시 찾는다.
  - 비용: 스캔은 이미 7일치 분봉을 읽는다. 여기에 시간봉 약 170행·일봉 7행·박스 조회 7회가 더해진다. 박스 계산(30일 분봉)은 박스 행이 없는 날에만 한다.

### D8. 경계 (architecture.md)

```text
apps:batch  PremiumBackfillScheduler → PremiumBackfillJob → domain ports
domain      premium/backfill: MinuteGaps, BackfillMinuteBars, PremiumRollup (순수 함수)
            PremiumSourceHistoryPort, PremiumBackfillWritePort (새 포트)
infra:batch PremiumSourceHistoryAdapter (WebClient 3원천), PremiumBackfillWriteAdapter
infra:common PremiumAggregationRepository.insertMinutesIfAbsent
```

- 원천 adapter는 기본 MarketPair(BITHUMB/BINANCE, BTC)만 지원한다. 다른 pair는 Job이 `Skipped(unsupported-pair)`로 끝낸다. 다른 pair 데이터로 보정하지 않는다.
- Twelve Data는 기존 `exchange-rate.endpoint`·`api-key`를 그대로 쓴다(Authorization 헤더). 빗썸·바이낸스 base URL은 `premium-backfill.source.*` 설정으로 받고 테스트는 MockWebServer로 바꾼다.
- 새 `JobId.PREMIUM_BACKFILL`, `DefaultJobConfigProvider` 항목(lock `lock:premium:backfill`, lease 11분, timeout 10분), `batch.jobs.premium-backfill` override.
- 설정: `premium-backfill.enabled`(기본 true), `cron`(`40 * * * * *`), `lookback`(7d), `scan-interval`(10m), `gate-max-wait`(30m), `rollup-settle`(2m), `flat-fill-max-minutes`(5). `enabled=false`이면 Job·Scheduler를 만들지 않고 게이트는 처음부터 열려 있다.

### 3.1 구현 세부 (계약 승인 뒤 plan에서 정함, DoD 기준은 그대로)

D1~D3 사용자 승인(A안, 2026-12-18) 뒤 plan.md P1~P8로 정했다. 요지만 적는다.

- 가까운 공백(6시간 이내, 묶음 3일 이하)은 원천을 한 번 받는다. 한 스캔은 최대 3묶음이고 나머지는 다음 실행(매분)으로 넘기며 그동안 게이트를 열지 않는다 — Twelve Data 분당 8회 한도
- 처리한 묶음 구간을 프로세스 메모리에 기억해, 빗썸 점검·바이낸스 결측으로 남은 작은 결측을 다시 받지 않는다(D4 보완)
- 박스 후보 날짜 D는 `[D−30일, D+1일)`에 count=4 분봉이 있고 행이 없는 지난 날짜다. 정지가 D일 00:05 전에 시작된 경우를 포함하기 위함이다
- insert-if-absent는 평범한 `INSERT` + 중복 키 예외(`DuplicateKeyException`)를 "넣지 않음"으로 본다(`JdbcPremiumBoxStore.saveIfAbsent`와 같은 방식). `INSERT IGNORE`는 값 오류까지 경고로 낮추므로 쓰지 않는다
- 공백 채움 뒤 시간봉·일봉·박스는 정합 점검(D7) 한 경로로 처리한다
- 실패한 스캔도 마지막 스캔 시각을 남겨, 재시도는 scan-interval 뒤에 한다

## 4. 범위 밖

- 화면에서 count=4 봉 구분 (이슈가 별도 작업으로 지정)
- 초 단위 김프·호가·실계정 관측 복구 (원천이 없다)
- 기본 pair 외 MarketPair 백필
- 운영자 수동 엔드포인트 (D1-C)
- 7일보다 긴 정지, 이력이 없는 새 환경의 과거 채움
- `ticker_*` 집계 (#239 소유)

## 5. 위험

| 위험 | 대응 |
|---|---|
| 시간봉 upsert가 같은 시간을 집계하는 시간 집계 Job과 겹친다 | 두 경로 모두 같은 공식으로 같은 분봉을 읽는다. 마지막에 쓴 값이 남아도 결과가 같다 |
| Twelve Data 무료 요청 한도(분당 8회) | 공백 하나에 3일당 1회. 7일 공백이면 3회다 |
| 10분마다 7일치 분봉 읽기 | 약 1만 행 1회 조회. 박스 Job이 하루 한 번 4만 3천 행을 읽는 것보다 작다 |
| 게이트가 열리지 않아 알림이 영영 묶인다 | `gate-max-wait` 뒤에는 degraded 모드로 연다. 실패는 이미 `BATCH_JOB_FAILED`로 알려졌다 |
| 분봉을 넣은 뒤 Redis·시간봉·일봉·박스 쓰기가 실패하거나 프로세스가 죽는다 | 정합 점검이 DB의 count=4 표식에서 남은 일을 다시 찾는다(D7). 새 테이블이 필요 없다 |
| 실시간 분봉이 우연히 count=4 | 정합 점검은 count 합이 어긋날 때만 다시 쓴다. 맞으면 건드리지 않는다 |
