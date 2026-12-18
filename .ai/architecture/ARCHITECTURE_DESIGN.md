# Premium Spread 시스템 아키텍처

> 구현 기준(As-Is), 2026-08-03. 과거 이슈 계획은 역사 기록이며 이 문서와 실제 코드가 현재 구조의 SSOT다.

## 시스템 경계

Premium Spread는 한국 현물과 해외 헤지 거래소의 시세, USD/KRW 환율을 수집해 `MarketPair`별
프리미엄을 계산한다. API는 조회·회원·알림 구독·거래 준비·확정 손익 장부를 제공하고, Batch는 시세/환율 수집,
프리미엄 계산, 집계, 내구성 이메일 전달을 수행한다.

- API application port: `8080`, management port: `9080`
- Batch application port: `8081`, management port: `9081`
- 저장 시각과 minute/hour DB bucket: UTC `Instant`/`DATETIME(6)`
- day bucket과 집계 cron: `aggregation.zone`(기본 `Asia/Seoul`)
- API만 Flyway migration을 수행하고 Batch는 `spring.flyway.enabled=false`다.

## 모듈 구조와 책임

```text
premium-spread/
├── apps/
│   ├── api/                    # interfaces/api + application, REST 조립 루트
│   ├── batch/                  # interfaces/scheduling + application/job, 스케줄 조립 루트
│   └── web/                    # Next.js 클라이언트
├── domain/                     # Entity, Value, Policy, Service, Port; 기술 adapter 없음
├── infrastructure/
│   ├── common/                 # JPA/JDBC, Redis cache, Flyway V1~V14
│   ├── api/                    # Security/JWT/refresh session, read-path warmup
│   └── batch/                  # 거래소/FX/WebSocket, cache orchestration, lock/metric/email adapter
├── modules/
│   ├── jpa/                    # DataSource/JPA foundation, auditing
│   └── redis/                  # Spring Data Redis(Lettuce) foundation, key/TTL/time-series 공통 정책
├── supports/
│   ├── logging/                # correlation ID, MDC 전파, 구조화 로그와 masking
│   ├── monitoring/             # Actuator, Prometheus, readiness, 운영자 alert
│   └── email/                  # 조건부 JavaMail SMTP adapter
└── architecture-tests/         # 모듈/소스/bytecode 경계와 dependency graph 회귀 방지
```

앱에는 기술 adapter를 두지 않는다. API Controller는 하나의 Application Facade를 호출하고,
Batch Scheduler는 하나의 Application Job을 호출한다. Application은 Domain service/port만 의존하고,
`infrastructure:*`가 port를 구현한다. 앱은 자기 infrastructure를 `runtimeOnly`로 소비하며 Spring Boot
auto-configuration으로 조립한다.

```text
HTTP/Schedule → apps interfaces → apps application → domain ← infrastructure adapters
                                                       ↑
                                      modules foundations / supports
```

`domain`은 JDBC, Redis, HTTP/WebSocket, Security/JWT, SMTP, Micrometer, Jackson/Hibernate 구현을
참조하지 않는다. 영속 Entity 계약 때문에 허용한 직접 외부 경계는 JPA API, Spring Context/Tx,
Spring Data Commons뿐이며 Architecture Test가 exact dependency graph와 금지 import를 검사한다.

## 핵심 식별자: MarketPair

`MarketPair = Symbol + koreaExchange + foreignExchange`가 프리미엄, 구독, position의 canonical identity다.

- 한국 거래소는 `ExchangeRegion.KOREA`여야 한다.
- 해외 거래소는 거래 가능한 `ExchangeRegion.FOREIGN`이어야 하고 `FX_PROVIDER`는 거절한다.
- canonical key는 `{symbol}:{KOREA_EXCHANGE}:{FOREIGN_EXCHANGE}`다.
- 기존 symbol-only API는 `BITHUMB/BINANCE` 기본 pair로 호환한다.
- Batch runtime은 현재 `batch.market`에 설정한 한 pair를 수집한다. 저장/조회 모델은 다중 pair를 구분한다.

