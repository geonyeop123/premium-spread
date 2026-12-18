# Project Status

> Last updated: 2026-11-11, PRIVATE LIVE master specification 재작성 후 사용자 승인 대기

## Current State

| Module | 상태 | 현재 책임 |
|---|---|---|
| `apps:api` | Active | REST interfaces, Application Facade, API 조립 루트(8080/management 9080) |
| `apps:batch` | Active | thin scheduler, Application Job, Batch 조립 루트(8081/management 9081) |
| `apps:web` | Active | Next.js 대시보드(김프·내 포지션·박스 차트), 거래통계, 인증 |
| `domain` | Stable | Entity/Value/Policy/Service/Port, MarketPair와 계산 정본 |
| `infrastructure:common` | Active | JPA/JDBC, Redis business cache, Flyway V1~V28 |
| `infrastructure:api` | Active | JWT/cookie/refresh-session Security, cache warmup |
| `infrastructure:batch` | Active | 거래소/FX/WebSocket, cache/lock/metric/email adapter |
| `modules:jpa` | Stable | 표준 DataSource/JPA/auditing foundation |
| `modules:redis` | Stable | Spring Data Redis(Lettuce), key/TTL/time-series foundation |
| `supports:*` | Active | logging, monitoring, email auto-configuration |
| `architecture-tests` | Active | 모듈/계층/의존 그래프 회귀 방지 |

앱 내부 기술 adapter는 제거됐다. API Controller는 Application Facade 하나를, Batch Scheduler는
Application Job 하나를 호출한다. Application은 Domain service/port만 의존하고, infrastructure 모듈은
앱에 역의존하지 않는다.

## Infrastructure Boundary 진행 상태

- Phase 0~9 구현은 각각 commit/push와 독립 spec/code review를 완료했다.
- Phase 9 코드 후보 `ed1855b`의 GitHub Quality Gate run `29395537342`에서 compile/architecture,
  unit/coverage, API/Batch integration, ktlint/detekt, dependency/security, Docker build 7개 job이 모두 성공했다.
- Phase 10은 완료 결과 문서와 상태 문서를 마감한 뒤, 이 문서를 포함하는 closing commit 자체의 동일 7-job CI로
  최종 판정한다.
- Q-11은 저장소 기본 branch가 `dev`이고 `main`, branch protection, `production` Environment가 없어
  `NOT_CONFIGURED`다. 운영/스테이징 배포도 `NOT_DEPLOYED`이며 코드/CI 완료와 구분한다.
- 전체 상세와 Phase별 증거는 [진행 문서](planning/infrastructure-boundary/progress.md), 완료 조건별 판정은
  [결과 문서](../docs/superpowers/plans/2026-07-14-infrastructure-boundary-refactoring-result.md)에 기록한다.

## PRIVATE LIVE 프로그램 상태

- master specification을 상세 구현 계획이 아닌 상위 spec으로 재작성했고 Phase 경계를 Phase 0 Foundation Alignment,
  Phase 1 Market & Economics, Phase 2 SIMULATION + PAPER, Phase 3 PRIVATE LIVE Capability로 정리했다.
- 프로그램 문서는 `feature-workflow` 산출물 계약에 맞춰 [`docs/work/private-live-autotrader/`](../docs/work/private-live-autotrader/README.md)의
  `design.md`(스펙), `plan.md`(상위 plan), `dod.md`(완료 기준 계약서)로 정렬했다. 재작성 전 경로인
  `.ai/planning/private-live-autotrader/task_plan.md`는 더 이상 사용하지 않는다.
- 완료된 Phase -1 산출물과 acceptance 증거는 동결 대상이므로 `.ai/planning/private-live-autotrader/`와
  `docs/dod/`에 그대로 둔다. 상태축 현재값은
  [`progress.md`](planning/private-live-autotrader/progress.md)가 단독으로 소유한다.
- 현재 판정은 specification `MASTER_SPEC_REVIEWED_AWAITING_USER_APPROVAL`, software `SOFTWARE_BASELINE`,
  evidence collection `COLLECTION_NOT_READY`, activation `ACTIVATION_NOT_STARTED`다. 사용자 승인 전에는 Phase 0을
  시작하지 않는다.
- Claude 독립 리뷰 3회(A·B·C)를 반영했고 외부 관점 `codex-spec-review`는 아직 수행하지 않았다. 제품 소스 변경은
  Phase -1 이후 없다.

## PRIVATE LIVE Phase -1 상태

- secret-bearing deploy workflow는 제거했고 기존 GitHub-hosted Quality Gate만 CI 경계로 유지한다.
- Quality Gate는 `github.sha`로 묶인 image archive와 provenance evidence까지만 만들며 production/exchange credential을
  받거나 host 배포를 수행하지 않는다.
- 배포 owner는 validation/PRIVATE_LIVE host의 operator다. 검증 artifact, host registry credential, host secret source와
  `docker/deploy.sh` 실행을 host-local 경계에서 관리한다.
- Phase -1은 실제 host, secret 또는 activation을 구성하지 않았다. 운영/스테이징 배포 상태는 `NOT_DEPLOYED`다.

## 기능 상태

- WebSocket Binance/Bithumb 시세 수집과 1초 down-sample
- USD/KRW 5분 수집(Twelve Data), Premium 1초 계산, minute/hour/day 집계
- canonical `MarketPair` 기반 premium/position/notification 저장·조회
- JWT Access/rotating Refresh 인증, Redis family/session fencing
- MySQL durable notification queue, retry/stale recovery/FAILED redrive/PII scrub
- Redis pair-aware v2 key와 default-pair legacy read cutover
- DB/Redis/ingestion readiness, Prometheus, correlation ID/masking
- commit SHA image 배포와 API migration/readiness 선행, 이전 SHA rollback
- 실계정 순손익 알림(구현 완료, 기본 꺼짐, owner 로컬 실행 전용): 빗썸/바이낸스 read-only REST 조회, 순수익률 알림과
  모니터링 중단·복구 메일, 전용 outbox(`account_pnl_mail`, V18). 바이낸스 leg 는 `BINANCE_MODE=api|manual`
  로 선택(manual = env 입력 포지션 + 공개 호가, 메일에 출처 표기). owner 실 key 검산(AC13)과 manual 모드
  로컬 실행 검산(AC9)은 미완료이며
  [runbook](../docs/runbooks/account-pnl-alert.md)을 따른다
- owner 알림 채널(구현 완료, `OWNER_ALERT_*` env): 수익·정시 보고·중단·복구 알림을 종류별로 메일 및/또는 Discord webhook 으로
  라우팅(Domain `OwnerAlertKind`; #157 이후 메일은 `owner-alert.email.enabled=true` 이고 종류별 email=true override 가 있을 때만,
  `PREMIUM_SWING`·`PREMIUM_NEW_EXTREME`·`NET_PERCENT_SWING` 은 기본 Discord 도 꺼짐), `OwnerAlertDispatcher`(apps:batch)·`DiscordWebhookSenderAdapter`(infrastructure:batch),
  outbox `account_pnl_mail` 에 `channel`·Discord 컬럼과 `UNIQUE(event_key, channel)`(V19). owner Discord 수신 확인(AC13)은
  미완료이며 후속은 이슈 #89~#91이다
