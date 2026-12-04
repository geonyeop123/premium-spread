# 박스 정시 보고 '현재 김프 확인 불가' 방지 — 설계

- 이슈: https://github.com/geonyeop123/premium-spread/issues/187
- 트랙: L (domain · apps:batch · modules:redis · infrastructure:common 4개 모듈)
- 선행 설계: `docs/work/issue-185-box-hourly-alert/design.md` (D8·D10 일부를 이 문서가 대체한다)

## 의도

박스 정시 보고는 한 시간에 한 번만 나간다. 그런데 그 한 번이 Redis current 키(TTL 5초)가 잠깐 빈 순간에 걸리면,
현재 김프·박스 내 위치·기준선 5개 거리가 전부 "확인 불가"로 나가고 그 시간에는 다시 오지 않는다.
실측(12-03 14:53 재시동 직후, 12-04 13:00 상시 실행 중)으로 원인 세 가지를 확인했다.

1. 정시 보고의 `ready`는 직전 분봉만 보고 current는 보지 않는다(`BoxHourlyPolicy.kt:43-47`, `OwnerMarketSignalJob.kt:228`).
2. current 키 TTL이 신선도 기준(10초)보다 짧은 5초다(`RedisTtl.kt:17`). 1초 갱신이 5초만 끊겨도 키가 사라지고, 이런 일이 하루 444번(합계 약 976초) 있었다.
3. 기동 직후 시그널 Job이 첫 premium 계산보다 먼저 돈다. 스케줄러 스레드는 1개이고 initial delay가 없다.

목표는 "1초짜리 값이 잠깐 비었다"는 이유로 정시 보고 하나를 버리지 않는 것이다.

## 목표 · 비목표 · 반목표

- **목표**
  - 정시 직후 current가 없으면 정시+유예 전까지 회차마다 다시 시도한다. 유예가 지나도 없을 때만 '확인 불가'로 보낸다.
  - current 키가 신선도 기준보다 먼저 사라지지 않게 한다.
  - 재시동 직후 첫 시그널 회차가 첫 premium 계산보다 늦게 돌게 한다.
  - current를 못 읽어 보류하거나 결측으로 보낼 때 원인을 로그로 남긴다.
- **비목표**
  - WSL 시계 점프 수정, 빗썸 ticker 누락 원인 조사, ticker TTL 변경, 정시 보고 본문 형식 변경, 다른 시장 신호 정책 변경.
- **반목표** (기술적으로 돌아가도 실패로 본다)
  - 정시 보고·시장 신호 판정에서 10초보다 오래된 값을 현재 김프로 쓰는 것. 신선도 기준 `MarketEvidence.CURRENT_MAX_AGE`(10초)는 바꾸지 않는다. (API `findCurrent`는 원래 신선도를 판정하지 않고 `observedAt`을 함께 돌려주는 계약이다 — E8)
  - 한 시간에 정시 보고가 2건 나가거나, 대기 때문에 그 시간 보고가 아예 사라지는 것.
  - 현재 김프 자리에 다른 지표(분봉 종가 등)를 현재값처럼 넣는 것.

## 제약

- 아키텍처 규칙: Redis key/TTL/payload 변경은 `modules:redis`와 `docs/runbooks/redis-contract.md`를 함께 바꾼다.
- 현재 시각은 주입한 `Clock`. MarketPair 보존(다른 pair·symbol-only 키로 보정하지 않음).
- Scheduler는 trigger와 Job 1회 호출만 한다. 스케줄 값은 `BatchSchedulingProperties` typed contract에서 검증한다.
- migration 없음.

## Approaches

| 안 | 내용 | 트레이드오프 | 판단 |
|---|---|---|---|
| **A. ready에 current 포함 + TTL 연장 + 기동 지연** | `ready`가 (직전 분봉 AND current) 이거나 유예 경과일 때만 참이 된다. TTL은 15초로 늘리고, 시그널 스케줄러에 initial delay 10초를 준다 | 보고가 최대 유예(5분)까지 늦어질 수 있다. 3개 모듈을 함께 바꿔야 한다 | **채택** — 이슈 #187에서 사용자가 수용한 방안 |
| B. current가 없으면 직전 분봉 종가를 대신 표시 | 기다리지 않고 분봉 종가를 '현재 김프' 자리에 넣는다 | 지연은 없지만 다른 값을 현재값처럼 보인다(반목표 위반) | 기각 |
| C. current miss 때 seconds ZSet 최근값으로 adapter fallback | Redis seconds ZSet에서 최근 1건을 읽는다 | 키 수명 문제를 우회만 하고 fallback 경로·pair 검증이 늘어난다. 같은 TTL 계열 문제가 남는다 | 기각 |