## 데이터 흐름

### 실시간 시세와 프리미엄

```text
Binance/Bithumb WebSocket
  → infrastructure:batch WebSocket client/ingestion buffer
  → ticker latest Hash 갱신
  → apps:batch TickerFlushJob (1초, owner-token lock/timeout)
  → ticker seconds ZSet

Twelve Data FX API (5분)
  → FxIngestionJob → MySQL 먼저 commit → Redis FX cache

PremiumRealtimeJob (1초)
  → Domain TickerReadPort + FxRateReadPort
  → Domain PremiumPolicy
  → pair-aware Premium current/seconds cache
  → PremiumThresholdEvaluator
```

WebSocket connection은 first-message timeout, idle watchdog, generation fencing, exponential reconnect를
사용한다. 종료 시 WebSocket client는 `ContextClosedEvent`에서 Redis lifecycle stop 전에 멈추고 이후 payload는 버린다
(`JobExecutor`도 같은 이벤트 이후 새 실행을 `Skipped("shutdown")`으로 건너뛴다). ticker flush는 관측값이 10초보다 오래되면 기록을 중단한다. 외부 거래소/FX 구현과 Redis/JDBC
구현은 모두 infrastructure에 있고 Batch Application Job은 port만 호출한다.

### 집계와 조회

```text
seconds → minute → hour → day
 Redis      Redis     Redis    MySQL
   └──────── 각 bucket MySQL 영속화 ────────┘

API Controller → Facade → Domain Service/Port
                              → pair-aware Redis hit
                              → miss/error 시 MySQL fallback
```

- 모든 범위는 `[from, to)`다.
- Redis row 하나라도 손상되면 부분 결과를 반환하지 않고 cache miss로 처리한다.
- coverage가 불완전한 cache와 DB를 합칠 때 `observedAt`을 기준으로 병합하며 같은 bucket은 DB가 정본이다.
- DB write와 cache write가 함께 필요한 경로는 DB-first 또는 transaction after-commit을 사용한다.

### 실계정 순손익 알림 (옵션, 기본 꺼짐)

```text
AccountPnlMonitorScheduler (1분) → AccountPnlMonitorJob (JobExecutor)
  → Domain 계정/호가 조회 port ← 빗썸·바이낸스 read-only REST adapter
      (바이낸스 leg: BINANCE_MODE=api 계정 조회 | manual env 포지션 + 공개 호가/체결가)
  → Domain AccountNetPnl / PnlAlertPolicy / MonitoringOutagePolicy
  → account_pnl_monitor_state(낙관적 version) + account_pnl_mail 전용 outbox
  → claim 후 SMTP (at-least-once)
```

outbox 행은 채널(EMAIL·DISCORD)별로 만들고, Discord 는 `infrastructure:batch` 의 webhook adapter 가 보낸다. 채널 라우팅은 Domain `OwnerAlertRouting` 이 정한다. 기본 경로는 메일 없음이며, 메일은 `owner-alert.email.enabled=true` 이고 종류별 email=true override 가 있을 때만 간다.

같은 adapter 조회가 수익·정시 알림의 "자산" 묶음용 빗썸 KRW 잔고·KRW-USDT 시세와 바이낸스 USDT 잔고도 snapshot 의 nullable 필드로 싣는다. 이 값의 조회 실패는 adapter 안에서 null + WARN 으로 흡수되어 순손익·중단 판정에 영향이 없다.

같은 회차가 계정 알림 3종(포지션 변경·순수익률 급변·미반영 리마인더)도 Domain 정책으로 판정하고, 상태는 `account_pnl_monitor_state`(V20 열)에 같은 트랜잭션·version 으로 저장한다.

