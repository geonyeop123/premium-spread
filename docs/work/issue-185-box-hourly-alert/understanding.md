# 개발자 이해문서 — [feat] 박스권 시간당 알람 (#185)

- PR/MR: https://github.com/geonyeop123/premium-spread/pull/186 · 이슈 https://github.com/geonyeop123/premium-spread/issues/185
- 브랜치: feat/issue-185-box-hourly-alert ← dev
- 작성: 2026-12-03 · 문맥: warm

## 1. TL;DR
- 새 owner 알림 `BOX_HOURLY`를 추가했다. 매 정시에 1회, Discord market 채널로 무음 발송한다.
- 본문은 현재 김프와 30일 박스 안 위치, 기준선 5개까지 거리, 직전 1시간 시가·고가·저가·종가, 실계정 손익과 보유 기간이다.
- 판정은 기존 시장 신호 Job(30초)에 붙였다. 상태 행 `lastNotifiedAt`의 정시 bucket과 eventKey의 정시로 시간당 1건을 지킨다. migration은 없다.

## 2. 왜
- **배경:** 박스 알림(#159·#161·#162)은 **사건이 생길 때만** 나간다. 진입·정리·근접, 박스 밖 극단, 하루 한 번 일일 요약이 전부다. 사건이 없는 시간에는 김프가 박스 어디쯤인지, 손익이 어떤지 보려면 웹 박스 화면을 열어야 했다.
- **목표:** 정시마다 현재 박스 상황을 한 장으로 받는다. 내용(4블록), 발송 조건(매 정시 항상), 알림음(SILENT)은 이슈 등록 때 사용자가 정했다.
- **제약:**
  - 박스는 회차당 한 번만 읽는다(#162 C10).
  - 상태와 outbox는 한 트랜잭션에 쓴다.
  - 다른 pair나 다른 날짜의 박스로 보정하지 않는다.
  - Domain은 순수 함수로 둔다.

## 3. 무엇을 바꿨나

| 영역 | 파일 | 내용 |
|---|---|---|
| 종류·라우팅 | `domain/.../owneralert/OwnerAlertRouting.kt` | `BOX_HOURLY` (email 끔, Discord MARKET·SILENT) |
| | `apps/batch/src/main/resources/application.yml` | `owner-alert.routes.box-hourly.*` env override 3개 |
| 판정 | `domain/.../ownermarket/BoxHourlyPolicy.kt` (신규) | `due`·`ready`·`lastHour`·`decide`, 모두 순수 함수 |
| | `MarketAlertModel.kt`·`MarketNotice.kt` | 상태 key `market.{pair}.box-hourly`, `MarketNotice.BoxHourly`·`HourBar` |
| 본문 | `domain/.../ownermarket/OwnerMarketAlertContent.kt` | eventKey `owner-market.{pair}.box-hourly.{정시 epochSecond}`, `hourly()` 본문. 일일 요약과 겹치는 실계정 표기는 `accountPnl` 헬퍼로 뽑아 함께 쓴다(요약 출력은 그대로) |
| 배선 | `apps/batch/.../OwnerMarketSignalJob.kt` | 박스 기능이 켜졌을 때만 key 로드·판정. due와 ready가 모두 참일 때만 실계정·열린 에피소드를 읽는다 |
| 테스트 | `BoxHourlyPolicyTest`(신규), `OwnerMarketAlertContentTest`, `OwnerAlertRoutingTest`, `OwnerMarketSignalJobTest`, `OwnerMarketBoxHourlyIntegrationTest`(신규, 실제 MySQL) | AC1~AC5 |
| | `OwnerMarketBoxSignalIntegrationTest` | 상태 행 집계(`LIKE '%.box-%'`)에서 `box-hourly`를 뺐다 |
| 문서 | `docs/runbooks/owner-market-alert.md`, `account-pnl-alert.md`, `.ai/PROJECT_STATUS.md`, `ARCHITECTURE_DESIGN.md` | 새 절, 라우팅 표, override 종류 27개, 노출 범위, 한계 |

## 4. 설계

한 회차에서 시간당 보고가 정해지는 순서다.

```mermaid
flowchart TD
  A[OwnerMarketSignalJob 회차 30초] --> B{박스 기능 켜짐?}
  B -- 아니오 --> Z[시간당 판정 없음]
  B -- 예 --> C{due: lastNotifiedAt 의 정시 < now 의 정시?}
  C -- 아니오 --> Z
  C -- 예 --> D{ready: 정시-1분 분봉 있음 또는 정시+5분 지남?}
  D -- 아니오 --> W[상태 안 씀, 다음 회차에 다시]
  D -- 예 --> E[실계정·열린 에피소드 읽기, 박스는 회차 boxRead 재사용]
  E --> F{박스·실계정·에피소드 중 읽기 예외?}
  F -- 예 --> W
  F -- 아니오 --> G[decide: notice 1건 + lastNotifiedAt=now]
  G --> H[store.enqueue: 상태와 outbox 한 트랜잭션, eventKey 에 정시]
```

시간당 1건은 두 장치가 함께 지킨다.

```mermaid
sequenceDiagram
  participant J as 회차 14:00:30
  participant J2 as 회차 14:01:00
  participant S as owner_market_alert_state
  participant O as account_pnl_mail(outbox)
  J->>S: due (last=null 또는 13시대) → 참
  J->>S: lastNotifiedAt=14:00:30 (version 조건부)
  J->>O: eventKey ...box-hourly.{14:00} 1행
  J2->>S: due (14시대 == 14시대) → 거짓, 아무것도 안 씀
  Note over S,O: 버전 경합으로 두 회차가 모두 enqueue까지 가도 outbox가 같은 eventKey를 무시한다
```

## 5. 주요 결정과 버린 대안

| 결정 | 이유 | 버린 대안 | trade-off |
|---|---|---|---|
| 기존 `lastNotifiedAt`의 정시 bucket으로 due를 정한다 | 새 컬럼이 없어 migration이 없다. 여러 시간을 건너뛰고 깨어나도 지금 시간 1건만 나간다 | `summaryDate`처럼 시각 컬럼을 새로 추가 | 상태 행만 봐서는 "몇 시 보고였는지"를 직접 읽을 수 없다. 대신 eventKey에 정시가 있다 |
| eventKey에도 정시를 넣는다 | 상태 version 경합의 안전망이다. PNL 정시 보고(`account-pnl-hourly-*`)와 같은 방식이다 | 상태만으로 막기 | 없음(중복 무시는 outbox가 이미 갖고 있다) |
| **직전 1시간 OHLC를 이미 읽은 분봉으로 계산한다** | Job의 시간봉 창은 `[정시−24h, 정시−1h)`라 방금 끝난 시간이 없다. 시간 집계는 `HH:00:05`에 써져서 정시 직후에는 아직 없다. 분봉 창 `[정시−1h, 현재 분)`에는 그 시간이 이미 있어 추가 조회가 필요 없다 | 시간 집계 행을 따로 조회 | 분봉 60개 중 48개 미만이면 "집계 부족"으로 표시한다 |
| **59분 봉을 기다렸다 보낸다(최대 5분)** | 분 집계는 매분 0초에 써진다. 정시 직후 첫 회차에 보내면 매번 59분이 빠진다 | 첫 회차에 바로 발송 | 보통 30초 안팎 늦어진다. 수집이 끊기면 5분 뒤 부족한 값으로 나간다 |
| 결측은 표시하고 보내고, 읽기 **예외**만 보류한다 | 일일 요약(#162 C10)과 같은 규칙이다 | 결측이어도 보류 | 결측 표기만 봐서는 수집 공백인지 DB 읽기 실패인지 알 수 없다(로그로 구분) |
| 00시 보고는 오늘 박스가 없으면 "박스 없음"으로 보낸다 | 오늘 박스는 00:05 이후 계산된다. 다른 박스 알림처럼 다른 날짜 박스로 보정하지 않는다. 계약 승인 때 사용자가 확정했다 | 00시 회차만 박스 계산 뒤로 미루기 | 00시 보고에는 박스 정보가 대개 없다 |

## 6. 동작 확인 방법

```bash
# 정책 경계값 (AC1)
./gradlew :domain:test --tests io.premiumspread.domain.ownermarket.BoxHourlyPolicyTest --offline
# 본문·eventKey·결측 표기 (AC2)
./gradlew :domain:test --tests io.premiumspread.domain.ownermarket.OwnerMarketAlertContentTest --offline
# Job: 재실행 0건, 읽기 예외 보류 후 재시도, 박스 꺼짐, ready 가드 (AC3)
./gradlew :apps:batch:test --tests io.premiumspread.application.job.ownermarket.OwnerMarketSignalJobTest --offline
# 실제 MySQL: 14:00:30 1행(DISCORD·MARKET·SILENT) → 14:30 1행 → 15:00:30 2행 (AC4, Docker 필요)
./gradlew :apps:batch:integrationTest --tests io.premiumspread.application.job.OwnerMarketBoxHourlyIntegrationTest --offline
# 전체 gate
./gradlew test architectureTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon
```

- 전체 gate는 `BUILD SUCCESSFUL`, 테스트 2,205건 중 실패 0건이었다.
- 각 AC는 프로덕션 코드를 일부러 틀리게 바꿔 실패하는 것도 확인했다. 기록은 `dod.md`의 증거 로그에 있다.
- 운영에서는 배포 후 다음 정시에 market 채널에 `📦 박스 정시 보고 HH:00`이 무음으로 1통 오는지 본다.

## 7. 후속·리스크·함정

- **실계정 금액 노출:** 순수익률과 순손익이 **매시간** market 채널에 나간다. 채널을 공유한다면 `OWNER_ALERT_BOX_HOURLY_DISCORD=none`으로 끄거나 채널을 나눈다(runbook 노출 범위 절).
- **채널 소음:** 하루 24건이 쌓인다. 진입·정리 신호가 묻히면 별도 채널이나 발송 시간대 설정을 후속으로 검토한다.
- **zone 전제:** 정책은 설정 zone으로 정시를 내리고, 분봉 창은 UTC 정시에서 시작한다. Asia/Seoul처럼 오프셋이 정수 시간일 때만 둘이 맞는다(`BoxHourlyPolicy.floorHour` KDoc).
- **테스트 함정:** 박스 기능을 켠 통합 테스트가 상태 행을 `LIKE '%.box-%'`로 세면 이제 `box-hourly` 행도 잡힌다. 새 박스 테스트를 쓸 때 kind나 key로 좁혀서 센다.
- **보류한 리뷰 지적:**
  - 박스가 없으면 메일 본문에서 현재 김프가 빠진다. 메일은 기본으로 꺼져 있다.
  - 모든 경로를 꺼도 상태 쓰기와 실계정 읽기는 계속된다. 비용이 작고 다른 시장 신호와 같은 동작이다.
- **첫 배포·재시작:** 시간 중간(예: 14:23)에 기동하면 곧바로 "14:00 보고"가 1통 나간다. due 정의대로의 동작이다.
