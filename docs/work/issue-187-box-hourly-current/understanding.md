# 개발자 이해문서 — fix: #187 박스 정시 보고 '현재 김프 확인 불가' 방지

- PR/MR: (생성 전)
- 브랜치: fix/issue-187-box-hourly-current ← dev
- 작성: 2026-12-04 · 문맥: warm

## 1. TL;DR
- 박스 정시 보고는 이제 직전 분봉과 10초 이내 현재 김프가 **모두** 있을 때만 나간다. 없으면 30초 뒤 다시 시도하고, 정시+5분이 지나야 '확인 불가'로 보낸다.
- Redis premium current 키 TTL을 5초에서 15초로 늘려, 신선도 기준(10초)보다 키가 먼저 사라지지 않게 했다.
- 시장 신호 스케줄러에 기동 지연 10초를 넣어, 재시동 직후 첫 premium 계산보다 먼저 돌지 않게 했다. 보류·결측 때는 원인 로그를 남긴다.

## 2. 왜
정시 보고는 한 시간에 1건만 나간다(#185). 그 1건이 Redis current 키가 비어 있는 순간에 걸리면 현재 김프·박스 내 위치·P30/P50/P80·30일 최고/최저 거리가 전부 "확인 불가"로 나가고, 그 시간에는 다시 오지 않는다. 12-03 14:53 재시동 직후와 12-04 13:00 상시 실행 중에 실제로 이런 보고가 나왔다.

조사로 원인 세 가지를 확인했다.
1. `BoxHourlyPolicy.ready`는 직전 분봉만 보고 current는 보지 않았다.
2. current 키 TTL(5초)이 신선도 기준(`MarketEvidence.CURRENT_MAX_AGE` 10초)보다 짧았다. 1초 주기 갱신이 5초만 끊겨도 키가 사라진다. 하루에 5초를 넘는 끊김이 444번(합계 약 976초) 있었고, 원인은 빗썸 ticker 누락 238번, 로그 공백 194번, AccountPnl timeout 12번이었다.
3. 스케줄러 스레드가 1개이고 initial delay가 없었다. 그래서 기동 직후 시그널 Job이 첫 premium 계산보다 먼저 돌았다.

키가 없을 때는 로그가 하나도 남지 않아서, 원인을 찾으려면 DB 본문·로그 공백·Redis를 하나하나 맞춰 봐야 했다.

제약:
- 신선도 10초는 바꾸지 않는다. 10초보다 오래된 값을 현재값으로 쓰지 않는 것이 반목표다.
- 한 시간 1건을 지켜야 한다.
- Redis TTL을 바꾸면 `modules:redis`와 `docs/runbooks/redis-contract.md`를 함께 바꾼다.
- WSL 시계 점프는 이 이슈에서 다루지 않는다.

## 3. 무엇을 바꿨나
| 모듈 | 파일 | 변경 |
|---|---|---|
| domain | `ownermarket/BoxHourlyPolicy.kt` | `ready(minutes, current, now, zone)` = `(lastBarReady && current != null) \|\| now >= 정시+READY_GRACE(5분)`. 분봉 조건은 `lastBarReady`로 분리했다 |
| apps:batch | `ownermarket/OwnerMarketSignalJob.kt` | `findLatest` 원값(`rawCurrent`)을 보관하고, 신선도를 거친 `observation.current`를 `ready`에 넘긴다. 보류할 때 INFO `Box hourly deferred: current premium unavailable, reason=…`, 유예 뒤 결측 발송할 때 WARN `Box hourly sent without current premium, reason=…`. reason은 `unavailable` 또는 `stale(ageMs=n)` |
| apps:batch | `BatchSchedulingProperties.kt`, `OwnerMarketSignalScheduler.kt`, `application.yml` | `OwnerMarketSignal(fixedRate=30s, startupDelay=10s)`(음수 거부), `@Scheduled(initialDelayString="${batch.scheduling.owner-market-signal.startup-delay:10000}")`, env `OWNER_MARKET_SIGNAL_STARTUP_DELAY` |
| modules:redis | `RedisTtl.kt` | `PREMIUM` 5초 → 15초. `TICKER`·`PREMIUM_LEGACY_READ_WINDOW`는 5초 그대로 |
| infrastructure:common | `PremiumCacheTtlContractTest.kt`(신규) | `PREMIUM == 15s`, `PREMIUM − CURRENT_MAX_AGE ≥ 5s`, runbook 표 행 일치 |
| docs | `runbooks/redis-contract.md`, `runbooks/owner-market-alert.md`, `.ai/PROJECT_STATUS.md` | TTL 15초, 정시 보고 대기·결측·한계·로그, 기동 지연 env |

## 4. 설계

정시 보고 판정(30초 회차마다):

```mermaid
flowchart TD
  A[시장 신호 Job 회차] --> B{due?<br/>이번 시간 아직 미발송}
  B -- 아니오 --> Z[정시 보고 없음]
  B -- 예 --> C{ready?<br/>59분 봉 AND current 10초 이내<br/>OR now >= 정시+5분}
  C -- 아니오 --> D{59분 봉은 있고<br/>current만 없음/오래됨?}
  D -- 예 --> E[INFO Box hourly deferred<br/>reason=unavailable/stale]
  D -- 아니오 --> F[로그 없이 보류]
  E --> G[상태 안 씀 → 30초 뒤 재시도]
  F --> G
  C -- 예 --> H{current 없음?}
  H -- 예 --> I[WARN Box hourly sent without current premium]
  H -- 아니오 --> J[값 채워진 보고]
  I --> K[확인 불가 표시로 1건 발송 + lastNotifiedAt 기록]
  J --> K
```

TTL과 신선도의 관계: 키 수명(15초)이 신선도 기준(10초)보다 길다. 그래서 갱신이 10초 안에 다시 들어오면 판정은 늘 '신선한 값'을 본다. 10~15초 사이에는 키가 남아 있어도 `observedAt` 판정으로 `stale`이 되고, 그 경우는 로그 reason으로 구분된다.

## 5. 주요 결정과 버린 대안
- **채택: ready에 current 포함 + TTL 연장 + 기동 지연.** 분봉을 기다리던 자리에서 같은 유예(5분)로 current도 기다린다. 새 상태나 새 상수가 필요 없다. 그 대가로 current가 비면 보고가 최대 5분 늦을 수 있다.
- **버림: current가 없으면 분봉 종가를 대신 표시.** 지연은 없지만 다른 값을 현재값처럼 보이게 한다(반목표).
- **버림: current miss 때 seconds ZSet 최근값으로 fallback.** 키 수명 문제를 우회만 하고, fallback 경로와 pair 검증이 늘어난다.
- **보류 이유 분류를 2가지로 줄였다.** `PremiumReadPort`는 nullable만 돌려줘서, 키 없음·pair 불일치·Redis 읽기 실패를 Job이 구분할 수 없다. 그래서 셋 다 `unavailable`이다. 읽기 예외는 `Owner market observation failed: source=current`로, 손상 payload는 reader 지표로 따로 남는다(codex 스펙 리뷰 반영).
- **박스·손익 결측은 지금처럼 바로 보낸다.** current 공백은 대개 1초 수준이라 다음 회차에 채워지지만, 박스·손익은 그 시간 안에 채워질 가능성이 낮다.
- **API `findCurrent`는 고치지 않았다.** 이 API는 원래 신선도를 판정하지 않고 "최신 스냅샷 + observedAt"을 돌려주는 계약이다(캐시 miss면 DB 최신 행). TTL 15초로 바뀌는 것은 batch가 5~15초 멈췄을 때 404 대신 `observedAt`이 붙은 값을 돌려준다는 점뿐이다. 사용자 계약 승인 때 이 영향도 함께 보고했다.

## 6. 동작 확인 방법
```bash
# 정책 경계 (AC1)
./gradlew :domain:test --tests io.premiumspread.domain.ownermarket.BoxHourlyPolicyTest --offline
# Job 대기→발송→재실행 1건, 15초 stale, 14:05 확인 불가, reason 로그 (AC2·AC3)
./gradlew :apps:batch:test --tests io.premiumspread.application.job.ownermarket.OwnerMarketSignalJobTest --offline
# TTL 계약 + runbook (AC4·AC7)
./gradlew :infrastructure:common:test --tests io.premiumspread.infrastructure.common.cache.premium.PremiumCacheTtlContractTest --offline
# 기동 지연 기본값·yml·음수 거부·@Scheduled·runbook (AC5·AC7)
./gradlew :apps:batch:test --tests io.premiumspread.config.OwnerMarketJobConfigTest --offline
# 실제 MySQL outbox 0행 → 1행(확인 불가 없음) → 재실행 1행 (AC6, Docker 필요)
./gradlew :apps:batch:integrationTest --tests io.premiumspread.application.job.OwnerMarketBoxHourlyIntegrationTest --offline
```
전체 회귀(R1) `./gradlew test architectureTest :infrastructure:common:integrationTest :apps:api:integrationTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon`는 BUILD SUCCESSFUL이었고, 문서 검사도 통과했다. DoD 판정은 VERIFIED이고, 증거는 `dod.md`에 있다.

운영에서 확인하는 법: 재시동 직후 batch 로그에서 시장 신호 첫 회차가 약 10초 뒤에 도는지 본다. 정시 직후 `Box hourly deferred` 로그가 나왔다면, 같은 시간에 보고가 값이 채워진 상태로 1건만 나갔는지 본다.

## 7. 후속·리스크·함정
- **보고 지연:** current가 계속 비면 정시 보고가 최대 5분 늦게 '확인 불가'로 나간다.
- **시간 경계 손실(기존 동작):** Job이 [정시+5분, 다음 정시) 동안 한 번도 돌지 않으면 그 시간 보고는 소급되지 않는다. #185 D2의 "깨어나면 지금 시간 1건만" 동작이고, 이번 변경이 만든 경로가 아니다. codex 집중 리뷰가 high로 지적했고, 반박해 수용받았다.
- **거래 준비 평가 지표:** 키가 10~15초 된 값으로 남아 있는 동안 outcome이 `STREAM_UNAVAILABLE` 대신 `STALE_OBSERVATION`이 된다. 평가하지 않는다는 결과는 같다.
- **기동 지연:** 재시동 직후 10초 동안 급변·기준선·박스 신호 판정이 늦게 시작한다.
- **근본 원인 미해결:** 빗썸 ticker 누락과 WSL 시계 점프는 범위 밖이다. TTL 연장은 5~15초 공백만 덮는다.
- **ktlint·detekt:** 로컬에서 돌리지 않았다. 도구 부트스트랩이 CI 전용이라 PR CI의 quality-gate가 확인한다.
- **알려진 Minor(보류):** reason 분류는 pair 불일치를 구분하지 않는다. 지금 어댑터가 불일치를 null로 돌려줘서 도달할 수 없는 경로다. WARN "sent"는 저장 전에 찍힌다.