상태 저장에 성공한 회차는 `account_pnl_latest` 기록(`recordLatest`) 다음, 알림 전달 전에 Domain port `AccountPositionHistoryStore` 로 포지션 이력(`account_position_episode`·`account_position_event`·`account_pnl_observation`, V24, HOLDING 관측에는 leg 관측 `account_foreign_leg_observation`·`account_korea_leg_observation`, V28 포함)을 한 트랜잭션으로 남긴다. 건·사건 판정은 Domain `PositionEpisodePolicy`, 관측은 `PositionObservation` 이 하며 이력 기록 실패·취소는 회차 결과에 영향이 없다. `account-pnl-monitor.position-history.enabled`(기본 true)로 끈다.

별도 Job `AccountObservationRetentionJob`(JobId `account_observation_retention`, 1h 주기, lock `lock:account-pnl:observation-retention`)이 Domain port `AccountObservationRetentionStore`(`JdbcAccountObservationRetentionStore`)로 `observed_at` 이 보존 기간(기본 365d)보다 오래된 `account_pnl_observation` 행과 그 leg 관측 행을 레그 먼저·관측 나중으로 한 트랜잭션에서 오래된 순 1000행씩 지운다. 건·사건 테이블은 지우지 않는다. `account-pnl-monitor.enabled`·`position-history.enabled` 와 무관하게 돌며 `position-history.retention.enabled`(기본 true)로 끈다. 보존 기간이 `realized-pnl.max-age` + 1일 이하이면 batch 가 시작하지 않는다.