## 결정

| ID | 결정 | 근거 |
|---|---|---|
| E1 | `BoxHourlyPolicy.ready(minutes, current, now, zone)`로 시그니처를 바꾼다. 참 조건은 `(직전 마지막 분봉 존재 AND current != null) OR now >= 정시 + READY_GRACE`다. `current`는 Job이 `MarketEvidence.current`로 이미 신선도를 거른 값(`observation.current`)이다 | 분봉 대기와 같은 자리에서 같은 유예로 기다린다. 새 상태나 새 상수가 필요 없다 |
| E2 | 유예는 기존 `READY_GRACE`(5분)를 그대로 쓴다. 유예가 지나면 current가 없어도 지금처럼 '확인 불가'로 1건 보낸다 | 한 시간에 1건 보장(#185 D2)을 지킨다. 수집이 오래 끊긴 시간에도 보고가 사라지지 않는다 |
| E3 | #185 D8·D10 중 "현재 김프 모름은 표시만 하고 보낸다"를 "정시+유예 전에는 보류(상태를 쓰지 않음), 유예 뒤에는 표시하고 보낸다"로 대체한다. 박스 없음·분봉 부족·손익 없음 규칙은 그대로다 | current 결측은 대개 1초 이내의 일시 공백이라 다음 회차(30초 뒤)에 채워진다. 박스·손익 결측은 그 시간 안에 채워질 가능성이 낮아 지금처럼 바로 보낸다 |
| E4 | `RedisTtl.PREMIUM`을 5초에서 15초로 늘린다. `PREMIUM_LEGACY_READ_WINDOW`(5초)는 그대로 둔다 | 신선도(10초)는 `observed_at`으로 판정하므로 키 수명은 그보다 길어야 한다. 15초면 10초 기준에 5초 여유가 있고, 실측된 5~8초 갱신 공백을 덮는다 |
| E5 | TTL 계약 테스트 `PremiumCacheTtlContractTest`(infrastructure:common)로 `RedisTtl.PREMIUM - MarketEvidence.CURRENT_MAX_AGE >= 5초`를 고정한다. `docs/runbooks/redis-contract.md` 표의 premium current TTL을 15초로 고친다 | FX TTL 사례(#93, `FxCacheTtlContractTest`)와 같은 형태로 "캐시가 신선도 판정보다 먼저 만료되지 않는다"를 지킨다 |
| E6 | `batch.scheduling.owner-market-signal`에 `startup-delay`(기본 10초, env `OWNER_MARKET_SIGNAL_STARTUP_DELAY`)를 추가한다. 프로퍼티 타입은 `fixedRate`와 `startupDelay`를 가진 전용 data class로 둔다(`startupDelay`는 음수 불가). `OwnerMarketSignalScheduler`의 `@Scheduled`에 `initialDelayString`을 붙인다 | `ExchangeRateScheduler`의 `startup-delay` 선례를 따른다. 기동 후 premium 첫 계산은 실측 약 1.2초 뒤였으므로 10초면 충분히 여유가 있다 |
| E7 | 정시 보고가 current 때문에 보류하면 INFO 로그 1줄(`Box hourly deferred: current premium unavailable, reason=…`)을 남긴다. 유예 뒤 current 없이 보내면 WARN 1줄(`Box hourly sent without current premium, reason=…`)을 남긴다. reason은 두 가지다. `unavailable`은 포트가 null을 돌려준 경우(키 없음·pair 불일치·Redis 읽기 실패를 구분하지 않음)이고, `stale`은 값은 있으나 10초를 넘은 경우(`ageMs` 포함)다. Job이 `findLatest` 원값을 보관해 분류한다 | 지금은 키가 없으면 로그가 전혀 없어 원인 추적에 DB 본문·로그 공백·Redis를 맞춰 봐야 했다. `PremiumReadPort`는 nullable만 돌려주므로 null 안쪽 원인은 Job이 알 수 없다. Redis 읽기 실패·손상 payload는 `PremiumCacheReader`가 이미 WARN 로그와 `cache` 지표(ERROR·CORRUPT·MISS)로 남긴다(codex 스펙 리뷰 ISSUE-2). 보류 로그는 한 시간에 최대 10회(5분/30초)라 노이즈가 작다 |
| E8 | 다른 current 소비자(급변·기준선·박스 신호·극단·거래 준비 평가·API(`TradePreparationFacade.prepare` 포함))는 바꾸지 않는다 | 시장 신호와 거래 준비 평가는 `observedAt` 10초 신선도로 판정한다(`PremiumSwingPolicy.kt:24`, `TradePreparationEvaluationService.kt:61`). API는 두 부류다. 박스 today·tracking은 신선도를 판정·표시한다(`PremiumFacade.kt:121`, `TrackingFacade` `isFresh`). `findCurrent`(`PremiumFacade.kt:67-71`)는 판정 없이 "알려진 최신 스냅샷 + `observedAt`"을 돌려주는 계약이고, 캐시 miss면 DB 최신 행을 돌려준다(기존 E2E `캐시 miss + DB hit - DB fallback 반환`이 오래된 행 200을 고정한다). TTL을 늘리면 이 경로는 5~15초 구간에서 DB fallback(로컬 운영에서는 `premium` 테이블이 비어 있어 404) 대신 15초 이내 캐시 값을 `observedAt`과 함께 돌려준다. 계약 안의 변화이므로 `findCurrent`는 고치지 않는다(codex 스펙 리뷰 ISSUE-1, 반박) |

## 영향 (소비자별)

- **거래 준비 평가 Job:** 키가 10~15초 사이 오래된 값으로 남아 있는 동안 outcome이 `STREAM_UNAVAILABLE` 대신 `STALE_OBSERVATION`이 된다. 평가하지 않는다는 결과는 같고, 지표 라벨만 바뀐다.
- **API (`findLatestSnapshotByPair`):** 캐시 hit 범위가 15초로 늘어 DB fallback 빈도가 줄어든다. 박스 today·tracking은 `observedAt`으로 STALE을 판정·표시한다. `findCurrent`(웹 `PremiumDisplay`·`RecordTrackingForm`)는 batch가 5~15초 멈춘 구간에서 404 대신 15초 이내 값을 `observedAt`과 함께 돌려준다. 기존 계약("최신 스냅샷 + observedAt") 안의 변화다.
- **거래 준비 prepare (`TradePreparationFacade.prepare`):** 캐시가 5~15초 비면 예전에는 DB fallback으로 갔다(로컬에서는 `PREMIUM_SNAPSHOT_NOT_AVAILABLE`). 이제 15초 이내 값을 `referenceObservedAt`과 함께 돌려준다. prepare는 표시 전용이고 STALE을 라벨로 보여 주므로 계약 안의 변화다.
- **시그널 Job 전체:** 기동 직후 10초 동안 급변·기준선·박스 신호 판정이 늦게 시작한다.
- **정시 보고:** current가 비면 최대 5분까지 늦게 나갈 수 있다. 실측상 대부분 다음 회차(30초 뒤)에 나간다.

## 문서

- `docs/runbooks/redis-contract.md`: premium current TTL 15초
- `docs/runbooks/owner-market-alert.md` 박스 시간당 보고 절: 발송 시점(current 대기), 결측 규칙, 한계, 로그 문구
- `.ai/PROJECT_STATUS.md`
- `docs/runbooks/owner-market-alert.md`의 스케줄 env 표(`OWNER_MARKET_SIGNAL_FIXED_RATE`가 있는 곳)에 `OWNER_MARKET_SIGNAL_STARTUP_DELAY`

## 구현자에게 맡기는 것

- 보류·결측 로그의 정확한 문구와 reason 분류 헬퍼의 위치(Job private 함수면 충분하다)
- 스케줄 프로퍼티 data class 이름
- 기존 `BoxHourlyPolicyTest`의 ready 케이스를 새 시그니처로 옮기는 방식