- owner 계정 알림 3종(#89, 구현·검증 완료, PR #94 merged `728e3f1`, AC14 (c)(d)(e) owner 확인 대기): 실계정 포지션 변경,
  순수익률 급변(정시 기준선), 미반영 항목 하루 1회 리마인더. 상태는 `account_pnl_monitor_state` 12열(V20)에
  저장하고 [runbook](../docs/runbooks/account-pnl-alert.md)에 체크리스트가 있다. 후속 후보:
  - 계정 알림이 켜진 상태의 Job save 예외·interrupt 분기 테스트
  - 평단 1원 미만 변경 시 알림 본문에서 before와 after가 같게 보이는 표시 개선
- owner 운영 알림(#91, 구현·검증 완료, PR 예정, owner 확인 대기: AC13 runbook 검토·AC14 Discord 수신): 환율 수집 지연·시세 수집
  끊김·Job 연속 실패를 장애 시작 1회, 6시간 재알림, 복구 1회로 메일 및/또는 Discord 알림. `OwnerOpsSignalJob`(30초)이 상태
  `owner_alert_signal_state`(V21)와 outbox 를 함께 저장하고 독립 `OwnerAlertDeliveryJob`(60초)이 전달한다. PnL 모니터와
  독립이다. [runbook](../docs/runbooks/owner-ops-alert.md)에 Discord 수신 체크리스트가 있다. 상위 #87 은 #88·#89·#91 완료,
  #90 구현·검증 완료, owner 확인(AC17) 대기. 후속 후보:
  - E2E 에서 전달 Job 과 PnL 회차 디스패처의 동시 전달 경합을 강제로 만드는 테스트
  - `isCancellation()` 공용화(`AccountPnlMonitorJob` 동결 해제 후)
  - MarketPair guard 의 exchange 불일치 테스트
  - infrastructure:api `RedisRefreshSessionStoreIntegrationTest` initializationError 간헐 실패 조사
  - 재시도 백오프(시도 간 최소 간격) 검토
- owner 시장 알림(#90, 구현·검증 완료, PR 예정, owner 확인 대기: AC17 Discord 수신): 김프 급변·기준선 돌파·신고가/신저가·일일
  요약을 메일 및/또는 Discord(market 대상)로 알림. `OwnerMarketSignalJob`(30초)이 상태 `owner_market_alert_state`(V22)와
  outbox 를 함께 저장하고 `OwnerAlertDeliveryJob`이 전달한다. 요약은 PnL 모니터가 남기는 `account_pnl_latest`(V22)를 읽는다.
  [runbook](../docs/runbooks/owner-market-alert.md)에 체크리스트가 있다. 상위 #87 은 #88~#91 구현·검증 완료, #90 owner 확인(AC17) 대기.
  - 30일 김프 박스 기준선(#159): `PremiumBoxBaselineJob`(매분 30초 cron)이 매일 KST 00:05 이후 전일 분봉 30일치의 진입·중간·청산
    분위수와 고저를 `premium_box_baseline`(V32)에 하루 1행 저장한다. 01:00 까지 못 하면 운영 알림 `BOX_UNAVAILABLE` 을 낸다.
    [runbook](../docs/runbooks/owner-market-alert.md#30일-김프-박스-기준선)
  - 박스 진입·정리·근접 신호(#161): `OwnerMarketSignalJob` 이 직전 완성 분봉 close 와 당일 박스·`account_pnl_latest` 포지션으로
    `BOX_ENTRY`·`BOX_EXIT`·`BOX_APPROACH`(Domain `OwnerAlertKind`)를 판정한다. 무장 상태는 기존 `owner_market_alert_state`
    의 `lastNotifiedAt` 으로 표현하며 새 migration 은 없다. 진입 알림은 Domain `BoxTransferPlanner` 로 이동 금액을 계산해 싣는다.
    설정은 `owner-alert.market.box.{leverage,approach-margin,position-max-age,transfer-fee-usdt}`.
    [runbook](../docs/runbooks/owner-market-alert.md#박스-진입정리근접-신호)
  - 박스 극값 알림·일일 요약 확장(#162, 구현 완료, PR 예정): 새 owner 알림 `PREMIUM_BOX_EXTREME`(MARKET·SILENT·메일 없음)은 직전 완성 분봉
    close 가 당일 박스 30일 최고 초과/최저 미만이면 방향별 쿨다운(`OWNER_ALERT_BOX_EXTREME_COOLDOWN`, 기본 1d)으로 알린다.
    상태는 `owner_market_alert_state`(`market.{pairKey}.box-extreme-high|low`)이며 migration 은 없다. 일일 요약에 박스 P30·P80·폭·현재 위치와
    보유 기간(열린 에피소드 `opened_at`, `AccountOpenEpisodeReadPort` 선택 주입)을 더했다. API·Redis 무변경.
    [설계](../docs/work/issue-162-box-extreme-summary/design.md)와 [runbook](../docs/runbooks/owner-market-alert.md)
  - 박스 구간·오늘 위치 조회 API(#172): 공개 `GET /api/v1/premiums/box/{symbol}?from&to`(KST box_date `[from,to)`, 최대 60일, 박스 목록과
    `missingDates`)와 `GET /api/v1/premiums/box/{symbol}/today`(항상 200, 박스·현재 김프·위치·진입/정리 거리, 위치·거리는 박스 ∧ 현재값 ∧ 신선(≤10초)일 때만)를
    더했다. 의미 오류는 422 `INVALID_PREMIUM_INPUT`, 형식 오류·누락은 400 `INVALID_ARGUMENT`. Domain port `PremiumBoxStore.findRange` 를 추가했고
    migration 은 없다. 샘플은 `http/api/premiums.http`.
  후속 후보:
  - `WebSocketConnectionManagerRegressionTest` stop/reconnect 기존 flaky
  - 기준선 돌파 쿨다운 또는 히스테리시스 하한(히스테리시스 0/작은 값에서 flapping 가능)
  - PnL 최신값 기록 중 취소 시 `Skipped` 처리(현재는 기록을 건너뛰고 deliver 진행)
  - 태스크 리뷰에서 미룬 테스트 보강 묶음(창 경계 정각·KST 자정, 대칭 경로, 동시성 중간 예외 등)
- 실계정 알림 자산 칸(#105, 구현·검증 완료, PR 예정, 사람 확인 AC8·AC9 머지 후 배포 환경에서 대기): 수익·정시 알림에
  메일 `■ 자산`, Discord 2칸+2칸(총 자산·바이낸스 증거금+손익 / 잔여 금액·USDT 원화가)을 추가했다(#140 이후 `바이낸스 증거금+손익` 칸은 없고
  바이낸스 블록 `평가액`이 증거금+손익, 새 줄 `포지션 규모`가 notional·레버리지). 빗썸 `/v1/accounts`
  KRW 잔고와 `/v1/ticker`(KRW-BTC,KRW-USDT), 바이낸스 `/fapi/v3/account` 1회(전용 timeout 1.5초, `-1021` 미재시도)를
  쓰며 실패는 adapter 안에서 null + WARN 으로 흡수해 순손익·중단 판정에 영향이 없다. 공통 Discord 렌더러의 2칸 행 뒤
  채움 칸을 non-inline 행 끊기 칸(U+200B)으로 바꿔 시장·운영 알림에도 적용된다. Flyway/Redis/API 무변경.
  [설계](../docs/work/account-balance-alert/design.md)와 [runbook](../docs/runbooks/account-pnl-alert.md)을 따른다.
  - 바이낸스 위험 지표(#138): api 모드 포지션이 열려 있을 때 `/fapi/v3/positionRisk` 위험 필드와 서명 GET `/fapi/v1/symbolConfig`
    (레버리지·마진 모드, 1.5초 단발)를 `ForeignPerpAccountSnapshot.positionRisk`·`symbolConfig`(nullable)에 싣는다. 실패는 그 항목만 null + WARN
    (`BINANCE_POSITION_RISK`·`BINANCE_SYMBOL_CONFIG`). 알림 형식·API·DB·Redis 무변경.
    [설계](../docs/work/issue-138-binance-risk-metrics/design.md)를 따른다.
- 환율 제공자 Twelve Data 교체(#93, 구현·검증 완료, PR #99, AC8 로컬 운영 실기동 관찰 완료 — 주말 동작 미관찰):
  수집 5분·허용 공백 30분(`FxIngestionFreshness`)·캐시 TTL 40분을 테스트와 기동 검증으로 묶었다.
  [설계](../docs/work/fx-provider-twelve-data/design.md)와 [runbook](../docs/runbooks/deployment.md)을 따른다. 후속 후보:
  - 환율 클라이언트 `overallDeadline` 공식이 시도당 connect+responseTimeout+body timeout(8s)이 아니라 5s로 계산되어, max-retries override 시 block deadline이 먼저 끊을 수 있음
  - Twelve Data가 한도 초과를 HTTP 200 + code 429로 줄 때 metric이 contract로 집계됨(rate_limited 분리 후보)
  - `exchange_rate.rate DECIMAL(10,4)` 대 캐시 `toPlainString` 전체 정밀도 차이
- Quality Gate Docker build 시간 단축(#107, 구현·로컬 검증 완료, PR CI 실측·머지 뒤 관찰 대기): 이미지 3개를
  `7a. Docker image (<component>)` matrix 로 병렬 build 하고 `7. Docker image build` 가 만료되지 않은 part 3개를 확인한 뒤
  기존 `docker-images-<sha>` artifact 로 조립한다. buildkit `cache-to` 는 dev push 에서만 쓰고 PR 은 dev cache 를 읽기만 한다.
  `Actions cache PR cleanup`(PR 종료 시 그 merge ref cache 전부 삭제)과 `Actions cache stale cleanup`(매일, dev 의 `gradle-*`
  cache 중 dev 활동 기준 3일 미접근 삭제, 수동 실행은 기본 dry-run)을 추가했다. buildkit cache 는 blob 이 없으면 build 가
  실패하므로 일정 삭제하지 않는다. 종료된 PR #106/#108/#109 cache 4.6GB 를 수동 삭제해 저장소 cache 사용량이 약 11.0GB 에서
  6.43GB 가 됐다. [설계](../docs/work/docker-build-time/design.md)와 [runbook](../docs/runbooks/deployment.md)을 따른다.
- apps/web 의존성 주기 갱신(#98, 설정 추가, 첫 갱신 PR 은 머지 뒤 관찰): `.github/dependabot.yml` 이 `apps/web` npm 갱신
  PR 을 매주 `dev` 대상으로 만든다. `next`·`eslint-config-next` 는 한 그룹으로 함께 올라가며, 두 버전이 다르면
  `ci/quality-gate-contract-test.sh` 가 1번 잡을 실패시킨다. 운영(누가·언제 머지)은 [runbook](../docs/runbooks/deployment.md)을 따른다.
- apps/web overrides 재검토(#97, 머지 완료(PR #117)): `apps/web/package.json` 의 `overrides` 14개를 모두
  제거했다. 제거해도 audit high 이상이 생기지 않았다. 재도입 조건은 [runbook](../docs/runbooks/deployment.md)을, 항목별 판정은
  [설계](../docs/work/issue-97-web-npm-overrides/design.md)를 따른다.
- apps/web Node 24 전환(#118, 구현·로컬 검증 완료(⑩ T1/T2 7/7 PASS @ e3a1a97), PR CI 대기): CI 6번 잡과 `apps/web/Dockerfile` 두 stage를 Node 24
  (`node:24-alpine`, digest 고정)로 올리고 `engines.node` `^24.15.0`·`@types/node` `^24`·jsdom 30을 적용했다. 네 곳의 Node
  major가 갈리면 `ci/quality-gate-contract-test.sh`가 1번 잡을 실패시킨다. 갱신 절차는 [runbook](../docs/runbooks/deployment.md)을 따른다.
- apps/web 트래킹 조회 훅 분리(#96, 구현 완료, 화면과 훅은 #197 에서 삭제): 트래킹 목록·상세 페이지의 조회를
  전용 훅으로 옮기고, #82 D7의
  `react-hooks/set-state-in-effect` override를 `apps/web/eslint.config.mjs`에서 제거했다(#82의 후속 해소). 백엔드·API 계약 변경은 없다.
  [설계](../docs/work/issue-96-trackings-fetch/design.md)를 따른다.
- apps/web 디자인 기반(#173, 구현 완료, PR 대기): 다크 기본 테마와 헤더 토글(localStorage `ps-theme`, `<head>` 인라인
  스크립트로 첫 그림 깜빡임 방지), `globals.css` 두 모드 토큰(의미 색·`--chart-*`), 공통 `StatTile`·숫자 표기 `src/lib/format.ts`,
  sticky Header를 추가했다. 대시보드 차트는 이중 y축을 없애고 김프·환율 두 패널로 나눠 visible logical range 와 크로스헤어를
  동기화한다. 컴포넌트의 hex 직기입은 vitest `src/lib/noHexColors.test.ts` 가 막는다. 웹 vitest 는 9파일 58개다.
  백엔드·API·DB·배치 변경은 없다. [설계](../docs/work/issue-173-web-design-foundation/design.md)를 따른다.
- apps/web 나머지 화면 디자인 적용(#175, 구현 완료, PR 대기): 로그인·회원가입은 가운데 단일 패널과 버튼 위 오류 문구(D21),
  포지션 목록·상세는 36px 행·숫자 열 오른쪽 정렬 tabular·`StatTile` 요약·상태 배지(D22)로 바꿨다. 손익 색은 gross 손익·손익률만
  총 손익 부호(이익 `--up`, 손실 `--down`)로 칠하고 프리미엄 차이·현재 프리미엄은 중립이다. Tailwind 기본 팔레트 색 클래스 직기입은
  vitest `src/lib/noPaletteColors.test.ts` 가 막는다(웹 vitest 10파일 60개). 동작·API 변경은 없다.
  [정본 설계](../docs/work/kimp-box-chart-ui/design.md) D21·D22 를 따른다.
- apps/web 박스 화면(#174, 구현 완료, PR 대기): `/box` 라우트를 추가했다. 오늘 타일(현재 김프·박스 안 위치·P30/P80 까지 %p),
  박스 차트(김프 패널에 P30·P50·P80 계단선, 30일 고저 점선, 진입/정리 구간 음영 primitive, 결손 날은 투명 점으로 숨김)와 환율 패널을
  논리 범위로 동기화하고, 1시간(30일)·1분(24시간, 10초 폴링)을 전환하며 로딩·오류·빈 상태를 보인다. "오늘 박스 · 최근 7일" 표도 둔다.
  대시보드에 다섯째 타일 "박스 안 위치"(`/box` 링크)와 헤더 "박스" 메뉴를 더했다. #172 의 `GET /api/v1/premiums/box/{symbol}`·
  `/today` 를 소비하며 API·DB·배치 변경은 없다. lightweight-charts 5.3 은 whitespace 지점에서 선을 끊지 않아 정본 설계 D15 를
  투명 점 방식으로 고쳤다(CR2). [설계](../docs/work/issue-174-web-box-screen/design.md)를 따른다.
- 박스권 시간당 알람(#185, 구현 완료): 새 owner 알림 `BOX_HOURLY`(MARKET·SILENT·메일 없음)를 `OwnerMarketSignalJob` 이 박스 기능이 켜졌을 때
  정시마다 1회 보낸다(직전 시간 59분 분봉 도착 또는 정시+5분 grace). 상태는 `owner_market_alert_state`(`market.{pairKey}.box-hourly`)이며
  migration·API 변경은 없다. 실계정 금액이 매시간 market 채널에 나가므로 공유 시 `OWNER_ALERT_BOX_HOURLY_DISCORD=none`.
  [설계](../docs/work/issue-185-box-hourly-alert/design.md)와 [runbook](../docs/runbooks/owner-market-alert.md#박스-시간당-보고)
- 박스권 시간당 알람 현재 김프 대기(#187, 구현 완료): `BoxHourlyPolicy.ready` 가 직전 분봉과 신선한 현재 김프(10초 이내)가 모두 있을 때만
  보낸다. 정시+5분까지는 30초 주기로 재시도하고(보류 사유는 INFO 로그) 이후엔 현재 김프 `확인 불가`로 보낸다(WARN 로그).
  `RedisTtl.PREMIUM` 을 5초에서 15초로 늘렸고(`PremiumCacheTtlContractTest`) `OWNER_MARKET_SIGNAL_STARTUP_DELAY`(기본 10초)를 더했다.
  API·DB 변경은 없다. [runbook](../docs/runbooks/owner-market-alert.md#박스-시간당-보고)과 [Redis 계약](../docs/runbooks/redis-contract.md)을 따른다.
- 실계정 알림 매수김프 분모 수정(#192, 구현 완료): `HedgeQuote.entryPremiumPercent` 가 매수김프를 (K0 − F0·E) ÷ K(현재 한국 청산가)로
  계산하며 `AccountPnlBreakdown.of`(HOLDING)와 `PositionObservation.flat`(FLAT)이 쓴다. 이전 분모는 K0 였다. API·DB·Redis 변경은 없다.
  [runbook](../docs/runbooks/account-pnl-alert.md)을 따른다.
- apps/web 박스 차트 과거 구간 불러오기(#181, 구현·검증 완료): 김프 패널을 왼쪽 끝으로 끌면 과거를 한 덩어리씩
  앞에 붙인다(1시간봉 30일·1분봉 24시간 단위, 상한 1시간봉 365일·1분봉 7일). 덩어리마다 `/premiums/aggregation`·`/premiums/box` 를
  함께 받고 `BoxChartSession` 이 폴링과 과거 조회를 직렬화한다. API·DB·Redis 변경은 없다.
  [설계](../docs/work/issue-181-box-history-load/design.md)를 따른다.
- apps/web 대시보드 김프 카드 컴포넌트(#200, #196 화면 개편 wave 1, 구현 완료, PR 대기): `PremiumCardView`·5초 폴링 `PremiumCard`
  (`components/dashboard/PremiumCard.tsx`)와 `lib/dashboard/premiumCard.ts`·`premiumCardApi.ts` 를 새 파일로만 추가했다. 페이지에는 아직
  붙이지 않았고, 연결과 옛 `PremiumDisplay`·`DashboardBoxTile`·`BoxTodayTiles` 제거는 wave 3(#202)에서 한다. API·DB·Redis 변경은 없다.
  [설계](../docs/work/issue-200-premium-card/design.md)를 따른다.
- apps/web 내 포지션 카드·거래통계 화면(#201, #196 화면 개편 wave 2, 구현 완료, PR 대기): `PositionCardView`·60초 폴링 `PositionCard`
  (`components/position/`, owner 로그인 때만·404면 렌더 없음)와 `/stats`(현재 탭, `/account-pnl/live`·`/live/series` 60초 폴링)·`/stats/history`
  (기존 `PnlScreen`)·owner 전용 탭을 새 파일로만 추가했다. 대시보드 연결, 헤더 메뉴(/stats), 옛 `/pnl`·`/box`·`/trackings` 정리는
  wave 3(#202)에서 한다. API·DB·Redis 변경은 없다. [설계](../docs/work/issue-201-position-stats/design.md)를 따른다.
- apps/web 박스 차트 표시 토글·봉/선·1일봉·백필 봉(#199, 구현 완료, 상위 #196): `BoxChart` 에 토글 칩(김프·P30·P50·P80·최고/최저·
  내 진입 김프·환율, 선택은 localStorage `premium-spread.box-chart.toggles.v1`)과 봉/선 전환(기본 봉, 상승 `--up`·하락 `--down`),
  간격 1분·1시간·1일(1일은 박스 API 60일 한도 때문에 56일 창)을 더했다. 꺼진 계열은 축 범위에서도 빠지고, 분당 평균 표본 수 4 이하
  구간은 백필 봉(속 빈 봉·옅은 배경·"백필 구간" 라벨)으로 구분한다. 대시보드 페이지에 붙이는 일은 #202. API·DB·Redis 변경은 없다.
  [설계](../docs/work/issue-199-dashboard-chart/design.md)를 따른다.
- apps/web 메뉴·주소·대시보드 조립과 옛 화면 정리(#202, #196 화면 개편 wave 3 — 마지막, 구현 완료, PR 대기): 헤더 메뉴를 대시보드(`/`)·
  거래통계(`/stats`, owner 만)로 바꾸고, `/` 를 김프 카드 + 내 포지션 카드(owner 만, 아니면 김프 카드 전체 폭) 한 줄 + 박스 차트로 조립했다.
  `PositionCard` 가 `/account-pnl/live` 의 진입 김프를 `onEntryPremium` 으로 알려 김프 카드·차트에 넘긴다(같은 API 이중 폴링 없음).
  옛 `/box`→`/`, `/pnl`→`/stats/history`, `/trackings`(+하위)→`/stats` 는 `next.config.ts` redirects(307)다. `app/box`·`app/pnl`,
  `PremiumDisplay`·`PremiumChart`·`DashboardBoxTile`·`BoxTodayTiles`·`BoxTable`·`lib/box/boxTable` 을 지웠다. API·DB·Redis 변경은 없다.
  [설계](../docs/work/issue-202-dashboard-assembly/design.md)를 따른다.
- apps/web access token 만료 뒤 401 재발급·재시도(#211, 구현 완료, PR 대기): `apiClient`(`lib/api.ts`)가 401을 받으면 single-flight
  refresh 뒤 원 요청을 1회 재시도한다(인증 입구 경로 제외). refresh 가 4xx 로 거절되면 로그아웃, 네트워크·5xx 면 토큰을 유지한다.
  refresh·로그인·로그아웃은 세션 락(탭 안 순서 큐 + Web Locks)으로 직렬화한다. 세션 복원은 401 일 때만 로그아웃하고 그 밖엔
  토큰·로딩을 유지한 채 2s→30s 백오프로 재시도하며, 다른 회원 토큰을 받으면 재요청 없이 사용자 정보를 다시 불러온다.
  백엔드·API·DB·Redis 변경은 없다. [설계](../docs/work/issue-211-web-token-refresh-retry/design.md)를 따른다.
- apps/web 쓰지 않는 코드 제거·중복 통합·신선도 판정(#223, 구현·검증 완료, PR 대기): 응답 `Date` 헤더로 서버 시각 offset 을 기록하는
  `serverClock` 으로 김프 카드 신선도를 판정한다(PC 시계가 어긋나도 맞다). 손익 차트 `NetPnlChart`·`PnlCurveChart` 를 `PnlLineChart` 로
  합쳐 폴링이 사용자가 맞춘 줌을 되돌리지 않는다(처음 데이터를 받을 때만 fitContent). 손익 접근 판별이 일시 실패하면 30초 뒤 다시 판별한다.
  `axios`·`public/` svg·안 쓰는 export 를 지우고, 포맷터·KST 헬퍼·상태 표식을 `lib/format.ts`·`lib/time.ts`·`lib/status.ts` 로 모았고
  `StatsCurrent`·`BoxChart` 를 분할했다. 표시 변경: 0.5원 미만 원화 손익이 `+0원`(초록)에서 `0원`(중립색)으로 바뀐다.
  백엔드·API·DB·Redis 변경은 없다. [설계](../docs/work/issue-223-web-cleanup/design.md)를 따른다.
- 인프라 정지 구간 김프 시세 자동 백필(#195, 구현 완료, PR 대기): batch `PremiumBackfillJob`(cron 매분 40초)이 기동 직후와 10분마다
  lookback(7일) 안의 분봉 공백을 빗썸·바이낸스·Twelve Data 과거 시세로 채운다(`premium_minute` insert-if-absent + Redis 분봉 캐시, `count=4`).
  `PremiumBackfillGate` 가 정리 전에는 일일 요약·`BOX_HOURLY`·`BOX_UNAVAILABLE` 을 미루고 `gate-max-wait`(30분) 뒤 degraded 로 연다.
  설정 `premium-backfill.*`. migration·API·Redis 계약 변경은 없다. [설계](../docs/work/issue-195-premium-outage-backfill/design.md)와
  [runbook](../docs/runbooks/owner-market-alert.md#인프라-정지-구간-김프-백필)을 따른다.
- apps/web 내 포지션 카드 펀딩 수익 게이지(#235, 구현·검증 완료, PR 대기): 순수 함수 `fundingGauge`(`lib/account/positionView.ts`)가
  펀딩 수익(원화·USDT)과 수수료 합계(진입 2 + 정리 예상 2) 대비 회수율(채움 0~100 클램프)을 계산하고, `FundingGauge` 가 3줄 막대 아래에
  붙는다(3줄 막대 값·순서·스케일 불변, 색 토큰 `--funding`). 펀딩 미확보는 "미확보", 펀딩 0 이하는 "회수 없음"이다. API·DB·Redis 변경은 없다.
  [설계](../docs/work/issue-235-funding-gauge/design.md)를 따른다.
- 실계정 포지션 기록과 매분 관측 이력(#129, 구현·검증 완료, PR 예정, owner 로컬 실계정 확인 AC8 대기): 모니터 회차가 상태를
  저장한 뒤 포지션 건(0→0)·사건(OPENED/INCREASED/REDUCED/ADJUSTED/CLOSED)·매분 관측(HOLDING/FLAT)을 `account_position_episode`·
  `account_position_event`·`account_pnl_observation`(V24)에 남긴다. 기록 실패·취소는 회차 결과에 영향이 없고
  `ACCOUNT_PNL_POSITION_HISTORY_ENABLED`(기본 true)로 끈다. API·Redis 무변경.
  [설계](../docs/work/issue-129-position-history/design.md)와 [runbook](../docs/runbooks/account-pnl-alert.md)을 따른다. 후속 #130·#131 이
  이 저장 기반을 읽는다. #139 는 HOLDING 관측과 같은 트랜잭션에 바이낸스·한국 leg 관측을
  `account_foreign_leg_observation`·`account_korea_leg_observation`(V28)에 더한다(수동 모드는 바이낸스 행 없음, 미반영 값은 NULL).
- 기준 포지션 대비 단계 알림(#131, 구현·검증 완료, PR 예정): 새 owner 알림 `REFERENCE_STEP`(Discord PNL·SILENT, 메일 없음).
  기준 포지션 매수김프 대비 현재 김프 차이(실시간 환율)가 단계 폭(`ACCOUNT_PNL_REFERENCE_STEP_PERCENT`, 기본 0.5, 최소 0.01)
  경계를 넘을 때마다 히스테리시스로 1회 알림하고, 포지션이 없는 기간도 직전 포지션을 기준으로 판정한다. 상태는
  `account_pnl_monitor_state` nullable 6열(V25, CHECK 포함)에 outbox 와 원자 저장하고, 기준이 없을 때만 Domain port
  `AccountReferencePositionReadPort` 로 #129 이력에서 부트스트랩한다. API·Redis 무변경.
  [설계](../docs/work/issue-131-reference-position-step-alert/design.md)와 [runbook](../docs/runbooks/account-pnl-alert.md)을 따른다.
- 청산 근접 단계 알림(#141, 구현·검증 완료, PR 예정; #157 이후 `LIQUIDATION_PROXIMITY` 는 메일 없이 Discord PNL·HERE): 새 owner 알림 `LIQUIDATION_PROXIMITY`(도입 당시 메일 + Discord PNL·SOUND)와
  `LIQUIDATION_EASED`(Discord PNL·SILENT, 메일 없음). 바이낸스 진입가→청산가 진행률이 50~90% 경계(10% 단위)를 넘을 때
  가장 높은 경계 하나만 알리고, 한 단계 아래로 내려가면 재무장하며 완화 알림 1건을 보낸다. 상태는
  `account_pnl_monitor_state` nullable 3열(V27, CHECK 포함)에 outbox 와 원자 저장한다. 수동 모드·청산가 없음 회차는 판정하지 않는다.
  API·Redis 무변경. [설계](../docs/work/issue-141-liquidation-proximity-alert/design.md)와
  [runbook](../docs/runbooks/account-pnl-alert.md)을 따른다.
- 청산 근접 95% 단계(#158, 구현·검증 완료, PR 예정): 경계에 95(예약 손절 지점, 3배면 진입가 +31.2%)를 더했다. 95 알림 제목은
  `청산 근접 95% · 예약 손절 곧 발동 — 빗썸 매도 준비`, 재무장 폭 10 그대로(95 는 85 밑). V30 이 CHECK 허용 level 에 95 를 더한다.
  라우팅·API·Redis 무변경. [설계](../docs/work/issue-158-liquidation-95/design.md)
- 헤지 풀림·보유 기한 알림(#163, 구현 완료, PR 예정): 새 owner 알림 `HEDGE_BROKEN`(Discord PNL·HERE)과 `BOX_TIMEOUT`(Discord PNL·SOUND), 둘 다 메일 없음.
  한쪽 레그만 남은 상태가 연속 2회차면 에피소드당 1건(헤지 회복 시 재무장), 열린 건이 `OWNER_ALERT_BOX_MAX_HOLD_DAYS`(기본 60일)를 넘으면 1건 알린다.
  상태는 `account_pnl_monitor_state` 5열(V33)에 outbox 와 원자 저장하고, 열린 건은 Domain port `AccountOpenEpisodeReadPort` 로 읽는다.
  포지션 이력이 꺼져 있으면 `BOX_TIMEOUT` 은 나가지 않는다. API·Redis 무변경.
  [설계](../docs/work/issue-163-hedge-box-timeout-alert/design.md)와 [runbook](../docs/runbooks/account-pnl-alert.md)을 따른다.
- 실계정 열린 포지션 실시간 조회(#198, 구현 완료): owner 전용 `GET /api/v1/account-pnl/live`(보유 중 상세 또는 보유 없음 요약)와
  `/live/series?from&to`(열린 건 관측 시계열, 최대 1440점)를 추가했다(비로그인 401, 비owner 404, 잘못된 범위 400). batch 모니터 회차가 HOLDING 관측과 함께
  거래소별 손익·비용 분해를 `account_pnl_observation_breakdown`(V34)에 저장하고, api 는 `JdbcAccountLivePositionReader` 가 읽기 전용 한 트랜잭션으로 조합한다.
  V34 이전 관측은 `observation.breakdown` 이 null 이다. [설계](../docs/work/issue-198-account-live-position/design.md)와 [runbook](../docs/runbooks/account-pnl-alert.md)의 "V34 배포 순서 (#198)" 절을 따른다.
- 확정 손익(#130, 구현 완료, owner 확인 AC10 대기): 배치 Job `AccountRealizedPnlJob`(`account_realized_pnl`, 5분,
  lock `lock:account-pnl:settlement`)이 종료·축소된 포지션 건의 확정 손익을 빗썸·바이낸스 체결 내역(GET 전용)으로 확정해
  `account_position_episode` nullable 컬럼(V26)에 저장한다. `ACCOUNT_PNL_REALIZED_PNL_ENABLED`로 켠다. API·Redis 무변경.
  [설계](../docs/work/issue-130-realized-pnl/design.md)와 [runbook](../docs/runbooks/account-pnl-alert.md)의 "확정 손익 (#130)" 절을 따른다.
- 확정 손익 장부(#183, 구현 완료): owner 전용 `GET /api/v1/account-pnl/episodes`·`/summary`(비로그인 401, 비owner 404)와 web `/pnl` 화면,
  owner 일 때만 보이는 헤더 "손익" 메뉴. 허가 목록은 `account-pnl.owner.allowed-emails`, 시드는 `account-pnl.seed-krw`다.
  정산 Job 은 확정 시 `REALIZED_PNL_SETTLED` 알림(기본 pnl·무음·메일 없음)을 정산 UPDATE 와 한 트랜잭션으로 남긴다. migration 무변경.
  [설계](../docs/work/issue-183-pnl-ledger/design.md)와 [runbook](../docs/runbooks/account-pnl-alert.md)의 "확정 손익 장부 (#183)" 절을 따른다.
- 관측 이력 보존 정리(#148, 구현 완료): 배치 Job `AccountObservationRetentionJob`(`account_observation_retention`, fixedDelay 1h,
  lock `lock:account-pnl:observation-retention`)가 `observed_at` 이 보존 기간(`ACCOUNT_PNL_OBSERVATION_RETENTION`, 기본 365d)보다 오래된
  `account_pnl_observation` 과 그 레그 관측 행을 1000행씩(회차당 최대 50배치) 삭제한다. 건·사건 테이블은 지우지 않으며 삭제는 되돌릴 수 없다.
  보존 기간이 `account-pnl-monitor.realized-pnl.max-age` + 1일 이하이면 batch 가 시작하지 않는다. API·Redis·migration 무변경.
  [설계](../docs/work/issue-148-observation-retention/design.md)와 [runbook](../docs/runbooks/account-pnl-alert.md)의 "보존 정리 (#148)" 절을 따른다.
- batch 종료 시 운영 알림 오탐 정리(#135, 구현 완료): `JobExecutor`가 루트 컨텍스트 `ContextClosedEvent`(HIGHEST_PRECEDENCE)를 받은 뒤
  새 실행은 락 없이 `Skipped("shutdown")`, 진행 중 실행의 Failure(timeout·Redis/DB 중단·인터럽트 포함)는 `SKIPPED("shutdown")`으로
  기록해 `BATCH_JOB_FAILED` 운영 알림과 연속 실패 카운트를 건드리지 않는다. Binance/Bithumb WebSocket client도 같은 이벤트에서
  Redis lifecycle stop 전에 멈추고 이후 payload는 버린다. API·Redis·DB 무변경.
  [설계](../docs/work/issue-135-shutdown-false-alerts/design.md)와 [owner 운영 알림 runbook](../docs/runbooks/owner-ops-alert.md)을 따른다.
- 포지션 기록 기능 삭제(#197, 구현·검증 완료, PR 대기): 포지션 기록 API·http 샘플·web 포지션 기록 화면과 기록 오류 코드 4개를 삭제하고,
  거래 준비 prepare 응답의 직전 기록 필드와 "보유 중 기록이 있으면 거절" 검사를 제거했다. `position` 테이블과 거래 준비 무효화 사유의
  기록 사건 값(저장된 행 로딩용)은 남기며 Flyway 는 무변경이다. 설계는 `docs/work` 아래 issue-197 디렉터리의 `design.md` 를 따른다.
- 티커 적재·김프 계산 POST endpoint 삭제(#212, 구현·검증 완료, PR 대기): `POST /api/v1/tickers`와 `POST /api/v1/premiums/calculate/{symbol}`(Controller·Facade·Criteria/Result/Request/Response)을 삭제하고,
  공개 규칙 `GET /api/v1/tickers/**`도 `PublicEndpointPolicy`에서 지웠다. `PublicEndpointPolicy.isPublic(request)`는 보안 필터 체인과 같은 `PublicEndpoint.requestMatcher()`로 판정한다.
  DB·Redis schema 와 batch·web 은 무변경이며, 남은 ApplicationError 코드(`TICKER_NOT_FOUND`·`INVALID_TICKER`·`INVALID_QUOTE`)와 도메인 `TickerService`·`PremiumService` 메서드는 후속 작업으로 남긴다.
  [설계](../docs/work/issue-212-remove-ticker-premium-post/design.md)를 따른다.
- premium seconds member 에 관측 epoch 추가·history ZSet 제거(#214, 구현·검증 완료, PR 대기): 같은 값의 초 단위 김프가 같은 member 로 덮여 분봉 open·count·avg 가 틀어지던 버그를 고쳤다.
  새 member 는 `{epochMs}:rate:koreaPrice:foreignPrice:fxRate` 이고 reader 는 옛 `rate:koreaPrice:foreignPrice:fxRate` 도 함께 읽는다. 새 형식은 epoch 가 score 와 정확히 같아야 하고 그 밖의 형식은 corrupt 로 본다.
  premium history ZSet(`premium:{pair}:history`)의 쓰기·읽기·key·TTL 은 제거했다. minutes 형식과 집계 Job 은 무변경이고 DB·migration 도 무변경이다.
  롤백 절차는 [runbook](../docs/runbooks/redis-contract.md)을, 설계는 [설계](../docs/work/issue-214-premium-seconds-member-epoch/design.md)를 따른다.
- domain 미사용 코드 삭제·중복 병합(#218, 구현 완료, 동작 보존 리팩터링): 쓰는 곳 없는 Ticker/Premium 집계·쓰기 port 5개, `DeliveryStatus`, `ExchangeRateService`, `PremiumPolicy.calculateRate` 등을 지우고 중복 헬퍼를 한 곳으로 모았으며 `LedgerEpisode.status` 를 `LedgerEpisodeStatus` enum 으로 바꿨다. API·DB·Redis·알림 문구 무변경. [설계](../docs/work/issue-218-domain-cleanup/design.md)를 따른다.
- supports·build 정리(#222, 구현·검증 완료, PR 대기): 항상 0이던 Prometheus gauge(`premium.rate.current`·`ticker.price.current`·`fx.rate.current`)와
  미사용 `StructuredLogger`·`BatchHealthIndicator`를 삭제했다. 텍스트 로그의 stack trace 마스킹을 추가하고 `io.premiumspread` DEBUG를 prd 밖으로 옮겼다.
  readiness 정책이 모르는 `spring.application.name`이면 기동에 실패한다. `modules:jpa`의 domain 의존을 제거했고, 테스트 JVM 기본 timezone을 UTC로 바꿨다.
  TestIsolation 아키텍처 테스트의 구멍 3개를 막았고 coverage exclusion을 실제 매칭에 맞게 정정했다.
  [설계](../docs/work/issue-222-supports-build-cleanup/design.md)를 따른다.
- batch Job 실행 정책 정리(#220, 구현·검증 완료, PR 리뷰 대기): Slack `BATCH_JOB_FAILED`를 JobId × 예외 클래스 단위로 억제하고 `BATCH_JOB_RECOVERED` 복구 알림을 추가했다.
  Job lock 기본값은 `DefaultJobConfigProvider` 한 곳으로, FX pair 는 `batch.market.fx-base/fx-quote` 한 곳으로 모았고 bare `scheduling.enabled` 지원과 테스트 전용 경로를 제거했다.
  규칙은 [owner 운영 알림 runbook](../docs/runbooks/owner-ops-alert.md)을 따른다.
- 김프 조회 REST 계약 정리(#219, 구현·검증 완료, PR 대기): history 는 `[from,to)` 최대 24h(넘으면 `to-24h`로 보정), aggregation 은 `{data}`만 반환(`hasMore` 삭제)하고 interval별 최대 범위(1m 24h·1h 30d·1d 365d)를 `to` 쪽에서 보정하며 `to`가 속한 버킷은 제외한다. `from >= to` 는 400 `INVALID_ARGUMENT`.
  #212 후속 항목을 해소해 ApplicationError 코드(`INVALID_TICKER`·`INVALID_QUOTE`·`TICKER_NOT_FOUND`·`STALE_PREMIUM_SNAPSHOT`)와 `PremiumService`·`NotificationSubscription` 의 symbol-only 메서드를 삭제했다(MarketPair 만 identity).
  `CacheWarmupService` 는 `ReadPathWarmupService` 로 바꿨고(캐시를 채우지 않음), `:infrastructure:api:integrationTest` 태스크를 추가했다.
  [설계](../docs/work/issue-219-api-premium-contract/design.md)를 따른다.
- ticker 집계 currency identity 수정(#239, 구현 완료): `ticker_minute`·`ticker_hour`·`ticker_day` unique key 에 currency 를 넣고(V35) upsert 가 `currency` 를 갱신하지 않으며, cache miss fallback 은 거래소 region(KOREA→KRW, 그 외 USD)의 currency 로만 집계·ticker 를 조회한다. [설계](../docs/work/issue-239-ticker-aggregate-currency-key/design.md)를 따른다.

## Migration 상태와 소유권

| Migration | 내용 | 상태/주의 |
|---|---|---|
| V1~V11 | 초기 ticker/premium/position/member/aggregation/notification subscription | immutable 적용 이력 |
| V12 | `position`을 한국 Long + 해외 Short pair로 재구성 | `TRUNCATE` 포함 immutable 예외; preflight/승인 없이 실행 금지 |
| V13 | premium snapshot/집계에 MarketPair 컬럼/index/unique 추가 | 기본 BITHUMB/BINANCE backfill, pair-aware 저장 정본 |
| V14 | 구독 pair/revision/optimistic lock + `notification_delivery` | durable delivery queue 정본 |
| V18 | `account_pnl_monitor_state`, `account_pnl_mail` | 실계정 손익 알림 전용 상태·outbox |
| V19 | `account_pnl_mail` 에 `channel`·Discord 컬럼, `UNIQUE(event_key, channel)` | owner 알림 채널(메일·Discord) 확장 |
| V20 | account_pnl_monitor_state 에 owner 계정 알림 상태 12열 | 포지션 변경·순수익률 급변·미반영 리마인더 상태 |
| V21 | `owner_alert_signal_state` 신규 | owner 운영 알림 신호별 장애 상태(additive, 롤백 SQL 없음) |
| V22 | `owner_market_alert_state`·`account_pnl_latest` 신규 | owner 시장 알림 신호별 상태, 실계정 최신 순수익률(additive, 롤백 SQL 없음) |
| V23 | `account_pnl_mail.discord_layout` 추가 | owner 알림 Discord embed 칸 배치 보존(additive nullable, 롤백 SQL 없음). API(Flyway) 먼저 배포 |
| V24 | `account_position_episode`·`account_position_event`·`account_pnl_observation` 신규 | 실계정 포지션 건·사건·매분 관측 이력(additive, 롤백 SQL 없음, 열린 건 1개 unique). API(Flyway) 먼저 배포 |
| V25 | `account_pnl_monitor_state` 에 기준 포지션 단계 상태 nullable 6열 + CHECK | 기준 leg·국면·단계(additive, 롤백 SQL 없음). API(Flyway) 먼저 배포 |
| V26 | `account_position_episode` 에 확정 손익 nullable 컬럼 추가 | 거래소 체결 기반 확정 손익(additive, 롤백 SQL 없음). API(Flyway) 먼저 배포 |
| V27 | `account_pnl_monitor_state` 에 청산 근접 상태 nullable 3열(`liquidation_side`·`liquidation_entry_price`·`liquidation_level`) + CHECK | 청산 근접 단계 알림 상태(#141, additive, 롤백 SQL 없음). API(Flyway) 먼저 배포 |
| V28 | `account_foreign_leg_observation`·`account_korea_leg_observation` 신규 | HOLDING 관측별 바이낸스·한국 leg 관측(#139, CREATE TABLE only, 롤백 SQL 없음). API(Flyway) 먼저 배포 |
| V31 | `account_pnl_latest` 에 현금 nullable 3열(`bithumb_krw_balance`·`binance_available_usdt`·`bithumb_usdt_price_krw`) | 박스 진입 알림용 현금 스냅샷(#160, additive, 롤백 SQL 없음). **API(Flyway) 먼저 배포** — batch 가 먼저 뜨면 `find()`/`record()` SELECT 가 실패해 일일 요약이 쉰다 |
| V32 | `premium_box_baseline` 신규 | 30일 김프 박스 기준선(#159, 날짜·pair 당 1행, 저장 뒤 갱신 없음, CREATE TABLE only, 롤백 SQL 없음). API(Flyway) 먼저 배포 |
| V33 | `account_pnl_monitor_state` 에 헤지 풀림·보유 기한 상태 5열(`guard_episode_id`·`unhedged_rounds`·`hedge_broken_sent`·`box_timeout_sent`·`guard_closed_observed_at`) + CHECK | 헤지 풀림·보유 기한 알림 상태(#163, additive, 롤백 SQL 없음, 이전 binary 는 새 열을 무시). **API(Flyway) 먼저 배포** — batch 가 먼저 뜨면 상태 로드가 실패한다 |
| V34 | `account_pnl_observation_breakdown` 신규 | HOLDING 관측의 거래소별 손익·비용 분해(#198, CREATE TABLE only, 롤백 SQL 없음, 보존 정리가 관측과 함께 삭제). **API(Flyway) 먼저 배포** — batch 가 먼저 뜨면 HOLDING 회차의 breakdown INSERT 가 실패해 그 회차 이력이 롤백된다 |
| V35 | `ticker_minute`·`ticker_hour`·`ticker_day` unique key 를 `(exchange, symbol, currency, {unit}_at)` 로 교체 | currency identity 보존(#239, 한 ALTER 에서 ADD+DROP, 데이터 변환 없음, 롤백 SQL 없음). API(Flyway) 먼저 배포 |

- migration 파일과 Flyway 실행 owner는 `infrastructure:common`, runtime 실행 owner는 API 하나뿐이다.
- Batch Flyway는 항상 비활성이다.
- V12 로컬 상태는 `APPLIED`, 운영/스테이징은 존재하지 않아 `NOT_DEPLOYED`다.
- 향후 새 환경은 `docker/preflight-v12.sh`와
  [`docs/runbooks/v12-migration.md`](../docs/runbooks/v12-migration.md)를 먼저 수행한다.
- rollback은 application image만 이전 SHA로 되돌리며 DB down migration을 수행하지 않는다.

## Known Issues / Explicit Limits

1. 현재 운영/스테이징 환경은 없다. `prd` profile과 host-local runbook은 향후 환경의 계약이며 실제 host 배포와
   activation은 별도 operator 실행 증거가 있어야 완료로 판정한다.
2. Batch runtime은 `batch.market`의 한 MarketPair만 수집한다. DB/Redis/API identity는 다중 pair를 구분하지만
   여러 pair 동시 ingestion은 별도 확장 작업이다.
3. 이메일 전달은 at-least-once다. SMTP 수락 후 DB mark 실패 시 중복 메일이 가능하다.
4. logout은 Refresh Token/cookie를 폐기한다. 이미 발급된 Access Token은 TTL까지 유효하다.
5. V12는 destructive migration이다. 기존 row가 있는 환경은 backup, 업무 mapping 승인, backfill 검증과
   cutover 없이 자동 실행할 수 없다.
6. Premium symbol-only legacy Redis key는 기본 pair에서만 최대 5초 read window로 호환한다. writer는 v2 key만
   쓰므로 legacy key에 의존하는 외부 consumer가 있다면 cutover 전에 제거해야 한다.
7. Docker app과 local `bootRun`을 동시에 실행하면 8080/8081 port가 충돌한다.
   local 프로필도 Hibernate `validate`이므로 batch는 api의 Flyway migration이 끝난 뒤(readiness UP) 기동한다.
8. Quality Gate 6번 잡의 `ci/run-npm-audit.sh`는 실시간 advisory DB를 조회한다. `apps/web` lockfile이 그대로여도
   새 advisory가 공개되면 다시 실패한다(#82에서 23건 해소). #98에서 Dependabot 주기 갱신(주 1회, `dev` 대상)을 도입해
   실패 기간을 줄이지만 advisory 공개와 갱신 PR 머지 사이의 실패는 남는다. 운영은 [`deployment.md`](../docs/runbooks/deployment.md)를 따른다.
   #97에서 `overrides`를 모두 제거했다. 2026-11-07 기준 moderate `minimatch`(GHSA-g3hv-75wg-m249)와 low
   `deepmerge`(GHSA-gcqx-w48m-w2h4)가 devDependency 경로(eslint·typescript-eslint·shadcn CLI)에 남아 있다. 게이트(high 이상)를
   막지 않으며 상위 갱신을 기다린다.
9. #105 자산 알림의 사람 확인 AC8(Discord 배치·세로 여백 육안)·AC9(실 key 값 검산)은 머지 후 배포 환경에서 수행한다(대기).
   체크리스트는 [`account-pnl-alert.md`](../docs/runbooks/account-pnl-alert.md)에 있다.
10. #107 AC7·AC8(cleanup workflow 실제 삭제·일정 실행)은 머지 뒤 관찰 대기다. AC7 표본은 cache 가 남은 PR 이 닫힐 때만 생긴다.
11. #129 AC8(owner 로컬 실계정에서 포지션 이력 행 확인)은 대기다. 확인 쿼리는 [`account-pnl-alert.md`](../docs/runbooks/account-pnl-alert.md)의 "포지션 이력" 절에 있다.
12. #130 AC10(owner 실계정에서 확정 손익 값 확인)은 대기다. `JobExecutor`가 취소를 Failure로 변환하는 문제 중 앱 종료 때 생기는 경우는
    #135에서 `SKIPPED(shutdown)`으로 정리했다. timeout·lock 상실로 인한 취소는 운영 신호라 의도적으로 Failure로 남긴다. 7일보다 오래된 지정가 주문의 왕복은 체결 조회 범위 밖이라 확정 값이 틀릴 수 있는 잔여 위험이 있다.

## 운영 정본

- 시스템 구조: [`.ai/architecture/ARCHITECTURE_DESIGN.md`](architecture/ARCHITECTURE_DESIGN.md)
- 설정/profile: [`docs/runbooks/configuration-profiles.md`](../docs/runbooks/configuration-profiles.md)
- Redis: [`docs/runbooks/redis-contract.md`](../docs/runbooks/redis-contract.md)
- Auth: [`docs/runbooks/auth-security.md`](../docs/runbooks/auth-security.md)
- Notification: [`docs/runbooks/durable-notification-delivery.md`](../docs/runbooks/durable-notification-delivery.md)
- Migration: [`docs/runbooks/v12-migration.md`](../docs/runbooks/v12-migration.md)
- Deploy/Rollback: [`docs/runbooks/deployment.md`](../docs/runbooks/deployment.md)
- Metrics/Alert: [`docs/runbooks/metrics-alerting.md`](../docs/runbooks/metrics-alerting.md)