HOLDING 관측에는 거래소별 손익·비용 분해(`account_pnl_observation_breakdown`, V34)도 같은 트랜잭션에서 저장하고 보존 정리가 관측과 함께 지운다. API owner 전용 `GET /api/v1/account-pnl/live`·`/live/series` 는 Domain port `AccountLivePositionReadPort` 의 `JdbcAccountLivePositionReader` 가 읽기 전용 한 트랜잭션으로 조합해 낸다. web 대시보드 내 포지션 카드와 거래통계 › 현재(`/stats`)가 60초마다 읽고, 대시보드는 같은 응답의 진입 김프를 김프 카드·박스 차트에 넘긴다(#202).

같은 회차가 기준 포지션 단계 알림(`REFERENCE_STEP`, Discord PNL·SILENT, 메일 없음)도 판정한다. Domain `ReferenceStep` 이 기준 포지션 매수김프 대비 현재 김프 차이(실시간 환율)가 단계 폭(`ACCOUNT_PNL_REFERENCE_STEP_PERCENT`, 기본 0.5, 최소 0.01) 경계를 넘을 때 히스테리시스로 1회 알림을 정하고, 포지션이 없어도 직전 포지션을 기준으로 판정한다. 기준 leg·국면·단계는 `account_pnl_monitor_state`(V25 nullable 6열)에 outbox 와 같은 트랜잭션으로 저장하며, 상태에 기준이 없을 때만 Domain port `AccountReferencePositionReadPort`(`JdbcAccountPositionHistoryStore` 구현)로 #129 이력에서 부트스트랩한다.

같은 회차가 청산 근접 단계 알림(`LIQUIDATION_PROXIMITY` Discord PNL·HERE, 완화 `LIQUIDATION_EASED` Discord PNL·SILENT)도 판정한다. Domain `LiquidationProximityPolicy` 가 바이낸스 진입가→청산가 진행률의 50·60·70·80·90·95% 경계(95 = 예약 손절 지점, 가장 높은 하나, 알린 경계 10%p 아래로 재무장)를 정하고, 입력은 `ForeignPerpAccountSnapshot.positionRisk`·`symbolConfig` 이며 수동 모드·청산가 없음 회차는 판정하지 않는다. 단계는 `account_pnl_monitor_state`(V27 nullable 3열, level 95 허용 V30)에 outbox 와 같은 트랜잭션으로 저장한다.
같은 회차가 헤지 풀림(`HEDGE_BROKEN` Discord PNL·HERE)·보유 기한(`BOX_TIMEOUT` Discord PNL·SOUND)도 판정한다. Domain `PositionGuardPolicy` 가 한쪽 레그만 남은 연속 2회차(에피소드당 1회, 헤지 회복 시 재무장)와 열린 건의 보유 기한 초과를 정하고, 상태는 `account_pnl_monitor_state`(V33 5열)에 같은 version 조건부 트랜잭션으로 저장한다. 열린 건은 Domain port `AccountOpenEpisodeReadPort`(`JdbcAccountPositionHistoryStore` 구현)로 읽으며, 포지션 이력이 꺼져 있으면 `BOX_TIMEOUT` 은 나가지 않는다.

별도 Job `AccountRealizedPnlJob`(JobId `account_realized_pnl`, 5분 주기, lock `lock:account-pnl:settlement`)이 종료·축소된 포지션 건의 확정 손익을 거래소 체결 내역으로 확정한다. Domain port `KoreaSpotFillReadPort`·`ForeignPerpFillReadPort`(GET 전용 `BithumbFillHistoryPrivateAccountAdapter`·`BinanceFillHistoryPrivateAccountAdapter`, 공용 서명 클라이언트 `BithumbPrivateReadClient`·`BinanceFuturesSignedReadClient`)로 체결을 읽고 Domain `RealizedPnlPolicy` 가 계산하며, `AccountRealizedPnlStore`(`JdbcAccountRealizedPnlStore`)가 `account_position_episode` 의 nullable 확정 컬럼(V26)에 저장한다. `ACCOUNT_PNL_REALIZED_PNL_ENABLED` 로 켠다(옵션). 정산 UPDATE 와 확정 알림(`REALIZED_PNL_SETTLED`, Domain `RealizedPnlSettledContent`) outbox INSERT 는 `JdbcAccountRealizedPnlStore` 가 한 트랜잭션으로 기록한다.

확정 손익 장부(#183)는 owner 전용 읽기 경로다. API `AccountPnlLedgerController`(`GET /api/v1/account-pnl/episodes`·`/summary`) → `AccountPnlLedgerFacade` → Domain port `AccountPnlLedgerReadPort`(`JdbcAccountPnlLedgerReader`, 조회 전용, `account_position_episode` 만 읽음) 순이며, 합계·월별·누적 곡선은 Domain `AccountPnlLedgerPolicy`, 접근 판정은 `AccountPnlOwnerPolicy`(`account-pnl.owner.allowed-emails`)가 한다. 비로그인은 401, 비owner·허가 목록 없음은 404 로 fail-closed 이며 `account-pnl.seed-krw` 가 없으면 수익률을 내지 않는다. web 거래통계 › 기록(`/stats/history`, 옛 `/pnl` 은 이리로 이동)과 헤더 owner 판정이 소비한다. migration 은 없다.

`notification_delivery`를 재사용하지 않는 전용 outbox다. 조회 전용 경계는 `PrivateAccountReadOnlyArchitectureTest`가
강제하며 운영 절차는 [`docs/runbooks/account-pnl-alert.md`](../../docs/runbooks/account-pnl-alert.md)를 따른다.

### 운영 알림 (owner, 기본 켜짐·채널 준비 시)

```text
OwnerOpsSignalScheduler (30초) → OwnerOpsSignalJob (JobExecutor)
  → 환율 마지막 성공 · 최신 tick · Job 연속 실패 카운터(in-memory) 읽기 port
  → Domain OpsSignals 관측 → OpsIncidentPolicy
  → owner_alert_signal_state(version, V21) + account_pnl_mail outbox (한 트랜잭션, OwnerAlertOutbox port)
OwnerAlertDeliveryScheduler (60초) → OwnerAlertDeliveryJob → OwnerAlertDispatcher → 메일·Discord
```

환율 수집 지연·시세 수집 끊김·Job 연속 실패를 장애 시작 1회, 6시간 재알림, 복구 1회로 알린다. 채널 bean 과 전달 Job 은 PnL 모니터와 독립이며 같은 outbox 를 PnL 회차 안 디스패처와 함께 비운다(`SKIP LOCKED`·claim token). 운영 절차는 [`docs/runbooks/owner-ops-alert.md`](../../docs/runbooks/owner-ops-alert.md)를 따른다.

### 시장 알림 (owner, 기본 켜짐·채널 준비 시)

```text
OwnerMarketSignalScheduler (30초) → OwnerMarketSignalJob (JobExecutor)
  → PremiumAggregationReadPort(분·시·일 집계) · 현재 김프 · 환율 · account_pnl_latest 읽기
  → Domain PremiumSwing/Threshold/Extreme/DailySummary 정책
  → owner_market_alert_state(version, V22) + account_pnl_mail outbox (한 트랜잭션, OwnerMarketAlertStore port)
OwnerAlertDeliveryJob (60초, 위와 공용) → 메일·Discord(market 대상)
```

김프 급변·기준선 돌파·신고가/신저가·일일 요약 4종을 판정한다. 근거 데이터가 부족하면 그 판정은 쉬고 상태를 바꾸지 않는다. 실계정 순수익률은 PnL 모니터가 매 회차 `account_pnl_latest`(V22, 단일 행)에 남긴 값을 요약이 읽는다. 운영 절차는 [`docs/runbooks/owner-market-alert.md`](../../docs/runbooks/owner-market-alert.md)를 따른다.

30일 김프 박스 기준선(#159)은 별도 Job 이 계산한다.

```text
PremiumBoxBaselineScheduler (cron 매분 30초) → PremiumBoxBaselineJob (JobExecutor)
  → PremiumAggregationReadPort(23:59 분봉 선행 확인 → 30일 분봉) → Domain PremiumBoxCalculator
  → premium_box_baseline(V32, PremiumBoxStore port, 저장 뒤 갱신 없음)
  → 마감(01:00) 뒤에도 못 하면 BOX_UNAVAILABLE outbox (OPS, 날짜·쌍당 채널별 1건)
```

운영 절차는 [`docs/runbooks/owner-market-alert.md`](../../docs/runbooks/owner-market-alert.md#30일-김프-박스-기준선)를 따른다.

인프라 정지 구간 백필(#195)은 별도 Job 이 맡는다.

```text
PremiumBackfillScheduler (cron 매분 40초) → PremiumBackfillJob (JobExecutor)
  → Domain MinuteGaps(공백 분) → PremiumSourceHistoryPort(빗썸·바이낸스·Twelve Data 과거 시세)
  → PremiumBackfillWritePort: premium_minute insert-if-absent + Redis 분봉 캐시 (count=4 표식)
  → PremiumBackfillGate: 정리 전에는 일일요약·BOX_HOURLY·BOX_UNAVAILABLE 을 미룬다 (gate-max-wait 뒤 degraded 로 연다)
```

절차와 설정은 [runbook](../../docs/runbooks/owner-market-alert.md#인프라-정지-구간-김프-백필)을 따른다.

박스 진입·정리·근접 신호(#161)는 시장 알림 Job 이 판정한다. 직전 완성 분봉 close 를 당일 박스(`PremiumBoxStore`)와 `account_pnl_latest` 포지션에 견줘 `BOX_ENTRY`·`BOX_EXIT`·`BOX_APPROACH` 를 enqueue 하고, 무장 상태는 `owner_market_alert_state` 의 `lastNotifiedAt` 으로 둔다(새 테이블 없음). 박스·포지션·분봉 중 하나라도 없거나 오래되면 그 회차는 판정을 보류하고 상태를 바꾸지 않는다. 절차는 [runbook](../../docs/runbooks/owner-market-alert.md#박스-진입정리근접-신호)을 따른다.

박스 극값 알림·요약 확장(#162)도 같은 Job 이 맡는다. 직전 완성 분봉 close 가 당일 박스의 30일 최고를 넘거나 최저 아래면 `PREMIUM_BOX_EXTREME`(MARKET·SILENT·메일 없음)을 방향별 쿨다운으로 enqueue 하고, 상태는 `owner_market_alert_state` 의 `market.{pairKey}.box-extreme-high|low` 행이다(migration 없음). 일일 요약은 박스 P30·P80·폭·현재 위치와 보유 기간을 싣는다. 보유 기간은 Job 이 선택 주입받는 Domain port `AccountOpenEpisodeReadPort` 의 열린 에피소드 `opened_at` 에서 읽는다.

박스 시간당 보고(#185)도 같은 Job 이 맡는다. 박스 기능이 켜졌을 때 정시마다 `BOX_HOURLY`(MARKET·SILENT·메일 없음)를 1건 enqueue 하고, 시간당 1건은 `owner_market_alert_state` 의 `market.{pairKey}.box-hourly` `lastNotifiedAt` 정시 bucket 과 eventKey 로 보장한다(migration 없음). 박스·실계정·열린 에피소드 읽기 예외면 그 회차를 보류한다. 절차는 [runbook](../../docs/runbooks/owner-market-alert.md#박스-시간당-보고)을 따른다.

박스 조회 API(#172)는 API 쪽 Facade 가 맡는다. `GET /api/v1/premiums/box/{symbol}` 은 Domain port `PremiumBoxStore.findRange(pair, from, to)` 로 KST box_date `[from,to)`(최대 60일) 박스와 `missingDates` 를 돌려주고, `/today` 는 오늘(주입 Clock 의 Asia/Seoul 날짜) 박스와 현재 김프를 견줘 위치·거리를 낸다. `JdbcPremiumBoxStore` 는 행의 symbol·exchange 를 요청 pair 와 정확히 비교하고, 손상 행이 하나라도 있으면 부분 결과 없이 예외를 낸다. 쌍은 `MarketPair.default` 다. web 대시보드(`/`)의 김프 카드(`/today`)와 박스 차트(`/box/{symbol}`)가 소비한다(옛 `/box` 화면은 #202 에서 대시보드로 합쳤다).

알림 문구(owner 21종과 회원 김프 메일 1종)는 `domain.alertmessage` 템플릿 계층(`MailDocument`·`EmbedDocument`)이 만들고, Discord 는 embed author·fields·footer·timestamp 로 보낸다. 칸 배치는 outbox `account_pnl_mail.discord_layout`(V23)에 JSON 으로 저장하며 `NULL`·손상 행은 제목·설명 embed 로 보낸다. 문구 정본은 [message-spec](../../docs/work/alert-message-template/message-spec.md) 이다.

### 알림 구독과 전달

```text
API subscription CRUD → notification_subscription (MarketPair + revision + optimistic lock)

PremiumRealtimeJob
  → 활성 구독 threshold 평가
  → 같은 DB transaction에서 notification_delivery PENDING enqueue
  → poller: FOR UPDATE SKIP LOCKED + row별 claim token
  → transaction commit 후 SMTP
  → SENT 또는 지수형 retry → max attempts 후 FAILED
```

`event_key v2`는 subscription ID/revision, canonical pair, direction, 정규화 threshold, cooldown 기간과
window start를 포함하고 unique 제약으로 중복 enqueue를 막는다. 전달은 **at-least-once**다. SMTP 수락 후
`markSent` DB transaction이 실패하면 재전송될 수 있으므로 exactly-once를 주장하지 않는다. claim token은
stale worker의 상태 전이를 차단하고, `delivery_id` 기반 고정 `Message-ID`는 추적 보조 수단일 뿐
메일 제공자의 dedupe를 가정하지 않는다.

FAILED redrive는 공개 HTTP가 아니라 인증된 운영 DB 절차이며 actor/reason audit를 남긴다. SENT의 이메일,
제목, 본문 PII는 기본 30일 뒤 bounded batch로 scrub한다. 자세한 계약은
[`docs/runbooks/durable-notification-delivery.md`](../../docs/runbooks/durable-notification-delivery.md)를 따른다.

## 인증 경계

- Access/Refresh JWT는 issuer, audience, token type, jti, expiry를 검증한다.
- Access Token은 `Authorization: Bearer`로 전달하며 서버 blacklist에 저장하지 않는다.
- Refresh Token 원문은 HttpOnly cookie에만 두고 Redis에는 HMAC hash와 family/generation만 저장한다.
- refresh는 Redis Lua CAS로 회전하며 동시 loser를 401로 거절한다. grace 이후 재사용은 해당 family를 revoke한다.
- logout은 refresh family/cookie만 폐기한다. 이미 발급된 Access Token은 만료까지 유효하다.
- cookie endpoint(`/refresh`, `/logout`)는 Origin/Sec-Fetch-Site를 검증한다.
- method+path 공개 목록은 `PublicEndpointPolicy`가 Security와 contract test에 함께 제공한다.

전체 cookie/public endpoint 계약은
[`docs/runbooks/auth-security.md`](../../docs/runbooks/auth-security.md)를 따른다.

## Redis와 영속성

Business cache payload version은 `schema_version=2`다. Premium writer는 pair-aware v2 key만 기록한다.
기본 `BITHUMB/BINANCE` pair만 symbol-only legacy key를 읽을 수 있고, legacy hit은 TTL을 최대 5초로
줄이기만 한다. non-default pair는 legacy fallback을 사용하지 않는다. 상세 key/TTL/payload는
[`docs/runbooks/redis-contract.md`](../../docs/runbooks/redis-contract.md)가 SSOT다.

Flyway migration은 `infrastructure:common`이 소유한다. V12는 position을 비우는 immutable destructive
migration이므로 preflight 승인 없이는 실행하지 않는다. V13은 premium 저장소를 MarketPair로 확장하고,
V14는 구독 pair/revision과 durable delivery queue를 추가한다. V12 checksum/파일은 수정하지 않으며
[`docs/runbooks/v12-migration.md`](../../docs/runbooks/v12-migration.md)의 cutover 절차를 따른다.

## 관측성과 배포

- `X-Request-Id`를 응답/MDC/async 작업에 전파하고 비밀·토큰·cookie·이메일을 masking한다.
- API readiness는 MySQL/Redis, Batch readiness는 MySQL/Redis와 필수 ingestion freshness를 포함한다.
- Prometheus와 health는 별도 management port의 내부 network에서만 노출한다.
- metric tag는 bounded allowlist를 사용하고 이메일/member/token/delivery ID를 tag로 만들지 않는다.
- 배포 단위는 40자리 commit SHA image다. API가 migration/readiness를 통과한 뒤 Batch를 시작한다.
- rollback은 이전 application image로만 수행하며 DB down migration은 하지 않는다.

운영 절차는 [`docs/runbooks/observability-readiness.md`](../../docs/runbooks/observability-readiness.md),
[`docs/runbooks/metrics-alerting.md`](../../docs/runbooks/metrics-alerting.md),
[`docs/runbooks/deployment.md`](../../docs/runbooks/deployment.md)를 따른다.

## Planned capability

이 문서는 **As-Is 만** 기술한다. 개인용 PRIVATE LIVE 자동매매 계획은 별도 문서가 소유한다.

| 대상 | 문서 |
|---|---|
| 프로그램 목표·보장·안전 불변식·Phase | [`docs/work/private-live-autotrader/design.md`](../../docs/work/private-live-autotrader/design.md) |
| Phase 0 Foundation Alignment | [`docs/work/private-live-autotrader-phase-0/design.md`](../../docs/work/private-live-autotrader-phase-0/design.md) |

이 문서가 **다루지 않는 것**: 전략 실행 엔진, 거래소 private adapter, 주문·체결·reconcile,
LIVE 활성화 계약. 전부 Planned 이며 위 문서가 Phase 별 진입·종료 조건을 소유한다.

`ARCH-7` 경계에 따라 API/Web 은 owner 에게 관찰·제어 surface 를 제공하되 전략 실행과 private adapter 를
직접 구현하지 않는다. **Phase 0 시점의 API/Web 은 관찰 surface 만 갖는다** — 주문을 내는 endpoint 가 없다.

정본 identity(`ARCH-9`) 와 현재 `MarketPair` 의 차이는
[Phase 0 §5.5 identity 판정](../../docs/work/private-live-autotrader-phase-0/design.md)이 기록한다.
