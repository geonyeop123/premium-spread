# 실계정 순손익 알림 Runbook

## 목적과 범위

- owner 의 실계정(빗썸 현물 롱 + 바이낸스 선물 숏) 헤지 포지션의 **순수익률·순수익금**을 1분마다 계산해, 1% 이상이면
  메일·Discord 로 알린다. 모니터링이 5분 넘게 멈추면 중단 메일, 다시 살아나면 복구 메일을 보낸다.
  이 알림들은 기본으로 Discord 로 간다. 메일은 이 문서의 owner 알림 채널 절에 적은 명시적 opt-in(`OWNER_ALERT_EMAIL_ENABLED=true` + 종류별 `_EMAIL=true`)을 했을 때만 온다.
- **조회 전용이다. 주문·출금·이체 API 를 호출하지 않고 구현하지도 않는다.** key 에도 해당 권한을 주지 않는다.
- owner PC 로컬에서 `apps:batch` 로 실행한다. 기본값은 꺼짐이다.

### master spec 이탈 고지

이 기능은 PRIVATE LIVE master spec(`LIVE-1`, `ACT-1`→`ACT-2` 순서)과 의도적으로 어긋난다. owner 가 master spec 을
나중에 이 구현 결과로 고치기로 결정했다. 상세는 [design.md §0.1](../work/live-account-pnl-alert/design.md)을 따른다.

## Key 발급

| 거래소 | 허용할 권한 | 제한 |
|---|---|---|
| 빗썸 | **조회(자산·주문 조회) 권한만**. 주문·출금 권한 off | **허용 IP = 현재 집 공인 IP** |
| 바이낸스 (USDS-M 선물) — **api 모드에서만 필요** | **Enable Reading 만** — 포지션·체결·펀딩·수수료율과 계정 잔고(`/fapi/v3/account`) 조회가 모두 이 권한이다. 선물 거래·출금·이체 off | 가능하면 IP 제한 |

- 집 공인 IP 가 바뀌면 빗썸이 `401 NotAllowIP` 로 거부한다. 중단 메일 `빗썸 인증 실패(허용 IP 확인)` 의 가장 흔한 원인이다.
- key 는 이 저장소·이슈·PR·채팅·메일 어디에도 붙여넣지 않는다.

## 환경변수

값은 모두 placeholder 다. 실제 값은 문서·source·`application*.yml` 에 쓰지 않는다.

| 이름 | 필수 | 설명 | 예시 |
|---|---|---|---|
| `ACCOUNT_PNL_MONITOR_ENABLED` | 예 | 기능 플래그. 기본 `false`. `true` 일 때만 Job 이 뜬다 | `true` |
| `ACCOUNT_PNL_ALERT_RECIPIENT` | 메일 채널을 쓸 때만(`OWNER_ALERT_EMAIL_ENABLED=true`(대소문자·앞뒤 공백 무관) ∧ `NOTIFICATION_EMAIL_ENABLED=true`) | 메일 수신 주소 | `owner@example.com` |
| `BITHUMB_ACCESS_KEY` | 예 | 빗썸 조회 key | `<bithumb-access-key>` |
| `BITHUMB_SECRET_KEY` | 예 | 빗썸 조회 secret | `<bithumb-secret-key>` |
| `BINANCE_MODE` | 아니오 | 바이낸스 leg 방식. 기본 `api`. `api`\|`manual`(대소문자 무관). 그 밖의 값이면 기동 실패(기능이 켜져 있을 때 — `ACCOUNT_PNL_MONITOR_ENABLED=true` 이고 현재 모드의 필수값·채널(메일 또는 Discord 가 하나 이상 쓰일 때)·scheduling 이 모두 만족돼 설정이 바인딩될 때) | `api` |
| `BINANCE_API_KEY` | **api 모드에서만** 예 | 바이낸스 읽기 key | `<binance-api-key>` |
| `BINANCE_SECRET_KEY` | **api 모드에서만** 예 | 바이낸스 읽기 secret | `<binance-secret-key>` |
| `BINANCE_MANUAL_*` 5종 | **manual 모드에서만**(수량·진입가) | 수동 입력 포지션. 아래 "바이낸스 수동 입력 모드" 절 | — |
| `NOTIFICATION_EMAIL_ENABLED` | 메일 채널을 쓸 때 필요 | 메일 발송 활성. 기본 `false`. Discord 만 쓰면 꺼 둬도 된다 | `true` |
| `OWNER_ALERT_EMAIL_ENABLED` | 아니오 | owner 알림 메일 채널 요청. 기본 `false`. `true`(대소문자·앞뒤 공백 무관) 일 때만 켜지고 미설정·빈 값·그 밖의 값은 꺼짐. 실제 사용은 `NOTIFICATION_EMAIL_ENABLED=true` 도 필요 | `true` |
| `OWNER_ALERT_DISCORD_ENABLED` | 아니오 | owner 알림 Discord 채널 요청. 기본 `false`. `true` 면 webhook 을 하나 이상 설정해야 한다 | `true` |
| `OWNER_ALERT_DISCORD_WEBHOOK_PNL` | Discord 를 쓸 때 셋 중 하나 이상 | **비밀**. pnl 채널 webhook URL(https). 아래 "owner 알림 채널" 절 | `<discord-webhook-url-pnl>` |
| `OWNER_ALERT_DISCORD_WEBHOOK_MARKET` | 〃 | **비밀**. market 채널 webhook URL(https) | `<discord-webhook-url-market>` |
| `OWNER_ALERT_DISCORD_WEBHOOK_OPS` | 〃 | **비밀**. ops 채널 webhook URL(https) | `<discord-webhook-url-ops>` |
| `MAIL_HOST` / `MAIL_PORT` | 메일 채널을 쓸 때 | SMTP 서버 | `smtp.example.com` / `587` |
| `MAIL_USERNAME` / `MAIL_PASSWORD` | 메일 채널을 쓸 때 | SMTP 계정 | `<smtp-user>` / `<smtp-password>` |
| `ALERT_EMAIL_FROM` | 메일 채널을 쓸 때 | 발신 주소 | `alert@example.com` |
| `BATCH_SCHEDULING_ENABLED` | 아니오 | 기본 `true`. `false` 면 Scheduler 가 함께 꺼진다 | `true` |
| `ACCOUNT_PNL_HOURLY_REPORT_ENABLED` | 아니오 | 정시 보고(메일·Discord) 생성 on/off. 기본 `true`, `false` 면 정시 보고를 끈다(모니터가 켜져 있을 때만 의미 있다) | `true` |
| `ACCOUNT_PNL_POSITION_HISTORY_ENABLED` | 아니오 | 포지션 이력(`account_position_episode`·`account_position_event`·`account_pnl_observation`·`account_foreign_leg_observation`·`account_korea_leg_observation`) 기록 on/off. 기본 `true`, `false` 면 이 기록만 끄고 알림은 그대로다. `false` 여도 보존 정리는 멈추지 않는다(별도 `ACCOUNT_PNL_OBSERVATION_RETENTION_ENABLED`). 아래 "포지션 이력" 절 | `true` |
| `ACCOUNT_PNL_OBSERVATION_RETENTION_ENABLED` | 아니오 | 보존 기간이 지난 관측·레그 행 삭제 Job(#148) on/off. 기본 `true`. 모니터·이력 기록 on/off 와 무관하다. **삭제는 되돌릴 수 없다.** 아래 "보존 정리 (#148)" 절 | `true` |
| `ACCOUNT_PNL_OBSERVATION_RETENTION` | 아니오 | 관측 보존 기간. 기본 `365d`. `account-pnl-monitor.realized-pnl.max-age`(기본 `90d`) + 1일 이하이면 batch 가 기동 실패 | `365d` |
| `ACCOUNT_PNL_OBSERVATION_RETENTION_BATCH_SIZE` | 아니오 | 한 트랜잭션에서 지우는 관측 행 수. 기본 `1000`, 범위 `1`~`10000` | `1000` |
| `ACCOUNT_PNL_OBSERVATION_RETENTION_MAX_BATCHES_PER_RUN` | 아니오 | 회차당 최대 배치 수. 기본 `50`, 범위 `1`~`10000` | `50` |
| `ACCOUNT_PNL_OBSERVATION_RETENTION_INTERVAL` | 아니오 | 정리 Job 실행 간격(fixedDelay). 기본 `1h` | `1h` |
| `ACCOUNT_OBSERVATION_RETENTION_LOCK_KEY` | 아니오 | 정리 Job 분산 락 key. 기본 `lock:account-pnl:observation-retention` | `lock:account-pnl:observation-retention` |
| `ACCOUNT_OBSERVATION_RETENTION_LEASE` | 아니오 | 정리 Job 락 lease. 기본 `150s` | `150s` |
| `ACCOUNT_OBSERVATION_RETENTION_TIMEOUT` | 아니오 | 정리 Job 실행 timeout. 기본 `120s` | `120s` |
| `ACCOUNT_PNL_MONITOR_FIXED_RATE` | 아니오 | 실행 주기(ms). 기본 `60000` | `60000` |
| `ACCOUNT_PNL_SWING_THRESHOLD_PERCENT` | 아니오 | 순수익률 급변 임계값(%p, 양수). 기본 `0.5`. 0 이하면 기동 실패 | `0.5` |
| `ACCOUNT_PNL_REFERENCE_STEP_PERCENT` | 아니오 | 기준 포지션 대비 단계 알림의 단계 폭(%p, 양수). 기본 `0.5`. 0 이하이거나 0.01 미만이면 기동 실패(김프 정밀도가 0.01%p 이고 더 좁으면 단계 계산이 넘칠 수 있다). 아래 "기준 포지션 대비 단계" 절 | `0.5` |
| `ACCOUNT_PNL_REALIZED_PNL_ENABLED` | 아니오 | 정리한 포지션의 확정 손익 정산 Job(5분 주기) on/off. 기본 `true`, `false` 면 정산만 끄고 모니터·알림은 그대로다. 아래 "확정 손익" 절 | `true` |
| `ACCOUNT_PNL_REMINDER_HOUR` | 아니오 | 미반영 리마인더 판정을 시작하는 시각(`Asia/Seoul` 시, `0`~`23`). 기본 `9`. 범위 밖이면 기동 실패 | `9` |
| `ACCOUNT_PNL_MANUAL_FUNDING_STALE_DAYS` | 아니오 | 수동 펀딩 값을 "미갱신"으로 보는 일수(양의 정수). 기본 `3`. 0 이하면 기동 실패 | `3` |
| `OWNER_ALERT_BOX_MAX_HOLD_DAYS` | 아니오 | 보유 기한 알림(`BOX_TIMEOUT`)의 기한 일수(`owner-alert.market.box.max-hold-days`). 기본 `60`. 0 이하면 기동 실패. 아래 "헤지 풀림·보유 기한 (#163)" 절 | `60` |

- 플래그가 `true` 여도 모드별 필수 env 중 하나라도 비면 Job 은 뜨지 않는다.
  - 공통: `BITHUMB_ACCESS_KEY`, `BITHUMB_SECRET_KEY`
  - 메일 채널을 쓸 때만: `ACCOUNT_PNL_ALERT_RECIPIENT` (메일 채널을 쓰면 `api`·`manual` 모두 모드별 필수값에 더해진다)
  - `api` 모드: 공통 + `BINANCE_API_KEY`, `BINANCE_SECRET_KEY`
  - `manual` 모드: 공통 + `BINANCE_MANUAL_SHORT_QUANTITY`, `BINANCE_MANUAL_ENTRY_PRICE` (바이낸스 key 불필요)
- 누락 시 batch 로그에 다음 WARN 이 한 줄 남고 Job 은 뜨지 않는다. 비어 있는 **env 이름**만 나오며 설정 값은 나오지 않는다.

  ```text
  account-pnl-monitor enabled but required settings missing; monitor not started: binanceMode=manual, missing=[BINANCE_MANUAL_ENTRY_PRICE]
  ```

  `binanceMode` 는 `api` 또는 `manual`, `missing` 은 비어 있는 env 이름 목록이다. 이 WARN 은 `api` 모드에도 적용된다.
- 종류별 override env(`OWNER_ALERT_{KIND}_EMAIL`·`_DISCORD`·`_PUSH`)는 아래 "owner 알림 채널" 절 표를 본다.
- 채널 기동 판정(메일 채널 = `OWNER_ALERT_EMAIL_ENABLED=true`(대소문자·앞뒤 공백 무관) ∧ `NOTIFICATION_EMAIL_ENABLED=true`, Discord 채널 = `OWNER_ALERT_DISCORD_ENABLED=true` ∧ webhook 1개 이상).
  **기본 구성에서는 Discord 설정이 필수**다. `OWNER_ALERT_EMAIL_ENABLED` 가 기본 꺼짐이라 Discord 도 없으면 채널이 하나도 준비되지 않아 owner 알림 전달·운영 알림·계좌 모니터가 시작되지 않는다.
  - **쓸 수 있는 채널이 하나도 없으면 모니터가 시작되지 않는다.** 이때 batch 로그에
    `account-pnl-monitor enabled but no owner alert channel ready; monitor not started` WARN 이 남는다.
  - **`OWNER_ALERT_DISCORD_ENABLED=true` 인데 webhook 이 하나도 없으면 모니터가 시작되지 않는다.** 이때 다음 WARN 이 남는다.

    ```text
    owner-alert discord enabled but no webhook configured; monitor not started: set one of [OWNER_ALERT_DISCORD_WEBHOOK_PNL, OWNER_ALERT_DISCORD_WEBHOOK_MARKET, OWNER_ALERT_DISCORD_WEBHOOK_OPS]
    ```
  - 메일 채널만 꺼지고(`OWNER_ALERT_EMAIL_ENABLED=true` 인데 `NOTIFICATION_EMAIL_ENABLED` 가 true 가 아님) Discord 가 쓸 수 있으면 **Discord 만으로 기동**하고 WARN 1회가 남는다.

    ```text
    owner-alert email enabled but NOTIFICATION_EMAIL_ENABLED is not true; email channel off
    ```
  - Discord 가 쓸 수 있으면 기동 INFO 가 남는다. 값은 URL 이 아니라 대상별 `set` 또는 `fallback(PNL|MARKET|OPS)` 다.

    ```text
    owner-alert discord webhooks: pnl=set, market=fallback(PNL), ops=set
    ```

## owner 알림 채널 (메일·Discord)

owner 알림(실계정 순손익 4종, 계정 알림 8종, 운영 알림 4종)은 메일과 Discord webhook 두 채널로 보낼 수 있다. 알림 하나는 켜진 채널 수만큼 outbox 행이 되고 채널별로 따로 재시도한다.
**기본은 Discord 만이다(#157).** 모든 종류의 기본 메일이 꺼져 있고 `OWNER_ALERT_EMAIL_ENABLED` 도 기본 꺼짐이라, 기본 구성에서는 Discord 설정이 필수다.

**채널 bean 은 PnL 모니터와 독립이다(#91).** 메일·Discord sender 는 batch scheduling 이 켜져 있고 채널 구성이 ready 이면 PnL 모니터를 꺼도 뜬다(운영 알림용).
독립 전달 Job(60초 주기, `OwnerAlertDeliveryJob`)이 PnL 모니터 회차와 별개로 같은 outbox(`account_pnl_mail`)를 비운다. PnL 모니터가 켜져 있으면 회차 안 디스패처와 전달 Job 이
같은 outbox 를 claim 하지만 `SKIP LOCKED`·`claim_token` fencing 으로 이중 발송은 없다. outbox 에는 운영 알림 행도 섞인다. 운영 알림은 [owner-ops-alert.md](owner-ops-alert.md)를 따른다.

### webhook 만들기

1. Discord 서버에서 채널 설정 → 연동 → 웹후크 → 새 웹후크 → **웹후크 URL 복사**.
2. 용도별 채널 3개(pnl·market·ops)를 권장한다. pnl 은 계정 알림, ops 는 운영 알림, market 은 시장 알림 4종([owner-market-alert.md](owner-market-alert.md))이 쓴다.
3. env 에 넣는다(`OWNER_ALERT_DISCORD_ENABLED=true` + 아래 webhook). 설정하지 않은 대상은 `PNL → MARKET → OPS` 순서의 **첫 설정 대상**으로 간다.
   - 하나만 만들면 모든 알림이 그 채널로 온다.
   - 두 개만 만들면(예: pnl·ops) 빠진 대상(market)은 그 순서의 첫 설정 대상(pnl)으로 간다.

**webhook URL 은 비밀번호와 같다.** URL 만 있으면 누구나 그 채널에 글을 쓸 수 있다. 유출되면 Discord 에서 그 웹후크를 삭제하고 새로 만든다. 셸 history·스크린샷·로그
공유에 주의한다(위 `### credential 취급` 참조). 이 기능은 URL 을 DB·로그·예외 메시지에 남기지 않는다.

### 기본 라우팅

| 알림 | Discord 대상 | 알림 방식 | 메일 |
|---|---|---|---|
| 수익 알림(`PROFIT`) | pnl | 무음 | **아니오** |
| 정시 보고(`HOURLY_REPORT`) | pnl | 무음 | **아니오** |
| 모니터링 중단(`MONITORING_OUTAGE`) | ops | 소리 | **아니오** |
| 모니터링 복구(`MONITORING_RECOVERED`) | ops | 소리 | **아니오** |
| 포지션 변경(`POSITION_CHANGED`) | pnl | 무음 | **아니오** |
| 순수익률 급변(`NET_PERCENT_SWING`) | 없음(기본 꺼짐) | — | **아니오** |
| 미반영 리마인더(`UNRECOVERED_REMINDER`) | pnl | 무음 | **아니오** |
| 환율 수집 지연(`FX_INGESTION_DELAYED`) | ops | 소리 | **아니오** |
| 시세 수집 끊김(`MARKET_STREAM_DOWN`) | ops | 소리 | **아니오** |
| Job 연속 실패(`JOB_CONSECUTIVE_FAILURES`) | ops | 소리 | **아니오** |
| 운영 복구(`OPS_RECOVERED`) | ops | 무음 | **아니오** |
| 김프 급변(`PREMIUM_SWING`) | 없음(기본 꺼짐) | — | **아니오** |
| 기준선 돌파(`PREMIUM_THRESHOLD_CROSSED`) | market | 소리 | **아니오** |
| 신고가·신저가(`PREMIUM_NEW_EXTREME`) | 없음(기본 꺼짐) | — | **아니오** |
| 일일 요약(`DAILY_SUMMARY`) | market | 무음 | **아니오** |
| 박스 기준선 계산 불가(`BOX_UNAVAILABLE`) | ops | 소리 | **아니오** |
| 박스 진입 신호(`BOX_ENTRY`) | market | `@here` | **아니오** |
| 박스 정리 신호(`BOX_EXIT`) | pnl | `@here` | **아니오** |
| 박스 진입선 근접(`BOX_APPROACH`) | market | 무음 | **아니오** |
| 기준 포지션 대비 단계(`REFERENCE_STEP`) | pnl | 무음 | **아니오** |
| 청산 근접(`LIQUIDATION_PROXIMITY`) | pnl | `@here` | **아니오** |
| 청산 위험 완화(`LIQUIDATION_EASED`) | pnl | 무음 | **아니오** |
| 헤지 풀림(`HEDGE_BROKEN`) | pnl | `@here` | **아니오** |
| 보유 기한(`BOX_TIMEOUT`) | pnl | 소리 | **아니오** |
| 박스 극값(`PREMIUM_BOX_EXTREME`) | market | 무음 | **아니오** |
| 확정 손익(`REALIZED_PNL_SETTLED`) | pnl | 무음 | **아니오** |
| 박스 시간당 보고(`BOX_HOURLY`) | market | 무음 | **아니오** |

- **27종 모두 기본 메일이 없다(#157).** 메일은 메일 채널이 준비되고(`OWNER_ALERT_EMAIL_ENABLED=true`) 그 종류에 `OWNER_ALERT_{KIND}_EMAIL=true` 를 준 때만 간다. 예전의 "Discord 가 꺼져 있으면 모두 메일로 폴백" 은 없다.
- **메일만 쓰는 구성(예외)**: `OWNER_ALERT_EMAIL_ENABLED=true` + `NOTIFICATION_EMAIL_ENABLED=true` + `ACCOUNT_PNL_ALERT_RECIPIENT` + 받을 종류마다 `OWNER_ALERT_{KIND}_EMAIL=true` 가 모두 있어야 한다. 종류별 `_EMAIL=true` 없이 메일 채널만 켜면 기동은 되지만 메일 행은 0개다.
- **끈 3종(`PREMIUM_SWING`·`PREMIUM_NEW_EXTREME`·`NET_PERCENT_SWING`)**: 기본은 Discord 도 꺼져 있다. 판정·상태 저장(쿨다운)은 그대로 돌고 outbox 행만 0개다. `OWNER_ALERT_{KIND}_DISCORD=<대상>` 으로 다시 켠다. 이때 `_PUSH` 를 주지 않으면 SOUND 다(무음·`@here` 는 `_PUSH` 로 지정).
- 푸시 변경(#157): 포지션 변경·수익 알림 `@here`→무음, 기준 포지션 단계 소리→무음, 청산 근접 소리→`@here`.
- 운영 알림 4종은 [#91](https://github.com/geonyeop123/premium-spread/issues/91) 에서, 계정 알림 3종은 [#89](https://github.com/geonyeop123/premium-spread/issues/89) 에서, 시장 알림 4종은 [#90](https://github.com/geonyeop123/premium-spread/issues/90) 에서 이 표에 추가됐다([owner-ops-alert.md](owner-ops-alert.md), [owner-market-alert.md](owner-market-alert.md)).
- PnL 모니터는 매 회차 최신 순수익률을 `account_pnl_latest`(단일 행, V22)에 남긴다. 일일 요약 전용이며 이 저장이 실패해도 모니터 결과·알림에는 영향이 없다.
  - V31부터 같은 행에 현금 3값(빗썸 원화 잔고·Binance 사용 가능 USDT·빗썸 USDT/KRW 가격)도 성공 회차마다 남긴다(수동 모드는 Binance 값 null, 조회 실패한 값만 null, 이전 값은 이어 쓰지 않는다). 갱신은 조건부다: 새 `calculated_at` 이 저장된 값과 같거나 늦을 때만 모든 열을 갱신하고 더 이른 기록은 무시한다.
  - **되돌리기 주의:** V31 적용 뒤 batch 를 이전 버전으로 되돌리면 이전 SQL 이 현금 열을 남긴 채 `calculated_at` 만 갱신한다. 오래된 현금 값에 새 시각이 붙는다.
  - **복구:** 시계 오류 등으로 `calculated_at` 이 미래인 행이 생기면 그 시각까지 기록이 무시된다. `DELETE FROM account_pnl_latest WHERE id = 1` 로 지우면 다음 회차에 다시 채워진다.
- **무음** = 알림 소리·배지 없이 채널에만 쌓인다. **`@here`** = 채널 멤버 전원에게 알림이 간다. **소리** = 일반 알림.

### 종류별 override env

기본 라우팅을 종류별로 바꾼다. `{KIND}` 는 `PROFIT`·`HOURLY_REPORT`·`MONITORING_OUTAGE`·`MONITORING_RECOVERED`·`POSITION_CHANGED`·`NET_PERCENT_SWING`·`UNRECOVERED_REMINDER`·`FX_INGESTION_DELAYED`·`MARKET_STREAM_DOWN`·`JOB_CONSECUTIVE_FAILURES`·`OPS_RECOVERED`·`PREMIUM_SWING`·`PREMIUM_THRESHOLD_CROSSED`·`PREMIUM_NEW_EXTREME`·`DAILY_SUMMARY`·`REFERENCE_STEP`·`LIQUIDATION_PROXIMITY`·`LIQUIDATION_EASED`·`BOX_UNAVAILABLE`·`HEDGE_BROKEN`·`BOX_TIMEOUT`·`BOX_ENTRY`·`BOX_EXIT`·`BOX_APPROACH`·`PREMIUM_BOX_EXTREME`·`REALIZED_PNL_SETTLED`·`BOX_HOURLY` 27개. 값은 앞뒤 공백·대소문자를 무시하고 빈 값 = 지정 안 함.
잘못된 값이면 기동이 실패한다(오류에는 key 만 찍히고 값은 찍히지 않는다).

| env | 값 | 의미 |
|---|---|---|
| `OWNER_ALERT_{KIND}_EMAIL` | `true`\|`false` | 그 종류의 메일 on/off. 기본은 전 종류 꺼짐이라 받으려면 `true` 를 주고 메일 채널(`OWNER_ALERT_EMAIL_ENABLED=true`)도 준비돼야 한다 |
| `OWNER_ALERT_{KIND}_DISCORD` | `pnl`\|`market`\|`ops`\|`none` | Discord 대상 변경. `none` 이면 그 종류는 Discord 로 가지 않는다 |
| `OWNER_ALERT_{KIND}_PUSH` | `silent`\|`sound`\|`here` | 알림 방식 변경 |

예: 정시 보고를 소리로 받기 `OWNER_ALERT_HOURLY_REPORT_PUSH=sound`, 중단을 pnl 채널로 `OWNER_ALERT_MONITORING_OUTAGE_DISCORD=pnl`,
정시 보고도 메일로 받기 `OWNER_ALERT_HOURLY_REPORT_EMAIL=true`(메일 채널이 준비된 경우).
기준 포지션 단계 알림(`reference-step`)도 같은 형식이다: `OWNER_ALERT_REFERENCE_STEP_EMAIL`·`OWNER_ALERT_REFERENCE_STEP_DISCORD`·`OWNER_ALERT_REFERENCE_STEP_PUSH`.
청산 근접(`liquidation-proximity`)·완화(`liquidation-eased`)도 같다: `OWNER_ALERT_LIQUIDATION_PROXIMITY_{EMAIL,DISCORD,PUSH}`·`OWNER_ALERT_LIQUIDATION_EASED_{EMAIL,DISCORD,PUSH}`.
헤지 풀림(`hedge-broken`)·보유 기한(`box-timeout`)도 같다: `OWNER_ALERT_HEDGE_BROKEN_{EMAIL,DISCORD,PUSH}`·`OWNER_ALERT_BOX_TIMEOUT_{EMAIL,DISCORD,PUSH}`.
박스 극값(`premium-box-extreme`, 시장 알림 #162)도 같다: `OWNER_ALERT_PREMIUM_BOX_EXTREME_{EMAIL,DISCORD,PUSH}`. 기본 market·무음·메일 없음이며 절차는 [owner-market-alert](owner-market-alert.md)를 따른다.
박스 시간당 보고(`box-hourly`, 시장 알림 #185)도 같다: `OWNER_ALERT_BOX_HOURLY_{EMAIL,DISCORD,PUSH}`. 기본 market·무음·메일 없음이며 실계정 금액이 매시간 나가므로 채널 공유 시 `OWNER_ALERT_BOX_HOURLY_DISCORD=none` 을 검토한다([owner-market-alert](owner-market-alert.md#박스-시간당-보고)).

확정 손익(`realized-pnl-settled`, #183)도 같다: `OWNER_ALERT_REALIZED_PNL_SETTLED_{EMAIL,DISCORD,PUSH}`. 기본 pnl·무음·메일 없음이다.

두 채널이 모두 꺼지도록 override 한 알림은 행을 만들지 않는다. `ACCOUNT_PNL_HOURLY_REPORT_ENABLED` 는 정시 보고 **생성** on/off 이고 라우팅과 별개다.

### 알림 메시지 예

문구 정본은 [message-spec](../work/alert-message-template/message-spec.md) 이다. 모든 시각은 KST 이고 숫자는 예시다.
메일은 plain text, Discord 는 embed(author·제목·칸·footer·timestamp)로 간다.

정시 보고 메일(제목 `[실계정] 정시 보고 09:00 +1.11% +469,353원`):

```text
■ 김프
현김프 1.78% · 매수김프 0.50% · 차이 +1.28%p
환율 1,400.00원/USD

■ 빗썸 현물 (0.266 BTC)
평단    152,000,000원
현재가  158,500,000원
손익    +1,729,000원
평가액  42,161,000원

■ 바이낸스 선물 숏 (0.266 BTC)
평단         108,000 USDT
현재가       111,200 USDT
손익         -1,191,680원 (-851.20 USDT)
평가액       14,000,700원 (10,000.50 USDT)
포지션 규모  29,579.20 USDT (5x)

■ 합산
가격 차익  +537,320원
수수료     -73,847원
  - 빗썸 진입           -16,173원
  - 바이낸스 진입       -20,104원 (14.36 USDT)
  - 빗썸 정리 예상      -16,864원
  - 바이낸스 정리 예상  -20,705원 (14.79 USDT)
펀딩비     +5,880원 (+4.20 USDT)
순손익     +469,353원 (+1.11%)

■ 자산
총 자산      57,396,267원
잔여 금액
  - 빗썸      1,234,567원
  - 바이낸스  11,200,350원 (8,000.25 USDT)
USDT 원화가  1,412원

기준 시각 2026-10-20 09:00 KST
```

같은 알림의 Discord(pnl 채널, 무음, 파란색 embed)는 author `실계정 · BTC`, 제목 `📊 정시 보고 09:00 +1.11% +469,353원`,
일곱 줄의 칸(김프 3칸 / 빗썸·바이낸스 2칸 / 가격 차익·수수료 합계·펀딩비 3칸 / 진입·정리 수수료 2칸 / 순손익 1칸 / 총 자산 1칸 / 잔여 금액·USDT 원화가 2칸),
footer `매시 정각 발송 · 환율 1,400.00원/USD`, timestamp 로 구성된다. 제목 색은 수익 초록·정시 보고 파랑·중단 빨강·복구 회색이다.

### 동작

- 발송 실패 중 429·5xx·네트워크 오류는 다음 회차에 다시 시도한다(행당 최대 5회, 넘으면 `FAILED`). 429 응답의 `Retry-After` 만큼 기다린 뒤(2초 이하일 때만) 1회만 더 시도한다.
- 재시도 예산: 재시도 가능한 실패는 다음 회차에 다시 시도하고 행당 5회면 `FAILED` 다. 전달 Job 60초 기준 약 4~5분(PnL 모니터가 켜져 있으면 두 디스패처로 약 2~5분)이다.
- 그 밖 4xx(webhook 삭제·잘못된 URL 등)는 즉시 `FAILED` 로 닫고 재시도하지 않는다. 이때는 webhook 을 다시 만들어 env 를 고친다.
- 채널을 끄면 그 채널로 쌓여 있던 행은 다음 회차에 1회 시도 후 `FAILED` 가 된다(보낼 수단이 없다).
- 발송은 at-least-once 다. 드물게(성공 직후 프로세스 종료 등) 같은 알림이 두 번 올 수 있다.
- 기동 INFO(Discord 가 켜졌을 때): `owner-alert discord webhooks: pnl=set, market=fallback(PNL), ops=set` — URL 이 아니라 `set` 또는 `fallback(대상)` 만 나온다.
- 기동 INFO(항상): 종류별로 최종 해석된 경로를 한 줄로 남긴다 — 예 `owner-alert routes: profit=discord(PNL,SILENT), hourly-report=discord(PNL,SILENT), monitoring-outage=discord(OPS,SOUND), monitoring-recovered=discord(OPS,SOUND), position-changed=discord(PNL,SILENT), net-percent-swing=off, unrecovered-reminder=discord(PNL,SILENT), reference-step=discord(PNL,SILENT), liquidation-proximity=discord(PNL,HERE), liquidation-eased=discord(PNL,SILENT), fx-ingestion-delayed=discord(OPS,SOUND), market-stream-down=discord(OPS,SOUND), job-consecutive-failures=discord(OPS,SOUND), ops-recovered=discord(OPS,SILENT), premium-swing=off, premium-threshold-crossed=discord(MARKET,SOUND), premium-new-extreme=off, daily-summary=discord(MARKET,SILENT), box-unavailable=discord(OPS,SOUND), hedge-broken=discord(PNL,HERE), box-timeout=discord(PNL,SOUND), box-entry=discord(MARKET,HERE), box-exit=discord(PNL,HERE), box-approach=discord(MARKET,SILENT)`. 형식은 `종류=email+discord(대상,푸시)` 이고 두 채널 부분을 `+` 로 잇는다. 어느 채널로도 가지 않는 종류는 `off` 로 나온다(기본 상태의 끈 3종, `_DISCORD=none`, 또는 메일 채널만 있고 종류별 `_EMAIL=true` override 가 없을 때). override 가 의도대로 들어갔는지 여기서 확인한다.
- **Discord 를 꺼 둔 상태여도 webhook env 에 잘못된 값(`http://` 또는 URL 이 아닌 값)이 있으면 기동이 실패한다.** 비우거나 https URL 로 고친다.
- **검증 시점(#91):** 채널 구성이 ready 이면 PnL 모니터 켜짐 여부와 Discord 켜짐 여부에 무관하게 webhook 형식과 `OWNER_ALERT_*_EMAIL/_DISCORD/_PUSH` override 값을 검증하고 틀리면 기동이 실패한다. 이전에는 PnL 모니터가 뜰 때만 검증했다.
  오류 메시지에는 `owner-alert.discord.webhook.pnl must be an https URL` 처럼 key 만 찍히고 값은 찍히지 않는다.

### 한계와 금지

- Spring `org.springframework.web.reactive.function.client` 로거를 DEBUG 로 켜지 않는다(요청 URL, 즉 webhook token 이 찍힌다).
- `org.springframework.web.reactive`·`reactor.netty` 계열 로거도 DEBUG 로 켜지 않는다. 라이브러리가 webhook URL(token)을 로그에 남길 수 있다.
- 발송 실패 로그에는 webhook URL·수신 주소가 남지 않는다. 그래도 로그를 공유하기 전에 한 번 더 확인한다.

### 복구: 알 수 없는 값의 행

owner 알림 전달이 같은 claim·저장 실패를 반복하며 멈췄고 원인이 `channel`·`discord_target`/`discord_push` 에 **알 수 없는 값**(대소문자·공백만 다른 값 포함)이 든 행이면(수동 DB 수정이나, enum 값이 더 적은 구 binary 로
롤백한 경우에만 생길 수 있다) 그 행만 `FAILED` 로 닫는다. 정상 행은 건드리지 않는다.

```sql
UPDATE account_pnl_mail
SET status = 'FAILED',
    claim_token = NULL,
    locked_by = NULL,
    locked_at = NULL
WHERE status IN ('PENDING', 'PROCESSING')
  AND (BINARY channel NOT IN ('EMAIL', 'DISCORD')
       OR (channel = 'DISCORD'
           AND (BINARY discord_target NOT IN ('PNL', 'MARKET', 'OPS')
                OR BINARY discord_push NOT IN ('SILENT', 'SOUND', 'HERE'))));
```

### 배포와 롤백

배포 순서:

1. API 배포 — Flyway 가 V19 를 적용한다(`account_pnl_mail` 에 `channel` 등 4컬럼 추가, 기존 행은 `EMAIL`). 이 시점에는 Discord 행이 없으므로 구 batch 가 돌아도 안전하다.
2. **구 batch 중지** — 프로세스가 끝났는지 확인한다.
3. 신 batch 기동.

구·신 batch 를 같은 DB 에서 겹쳐 돌리지 않는다. 구 버전은 `channel` 을 몰라 Discord 행도 집어 메일로 보낸다.

롤백(신 batch → 구 batch): **신 batch 를 중지**한 뒤, **구 batch 를 기동하기 전에** 아래 SQL 을 실행한다.

```sql
UPDATE account_pnl_mail
SET status = 'FAILED',
    claim_token = NULL,
    locked_by = NULL,
    locked_at = NULL
WHERE channel = 'DISCORD'
  AND status IN ('PENDING', 'PROCESSING');
```

효과: 미발송 Discord 사본만 닫히고 메일 행은 영향이 없다. 스키마(V19)는 되돌리지 않는다.

owner 계정 알림(#89)의 V20:

- **V20 은 additive 다 — 구 binary 와 호환되고 롤백 SQL 은 없다.** `account_pnl_monitor_state` 에 열 12개를 더할 뿐이며, 구 binary 의 INSERT·UPDATE 는 새 열을 건드리지 않아 그대로 동작하고 새 열 값을 보존한다.
- **신 batch 는 API(V20) 배포 뒤에 기동한다.** 신 batch 가 V20 적용 전에 뜨면 상태 로드가 unknown column 으로 실패해 회차가 실패로 남는다.
- 신 → 구 binary 로 되돌리면 계정 알림 3종만 멈추고 상태 열은 마지막 값으로 남는다. 다시 신 binary 로 올리면 그 사이 바뀐 포지션을 첫 성공 회차에 알리고, 급변 기준선은 새 정시에 다시 잡는다. 스키마는 되돌리지 않는다.

## owner 계정 알림 (포지션 변경·급변·리마인더)

기존 모니터 회차(1분)가 수익·정시 보고·중단 외에 계정 알림 3종을 더 판정한다. 같은 outbox·라우팅·전달을 쓰며 새 Job·테이블은 없다. 경로는 위 "기본 라우팅" 표와 종류별 override env 를 따른다.
**계정 알림은 계산이 성공한 회차에서만 판정한다.** 실패 회차(중단 중 포함)는 판정하지 않고 상태도 바꾸지 않으며, 복구 회차에서 다시 판정한다.

### 포지션 변경

- 빗썸 leg(수량·평단)와 바이낸스 leg(부호 수량·진입가)를 회차마다 저장해 두고, 달라지면 바뀐 leg 의 이전 → 이후 값을 알린다. 재시작 사이에 바뀐 포지션도 재시작 후 첫 성공 회차에 알린다.
- **첫 기동(저장값 없음)에는 알리지 않고 저장만 한다.**
- 전량 청산(포지션 없음)도 변경으로 알린다(`없음`으로 표시). 모드 전환(`api` ↔ `manual`)은 수량·진입가가 같으면 변경이 아니다.
- **헤지 불일치 경고**: 바이낸스가 `manual` 모드에서 빗썸 leg 만 바뀌었으면 변경 알림에 "바이낸스 env 미갱신 — 헤지 불일치" 경고를 **1회만** 덧붙인다.
  - 해소 조건: 바이낸스 leg 가 바뀌거나(env 갱신 + 재시작) 바이낸스 출처가 API 가 되는 것뿐이다. 빗썸이 원래 값으로 돌아와도 해소가 아니며, 해소 전의 다음 빗썸 변경은 경고 없이 알린다.
- 포지션이 바뀌면 그 정시의 급변 기준선을 지운다(아래).

### 순수익률 급변

- 정시(`Asia/Seoul`)마다 그 정시의 **첫 성공 회차 순수익률이 기준선**이다. 정시 보고 생성 여부(`ACCOUNT_PNL_HOURLY_REPORT_ENABLED`)와 무관하게 잡힌다.
- 같은 정시 안에서 현재 값이 기준선 대비 `±ACCOUNT_PNL_SWING_THRESHOLD_PERCENT`%p 이상이면(경계 포함) 알린다. **방향(상승·하락)당 정시마다 1회**다.
- 포지션 변경이 있었던 정시는 기준선이 없어 알리지 않고, 다음 정시에 기준선을 다시 잡는다.

### 미반영 리마인더

- 설정 시각(`ACCOUNT_PNL_REMINDER_HOUR`, 기본 09시 KST) 이후 포지션 있는 성공 회차마다 확인한다.
- 확인 대상은 빗썸 진입 수수료·바이낸스 진입 수수료·펀딩비 미반영, 그리고 수동 펀딩 값이 `ACCOUNT_PNL_MANUAL_FUNDING_STALE_DAYS`일 이상 바뀌지 않은 것이다.
- **항목이 처음 확인된 회차에 하루 1회** 보내고, 그 시점의 항목 전부를 한 메시지에 담는다. **보냈을 때만 그날을 소비한다.**
- **포지션 없음 회차는 확인하지 않는다.** 종일 항목이 없으면 보내지 않는다. 같은 날 보낸 뒤 새 항목이 생기면 다음 날 설정 시각 이후에 확인한다.
- 수동 펀딩 변경 시각은 batch 가 자동 기록한다(새 env 없음). 첫 관측 시각과 `BINANCE_MANUAL_FUNDING_USDT` 값이 바뀐 것을 처음 본 회차 시각을 저장하므로, V20 배포 후 첫 관측이 기준이다. **"N일째 미갱신"은 배포 후 N일이 지나야 처음 나올 수 있다.**
  `api` 모드에서는 추적하지 않는다.

### 메시지 예

숫자는 모두 예시다. 문구 정본은 [message-spec](../work/alert-message-template/message-spec.md), 코드는 `AccountAlertContent` 다.

포지션 변경 + 헤지 불일치 경고(pnl 채널 기본 무음, 주황색 embed. 제목 `⚠️ 포지션 변경 — 빗썸 · 헤지 불일치`):

```text
[실계정] 포지션 변경 — 빗썸 · 헤지 불일치

실계정 포지션이 바뀌었습니다. 헤지가 맞지 않습니다.

■ 빗썸 현물
변경 전  0.5 BTC · 평단 100,000,000원
변경 후  0.6 BTC · 평단 101,000,000원

■ 바이낸스 선물 숏 (변경 없음)
0.5 BTC · 평단 70,000 USDT

■ 확인할 것
바이낸스는 수동 입력값 그대로입니다. 바이낸스 포지션도 바꿨다면
BINANCE_MANUAL_SHORT_QUANTITY · BINANCE_MANUAL_ENTRY_PRICE를 고치고 batch를 재시작하세요.
바이낸스 값이 바뀔 때까지 이 경고는 다시 보내지 않습니다.

기준 시각 2026-10-20 12:00 KST
```

순수익률 급변(pnl 채널 소리, 청록색 embed. 메일은 기본 없음. 제목 `📈 순수익률 급등 +0.50%p → +0.90%`):

```text
순수익률이 이번 시간 기준선보다 0.50%p 이상 올랐습니다.

기준선 (12:00)  +0.40%
현재            +0.90%
변화            +0.50%p
순손익          +123,457원

같은 시간대에 같은 방향은 1번만 알립니다.

기준 시각 2026-10-20 12:00 KST
```

미반영 리마인더(pnl 채널 무음, 회색 embed)도 같은 형식이다. author 는 `실계정 · BTC`, 항목은 "오래된 값"·"빠진 값"으로 나뉜다.

### 기준 포지션 대비 단계

기준 포지션의 매수김프 대비 현재 김프 차이(%p)가 단계 폭(`ACCOUNT_PNL_REFERENCE_STEP_PERCENT`, 기본 0.5%p) 경계를 넘을 때마다 1회 알린다(#131). 같은 모니터 회차·outbox·라우팅을 쓰며 새 Job·테이블은 없다.
경로는 위 "기본 라우팅" 표의 `reference-step`(메일 없음, Discord pnl, 무음)과 종류별 override env 를 따른다. 문구 정본은 [message-spec](../work/alert-message-template/message-spec.md) 이다.

- **판정 값**: 현재 김프 − 기준 매수김프(수수료·펀딩 제외). 순수익률 급변(`NET_PERCENT_SWING`)과 다른 값이다.
- **매수김프 정의(#192, 2026-12-08부터)**: (진입 국내 평단 − 진입 해외 평단 × 현재 환율) ÷ 현재 국내 정리가. 그 전에는 분모가 진입 평단이었다. 배포 직후 첫 회차에는 저장된 단계가 옛 차이 기준이라 단계 알림이 1회 나갈 수 있다. 새 차이가 실제 손익 방향과 같으므로 의도된 동작이며, 상태는 초기화하지 않는다.
- **실시간 환율을 반영한다(의도된 동작).** 차이의 환율 민감도는 해외 leg 손익(F0 − F)에 비례한다. 해외가가 진입가와 같으면 환율만으로 차이가 변하지 않고, 그 밖에는 가격이 그대로여도 환율 변동만으로 경계를 넘어 알릴 수 있다(차이 0 도 환율로 깨질 수 있다). gross 손익이 실제로 환율에 따라 움직이기 때문이다.
- **국면**
  - 보유(헤지 성립): 현재 포지션이 기준이다.
  - 무포지션(완전 flat): 저장된 직전 포지션을 기준으로 계속 판정한다. 단계 0 도달은 `직전 진입 수준 도달` 문구다.
  - 한쪽 leg 만 있음(진입·정리 중간)·계산 실패·기준 계산 불가(호가 깊이 부족 등) 회차는 판정하지 않고 상태를 유지한다.
- **기준 전환**: 아래면 단계를 초기화하고 그 회차에는 알리지 않는다.
  - 무포지션 뒤 재진입(평단이 같아도 새 포지션이다).
  - 보유 중 빗썸 평단 또는 바이낸스 진입가가 바뀜(추가 진입).
  - 저장된 기준이 없음(첫 기동).
  - 수량만 바뀐 부분 정리는 전환이 아니다. 보유 → 무포지션도 전환이 아니라 단계가 이어진다.
- **히스테리시스**: 마지막으로 알린(또는 초기화한) 경계에서 한 단계 폭 이상 움직여야 다시 알린다. 같은 경계 위아래 진동에는 반복 알리지 않는다.
  한 회차에 여러 경계를 건너뛰면 가장 먼 경계 기준으로 **한 통만** 보낸다. 경계는 포함이다.
- **단계 폭을 바꾸면** 저장된 단계(level)는 그대로 유지된다. 폭이 다른 값으로 재시작한 직후에는 재계산된 경계(저장 level × 새 폭)에서 알림이 한 번 나갈 수 있다. 의도된 동작이며 이후는 새 폭으로 이어진다. 최소값은 0.01 이다.
- **초기화 회차(첫 기동·기준 전환)에는 아무것도 보내지 않는다.** 배포 직후 현재 위치에서 곧바로 알림이 터지지 않는다.
- **부트스트랩**: 저장된 기준이 없고 무포지션 회차이면 포지션 이력(#129)의 열린 건 또는 가장 최근 닫힌 건에서 기준을 한 번 채운다. 이력이 없으면 판정하지 않는다.
  `ACCOUNT_PNL_POSITION_HISTORY_ENABLED=false` 면 이 부트스트랩이 꺼진다(보유 회차를 한 번 거치면 상태에 기준이 저장돼 그 뒤로는 동작한다). 이력 조회가 실패하면 WARN 후 그 회차 판정만 건너뛴다.
- **재시작에 안전**: 기준 leg 와 단계는 `account_pnl_monitor_state` 에 outbox 행과 같은 트랜잭션으로 저장되므로 재시작 뒤에도 이어진다. 이력 기록 실패와 무관하다.
- **전달은 at-least-once** 다. 경계 하나를 넘으면 판정·outbox 행은 1개지만, 전송 성공 직후 프로세스가 죽으면 같은 알림이 한 번 더 올 수 있다(다른 owner 알림과 같다).

## 바이낸스 수동 입력 모드 (manual)

바이낸스 API key 없이 쓰는 모드다. 바이낸스 포지션·진입 수수료·펀딩을 owner 가 env 로 직접 입력하고, 청산가 계산용 호가와
최근 체결가만 바이낸스 **공개** API(`/fapi/v1/depth`, `/fapi/v2/ticker/price`)에서 읽는다. 서명·key·서버 시각 조회가 없다.
`BINANCE_MODE=manual` 로 켠다. 빗썸 leg 는 그대로 API key 가 필요하다.

| env | 필수 | 단위 | 부호·형식 | 기본값 | 바이낸스 화면에서 읽는 곳 |
|---|---|---|---|---|---|
| `BINANCE_MANUAL_SHORT_QUANTITY` | 예 | BTC | 십진수 `>= 0` (`0` = 포지션 없음) | 없음 | 포지션 Size 의 **절댓값** |
| `BINANCE_MANUAL_ENTRY_PRICE` | 예 | USDT | 십진수 `> 0` | 없음 | 포지션 Entry Price |
| `BINANCE_MANUAL_ENTRY_FEE_USDT` | 아니오 | USDT | 십진수 `>= 0` | 미입력(알림에 `미반영 (수동 미입력)`) | 진입 체결 수수료 합. BNB 로 냈으면 **USDT 로 환산**해 입력 |
| `BINANCE_MANUAL_FUNDING_USDT` | 아니오 | USDT | 십진수, **부호 제한 없음** (받은 것 `+`, 낸 것 `-`) | 미입력(알림에 `미반영 (수동 미입력)`) | 포지션을 연 뒤 펀딩 합계 |
| `BINANCE_MANUAL_TAKER_FEE_RATE` | 아니오 | 비율 | 십진수 `0 <= x < 1` | `0.0005` | 정리 수수료(예상) 계산용 taker 율 |

- 빈 값·공백은 미입력으로 본다.
- 형식 오류, 음수(펀딩 제외), 진입가 `0`, taker 율 1 이상은 **기동 실패**다. 우리 코드의 오류 메시지와 원인 체인에는 설정 이름과
  규칙만 있고 입력 값은 없다. 잔여 노출은 아래 한계 절을 본다.
- manual 입력은 빗썸 쪽 값과 별개이며 `BINANCE_MODE` 를 `manual` 로 두지 않으면 사용되지 않는다.

### 메일 표기

수익·정시 메일과 Discord 는 바이낸스 출처(api/manual)를 따로 표시하지 않는다(#102). 예외: 바이낸스 블록 `평가액`과 자산 칸 `잔여 금액 — 바이낸스`는 manual 모드에서 "수동 모드 — 표시 안 함" 으로 쓰므로 이 두 곳에서만 모드가 드러난다(#105·#140).
기존 칸은 값을 입력했으면 두 모드의 표기가 같고, 값이 없을 때만 미반영 사유가 갈린다. 숫자는 형식 예시다. 전체 형식은 `docs/work/alert-message-template/message-spec.md` 의 수익 알림 절을 본다.

| 위치 | 값 있음 (api·manual 공통) | 값 없음 — api | 값 없음 — manual |
|---|---|---|---|
| 메일 `■ 합산` → `수수료` 하위 `바이낸스 진입` / Discord `진입 수수료` 칸의 바이낸스 줄 | `-11,824원 (8.90 USDT)` | `미반영 (이력 없음)` | `미반영 (수동 미입력)` |
| 메일 `■ 합산` → `펀딩비` / Discord `펀딩비` 칸 | `+4,251원 (+3.20 USDT)` | `미반영 (이력 없음)` | `미반영 (수동 미입력)` |
| 메일 `■ 바이낸스 선물 숏` → `평가액`, `■ 자산` → `잔여 금액` 하위 `바이낸스` / Discord 같은 칸 | `14,000,700원 (10,000.50 USDT)` ※ | `없음` | `수동 모드 — 표시 안 함` |
| 메일 `■ 자산` → `총 자산` / Discord `총 자산` 칸 | `57,396,267원` ※ | `없음` | `없음` |

※ 자산 행의 "값 있음" 은 api 모드에서만 나온다 — manual 모드는 잔고를 조회하지 않으므로(/fapi/v3/account 미호출) 항상 오른쪽 열이다.

manual 모드는 바이낸스 블록 `평가액`과 자산 칸 `잔여 금액 — 바이낸스`의 "수동 모드 — 표시 안 함" 으로도 보이지만, 확인의 정본은 batch 기동 설정(`BINANCE_MODE`)이다.

### 한계

- **manual 모드에서 펀딩을 갱신하지 않으면 장기 보유 시 순손익이 과대평가돼 1% 알림이 실제보다 일찍 갈 수 있다.**
- 펀딩은 자동 누적되지 않는다. 갱신하려면 `BINANCE_MANUAL_FUNDING_USDT` 를 고치고 batch 를 재시작한다.
- **포지션을 늘리거나 줄이거나 닫으면 반드시 env 수정 + 재시작**한다(닫으면 수량 `0`). 하지 않으면 틀린 수량으로 계산해 틀린 알림이
  갈 수 있다.
- 수량·진입가가 바뀌면 새 에피소드(즉시 판정)로 본다. 수수료·펀딩만 바꾸면 에피소드가 유지된다.
- taker 기본 `0.0005` 는 BNB 할인을 반영하지 않은 값이다(보수적). 진입 수수료를 BNB 로 냈다면 USDT 환산값을 입력한다.
- manual 값은 **모니터가 기동 조건을 모두 만족해 설정이 바인딩될 때**(기능 켜짐·현재 모드의 필수값 전부·메일 또는 Discord 채널이 하나 이상 쓰일 때·scheduling
  켜짐) `api` 모드에서도 형식 검증된다. 기동 조건이 안 맞으면 검증도 되지 않는다.
- manual 모드에서는 `바이낸스 인증 실패` 범주가 사실상 나오지 않는다(서명 호출이 없다). 바이낸스 쪽 실패는 `네트워크·요청 한도 오류`,
  `시세 지연`, `기타 오류` 로 나타난다.
- 알림을 받으려고 env 값을 실제와 다르게 바꾸지 않는다(에피소드 상태가 DB 에 남는다).
- 형식 오류로 기동이 실패하면 Spring Boot 기동 실패 리포트(`BindFailureAnalyzer`)가 바인딩 중이던 property 값을 한 줄 출력할
  수 있다(design §3.1 잔여 노출). manual 값은 credential 이 아니고 출력처는 owner 로컬 콘솔이라 수용한다. 로그를 공유하기
  전에 확인한다.

## 로컬 실행 순서

1. 인프라를 올린다.

   ```bash
   docker compose -f docker/infra-compose.yml up -d
   ```

2. **스키마 적용.** batch 는 Flyway 를 실행하지 않는다(API 만 실행). 알림 상태·outbox 테이블(`V18`)은 API 를 한 번
   기동해 적용한다. 이 명령은 foreground 로 실행된다. Flyway `Successfully applied`(또는 `Schema ... is up to date`)
   로그와 `Started` 로그가 나올 때까지 기다린 뒤 Ctrl-C 로 멈추거나 그대로 둔다.

   ```bash
   SPRING_PROFILES_ACTIVE=local ./gradlew :apps:api:bootRun
   ```

3. 환경변수를 설정한다. 아래 "credential 취급"을 따른다.
4. batch 를 실행한다.

   ```bash
   SPRING_PROFILES_ACTIVE=local ./gradlew :apps:batch:bootRun
   ```

   백그라운드로 띄우고 로그 파일에 남기려면(env 파일 경로는 예시) 다음처럼 한다. `~/logs/account-pnl-batch.log` 는
   "동작 확인"의 `grep 'Account PnL observed'` 가 읽는 파일이다.

   ```bash
   mkdir -p ~/logs
   ( set -a; . ~/.config/premium-spread/account-pnl.env; set +a
     SPRING_PROFILES_ACTIVE=local nohup ./gradlew :apps:batch:bootRun > ~/logs/account-pnl-batch.log 2>&1 & )
   ```

   중지:

   ```bash
   kill $(ss -ltnp | grep ':8081 ' | grep -o 'pid=[0-9]*' | cut -d= -f2 | sort -u)
   ```

   `ss` 는 IPv4/IPv6 로 같은 pid 를 두 번 출력할 수 있어 `sort -u` 로 줄인다. kill 대상은 8081 을 listen 하는 앱 JVM 이며
   Gradle daemon 은 건드리지 않는다(daemon 까지 내리려면 `./gradlew --stop`).

### 동작 확인

- 기동 로그에 위 `monitor not started` WARN 이 **없어야** 한다.
- manual 모드면 기동 시 한 번 다음 INFO 가 남는다. 값은 `set`/`unset`/`default` 로만 나오고 수량·가격은 나오지 않는다.

  ```text
  account-pnl-monitor binance leg: mode=manual, entryFeeUsdt=set, fundingUsdt=unset, takerFeeRate=default
  ```
- 순손익이 계산된 회차마다(매분) 다음 INFO 한 줄이 남는다. 숫자는 예시다.
  KRW 금액은 원 단위 반올림이고, `unrecovered` 는 미확보로 0 계산된 항목(`koreaEntryFee`·`foreignEntryFee`·`funding`)이다.
  본인 계정 금액이 들어 있으므로 로컬 로그에만 남기고 공유할 때 주의한다. 최신 값은 nohup 으로 띄운 로그에서 읽는다.

  ```text
  Account PnL observed: netPercent=0.42%, netKrw=4200, netPercentAtLast=0.40%, netKrwAtLast=4000, grossKrw=5000, entryFeeKrw=300, fundingKrw=-100, exitFeeEstimateKrw=400, koreaQty=0.01, koreaExit=102000000, foreignQty=0.01, foreignExit=70000, fxRate=1400, source=MANUAL_ENV, unrecovered=[], calculatedAt=2026-10-20T03:00:00Z
  ```

  ```bash
  grep 'Account PnL observed' ~/logs/account-pnl-batch.log | tail -1
  ```
- 포지션이 없으면 매분 `No account hedge position: ...` INFO 가 남는다(정상).
- 실패 시 `Account PnL observation failed: category=...` WARN 이 남는다.
- Job 메트릭 tag `job=account_pnl_monitor` 의 outcome·last-success age 로 최근 성공을 본다.

### credential 취급

- 셸에 직접 `export KEY=...` 를 치면 history 에 남는다. 아래 중 하나를 쓴다.

  ```bash
  read -rs BITHUMB_SECRET_KEY && export BITHUMB_SECRET_KEY   # 입력이 화면·history 에 남지 않는다
  ```

  또는 저장소 밖(또는 `.gitignore` 된) env 파일을 `chmod 600` 으로 만들어 `set -a; . ./file; set +a` 로 읽는다.
- env 파일을 저장소 안에 둔다면 `git check-ignore -v <파일>` 로 무시되는지 먼저 확인한다(`.env` 는 `.gitignore` 에 있다).
- 로그는 credential 을 마스킹하지만, 로그·스크린샷을 공유하기 전에 한 번 더 확인한다.

## 동작 요약

| 항목 | 값 |
|---|---|
| 실행 주기 | 1분 (lock 50s lease / 40s timeout) |
| 수익 알림 | 순수익률 **1% 이상**이 되면 즉시 1통 |
| 정시 보고 | 매 정시(`Asia/Seoul`) 이후 첫 계산 성공 회차에 1통. 1% 알림과 무관. 실패·포지션 없음이면 생략, 재시작해도 같은 시간대 중복 없음(eventKey `account-pnl-hourly-{정시 epoch ms}`) |
| 재발송 | 에피소드 중·보유 중이고 마지막 발송 후 **60분**, 그 회차 순수익률이 1% 이상일 때만 |
| 재무장 | 순수익률이 **0.9% 미만**으로 내려가면 에피소드 종료. 이후 1% 이상이 되면 즉시 발송 |
| 중단 알림 | 계산 성공이 **5분** 넘게 없으면 1통(원인 범주 포함), 이후 성공하면 복구 1통 |
| 신선도 | 호가 관측 10초 이내, 두 거래소 호가 시각 차 5초 이내, 환율 수집 간격 30분 이내(캐시 TTL 40분은 이 30분보다 길다). 위반은 `시세 지연`/`환율 수집 지연` |
| 미반영 표시 | 이력(진입 수수료·펀딩)을 못 찾으면 0 으로 계산하고 알림에 `미반영 (이력 없음)` 표시. manual 모드의 바이낸스 진입 수수료·펀딩은 `미반영 (수동 미입력)` |
| 정리 예상 수수료 | 빗썸: 보유 중이면 가장 최근 체결 주문(매수·매도 무관)의 실효 요율 `paid_fee ÷ executed_funds` × 현재가 × 수량. 체결 내역이 없거나 `executed_funds`가 없거나 0 이면 `/v1/orders/chance`의 `ask_fee`(쿠폰·할인 전 기본 요율)를 쓴다(#142). 쿠폰이 만료돼도 다음 체결 전까지는 이전 요율로 추정한다. 바이낸스: taker 요율(수동 모드는 env) |
| 자산 표시 | 총 자산 = 빗썸 BTC 평가액 + 빗썸 KRW 잔고(주문 잠금 제외) + 바이낸스 블록 평가액(증거금+손익) × 환율. 바이낸스 블록 `평가액`은 증거금+손익이고 `포지션 규모`는 notional USDT(레버리지는 symbolConfig, 모르면 `(Nx)` 생략)다. USDT 원화가는 표시만. 잔고 조회 실패는 그 칸과 총 자산이 '없음', USDT 시세 실패는 USDT 원화가 칸만 '없음'이고 알림·중단 판정에 영향 없음. 실패는 WARN 'Account balance unavailable: item=…, reason=…' |

- 계산 실패 회차는 상태를 바꾸지 않는다(1% 미만으로 취급하지 않는다).
- 발송은 DB outbox 기반 at-least-once 다. 드물게 중복 메일이 올 수 있다.
- 알려진 동작: PC 잠자기로 환율 수집 마지막 성공이 30분을 넘긴 채 깨어나면, 환율 수집(5분 주기)이 다시 성공하기 전까지 `환율 수집 지연`
  으로 계산이 실패해 `모니터링 중단 — 환율 수집 지연` 메일과 곧이은 `모니터링 복구` 메일이 한 쌍으로 올 수 있다. 환율
  마지막 성공 시각을 프로세스 메모리에서 읽는 설계의 대가이며 조치는 필요 없다.
- 알려진 동작 (#135): 회차가 timeout 이나 lock 상실로 취소되면 Job 은 실패로 기록된다. 그런데 취소가 저장 직전 interrupt 검사 바로 뒤에 오면, 그 회차의 상태와 알림 행이 이미 커밋돼 있을 수 있다. 그 알림은 다음 회차에 정상 발송된다.
  저장은 `version` 조건부라 이중 커밋이나 중복 발송은 없고, 커밋된 판정도 완결된 관측으로 만든 값이다. commit 직전까지 lock 소유를 fencing 하려면 DB fencing token 이 필요해 고치지 않는다. 조치는 필요 없다.

## 중단 메일 범주별 조치

| 메일의 원인 범주 | 의미 | 조치 |
|---|---|---|
| 빗썸 인증 실패(허용 IP 확인) | 빗썸 401 (`NotAllowIP`, `jwt_verification`, `invalid_query_payload` 등) | 현재 공인 IP 를 확인해 빗썸 key 허용 IP 갱신. key 권한·만료·오타 확인 |
| 바이낸스 인증 실패 | `-1022`/`-2014`/`-2015` 등 | key·secret 확인, 바이낸스 IP 제한이 있으면 현재 IP 반영, Enable Reading 확인 |
| 네트워크·요청 한도 오류 | 타임아웃·연결 실패·HTTP 429 | 인터넷·거래소 상태 확인. 429 가 반복되면 같은 key 를 쓰는 다른 프로세스 점검(바이낸스 418 ban 주의) |
| 시세 지연 | 호가 관측이 10초 초과 또는 두 거래소 시각 차 5초 초과 | 거래소 REST 응답 지연·네트워크 상태 확인(이 기능은 호가를 WebSocket 수집이 아니라 빗썸 `/v1/orderbook`, 바이낸스 `/fapi/v1/depth` 로 직접 읽는다), PC 시계(`date -u`) 확인, 계정 이력 조회가 길어진 회차인지 로그 확인 |
| 환율 수집 지연 | 환율 수집이 30분 넘게 멈춤 | FX 수집 Job 로그·외부 FX API 확인 |
| 호가 깊이 부족 | 청산 수량을 호가 깊이로 채울 수 없음 | 일시적이면 대기. 지속되면 수량·호가 조회 응답 확인 |
| 기타 오류(로그 확인) | 분류되지 않은 예외 | batch 로그의 `Account PnL observation failed` 스택 확인 |

잔고·USDT 시세 실패는 중단 메일 범주가 아니다 — 로그 `Account balance unavailable` 를 본다.

바이낸스 위험 지표(#138)도 같은 방식이다. api 모드에서 포지션이 열려 있을 때만 `/fapi/v3/positionRisk` 의 청산가·mark price·증거금 등을 읽고
서명 GET `/fapi/v1/symbolConfig?symbol=BTCUSDT`(레버리지·마진 모드, 1.5초 timeout, 재시도 없음)를 한 번 부른다. 실패하거나 해석되지 않으면
그 항목만 비우고 WARN `item=BINANCE_POSITION_RISK` 또는 `item=BINANCE_SYMBOL_CONFIG` 와 `reason`(알 수 없는 마진 모드는 `UNKNOWN`)만 남기며
순손익·알림·중단 판정에는 영향이 없다. 값은 로그에 남기지 않는다. manual 모드와 포지션 없음에서는 읽지 않는다. 알림 형식은 바뀌지 않았다.

PC 가 잠자기 상태였다면 깨어난 뒤 지난 시간을 감지해 메일이 늦게 올 수 있다.

## AC13 owner 검산 체크리스트

실 key 로 로컬 실행해 메일을 받은 뒤, 메일의 값을 거래소 화면과 대조한다. 결과는 **PR 코멘트**로 기록한다(AC13).

- [ ] 메일의 빗썸 수량·평단, 바이낸스 수량·진입가가 각 거래소 화면과 같다.
- [ ] 환율, 현재가, 순수익률이 사이트 값과 합리적으로 맞는다.
- [ ] (a) **빗썸 평단(`avg_buy_price`)이 수수료를 포함하는가.** 거래소 체결 내역의 Σ체결금액 / Σ체결수량과 비교한다.
  포함하고 있으면 빗썸 진입 수수료가 이중 차감되므로 **보고**한다.
- [ ] (b) 빗썸 `/v1/orders` 호출이 `401 invalid_query_payload` 없이 된다. query_hash 는 전송 URL 의 인코딩 query
  (`states%5B%5D=...`)가 아니라 **디코딩된 query**(`states[]=...`)로 계산해야 한다(2026-10-22 실 key 로 확인·수정). 로그에
  `Account PnL observation failed: category=BITHUMB_AUTH` 가 없어야 한다.
- [ ] (c) 바이낸스 진입 수수료·누적 펀딩이 거래소 거래·펀딩 기록과 맞는다. 어댑터는 userTrades 를 7일 창 13개(약 91일)로
  거슬러 올라가며 진입을 찾는다. 현재 숏을 연 지 약 91일을 넘었거나 한 창에 체결이 1000건 이상이면 진입을 찾지 못해
  메일의 `바이낸스 진입` 줄과 Discord 의 `진입 수수료`·`펀딩비` 칸이 `미반영 (이력 없음)` 으로 표시된다. **이는 중단 메일이 아니라 수익 메일의 표시다.**
  - 바이낸스에 기록된 체결 id 가 없을 때(진입 미발견 캐시) 새 체결은 최근 7일 시각 범위 조회로 감지한다. 새 체결 후
    다음 회차 메일 값이 갱신되는지 확인한다.
  - 미검증 항목: 바이낸스가 문서상 보존(3개월)을 넘는 가장 오래된 창에 `[]` 대신 4xx 로 답하면 매 회차가
    `기타 오류(로그 확인)` 로 실패하고 5분 뒤 중단 메일이 온다. 그런 경우 로그의
    `Account PnL observation failed: category=UNEXPECTED` 를 확인해 **보고**한다.
  - 포지션이 7일을 넘었으면 `펀딩비` 를 거래소 펀딩 내역 합계와 비교해, income 조회(startTime 만 지정, endTime 없음)가
    전체 범위를 반환했는지 확인한다.
- [ ] (d) 서버 시각 오차(`-1021`)가 없다. 어댑터는 `-1021` 이면 서버 시각을 다시 측정해 한 번 재시도한다. 계속 실패하면
  `네트워크·요청 한도 오류` 중단 메일로 나타난다. 단 잔고(`/fapi/v3/account`)는 재시도하지 않고 그 칸만 '없음' + WARN
  `item=BINANCE_USDT_ASSET, reason=REQUEST_FAILED` 로 남는다. `date -u` 로 WSL 시계 동기화를 확인한다.
- [ ] 1% 미만 상태에서 알림(기본 Discord, 메일은 opt-in 한 경우만)이 오지 않고, 1% 이상이면 오는지 확인한다.

## manual 모드 검산 체크리스트 (manual-binance AC9)

`BINANCE_MODE=manual` 과 실제 포지션 값으로 로컬 실행한 뒤 확인하고, 결과를 **PR 코멘트**로 기록한다.

- [ ] (a) 기동 로그에 `monitor not started` WARN 이 없고 `account-pnl-monitor binance leg: mode=manual` INFO 가 있다.
- [ ] (b) 첫 수익 알림(순수익률 1% 도달 시, 기본 Discord 알림 또는 opt-in 한 메일)의 바이낸스 수량·진입가가 입력과 같고 `바이낸스 포지션: 수동 입력(env)` 표기가 있다.
  바이낸스 현재가가 바이낸스 화면과 합리적으로 맞는다.
- [ ] (c) 알림을 받으려고 env 값을 실제와 다르게 바꾸지 않았다(위 한계 절 참조).

## 자산 칸 Discord·잔고 확인 체크리스트 (#105, account-balance-alert AC8·AC9)

운영 바이낸스 key(Enable Reading)와 자기 Discord pnl 채널 webhook 으로 로컬 batch 를 띄운 뒤 확인하고, 결과를 **PR 코멘트**로 기록한다. (d)(e)는 스크린샷을 첨부하는 관찰 기록이다.

- [ ] (a) 수익 또는 정시 embed 에서 `빗썸 현물`·`바이낸스 선물 숏` 두 칸이 한 줄에 각각 절반 폭이다.
- [ ] (b) 바이낸스 칸의 `손익 … (… USDT)`·`평가액 … (… USDT)`·`포지션 규모 … USDT (Nx)` 가 각각 한 줄이다.
- [ ] (c) `잔여 금액` 칸의 `바이낸스 … (… USDT)` 가 한 줄이다.
- [ ] (d) 자산 행 `총 자산` 이 단독 1칸으로 나오고 바이낸스 블록 `포지션 규모` 줄이 줄바꿈되는지 기록한다.
- [ ] (e) 행 사이 끊기 칸의 세로 여백을 기록한다.
- [ ] (f) batch 로그에 `item=BINANCE_USDT_ASSET` WARN(`Account balance unavailable`)이 없다.
- [ ] (g) 바이낸스 블록 `평가액`(증거금+손익)·`잔여 금액 — 바이낸스` USDT 값이 바이낸스 선물 지갑 화면의 Margin Balance·Available Balance 와 같다.
- [ ] (h) `잔여 금액 — 빗썸` 이 빗썸 KRW 보유(주문 잠금 제외)와 같다.

## Discord 수신 체크리스트 (owner-alert-channel AC13)

자기 Discord 서버에 pnl·ops 채널 webhook 을 만들어 `OWNER_ALERT_DISCORD_ENABLED=true` 로 로컬 batch 를 띄운 뒤 확인하고, 결과를 **PR 코멘트**로 기록한다.

- [ ] (a) 기동 로그에 `monitor not started` 가 없고 `owner-alert discord webhooks:` INFO 가 있다.
- [ ] (b) 정시 보고가 pnl 채널에 **무음**(알림 소리·배지 없음)으로 파란 embed 로 오고, 형식이 위 "알림 메시지 예" 와 같다.
- [ ] (c) 수익 알림(순수익률 1% 도달 시 — env 를 실제와 다르게 바꾸지 않는다)이 pnl 채널에 **무음**으로 온다(메일은 `OWNER_ALERT_PROFIT_EMAIL=true` 를 준 경우만).
- [ ] (d) 중단·복구가 ops 채널에 소리로 온다(메일은 종류별 `_EMAIL=true` 를 준 경우만, Wi-Fi 를 끄거나 FX 수집 지연 등 자연 발생 시). 관찰 기회가 없으면 "미관찰"로 기록한다.
- [ ] (e) webhook 하나만 설정하면 모든 알림이 그 채널로 온다.

## 계정 알림 Discord 체크리스트 (owner-account-alerts AC14)

자기 Discord 서버의 pnl 채널 webhook 으로 로컬 batch 를 띄운 뒤 확인하고, 결과를 **PR 코멘트**로 기록한다. 테스트 목적으로 실제 거래하지 않는다.
(c)(d)(e) 는 관찰 기회가 없으면 "미관찰"로 기록한다.

- [ ] (a) 기동 INFO `owner-alert routes:` 에 3종이 기본 경로로 보인다(`position-changed=discord(PNL,SILENT), net-percent-swing=off, unrecovered-reminder=discord(PNL,SILENT)`). 급변은 기본이 꺼져 있다. 받으려면 `OWNER_ALERT_NET_PERCENT_SWING_DISCORD=pnl` 을 주고(`_PUSH` 를 주지 않으면 SOUND) 다시 확인한다.
- [ ] (b) 첫 기동에 포지션 변경 알림이 없다.
- [ ] (c) 실제 포지션이 바뀌었을 때 pnl 채널에 **무음**으로 변경 알림이 온다(메일은 `OWNER_ALERT_POSITION_CHANGED_EMAIL=true` 를 준 경우만). manual 모드에서 빗썸만 바뀌었으면 헤지 불일치 경고가 한 번만 붙는다.
- [ ] (d) (`OWNER_ALERT_NET_PERCENT_SWING_DISCORD=pnl` 로 켠 경우) 순수익률이 한 시간 안에 0.5%p 넘게 움직이면 pnl 채널에 **소리**로 오고 메일은 없다. 기본 구성에서는 알림이 오지 않는 것이 정상이다.
- [ ] (e) 미반영 항목이 있으면 09시 이후 그 항목이 확인된 첫 회차에 pnl 채널로 **무음** 리마인더가 오고, 그날은 다시 오지 않는다.

## 기준 포지션 단계 알림 체크리스트 (#131 AC10)

자기 Discord 서버의 pnl 채널 webhook 과 실계정으로 로컬 batch 를 띄운 뒤 확인하고, 결과를 **PR 코멘트**로 기록한다. 테스트 목적으로 실제 거래하지 않는다.

- [ ] (a) 기동 INFO `owner-alert routes:` 에 `reference-step=discord(PNL,SILENT)` 가 보인다.
- [ ] (b) 기동·기준 전환 직후에는 단계 알림이 오지 않는다.
- [ ] (c) 실계정으로 단계 알림을 pnl 채널에서 **1건 이상** 받았고(무음, 메일 없음), 제목·칸의 차이·기준 매수김프가 실제 값과 합리적으로 맞는다. 관찰 기회가 없으면 "미관찰"로 기록한다.

## 청산 근접 알림 체크리스트 (#141)

- [ ] (a) Discord 가 켜진 상태에서 기동 INFO `owner-alert routes:` 에 `liquidation-proximity=discord(PNL,HERE)` 와 `liquidation-eased=discord(PNL,SILENT)` 가 보인다(Discord 가 꺼져 있으면 둘 다 `off`).
- [ ] (b) 수동 모드(`MANUAL_ENV`)에서는 청산 근접 알림이 오지 않는다.
- [ ] (c) 경계를 넘는 관찰 기회가 있으면 pnl 채널(`@here`)에서 1건을 받았고(메일은 `OWNER_ALERT_LIQUIDATION_PROXIMITY_EMAIL=true` 를 준 경우만) 진행률·마크가·청산가·진입가가 바이낸스 화면과 합리적으로 맞는다. 없으면 "미관찰"로 기록한다.
- [ ] (d) (#158) 배포 뒤 `flyway_schema_history` 에 V30(`allow liquidation level 95`)이 성공으로 있다. 95 경계를 넘는 관찰 기회가 있으면 제목 `청산 근접 95% · 예약 손절 곧 발동 — 빗썸 매도 준비` 1건을 받았다. 없으면 "미관찰"로 기록한다.
- [ ] (e) (#158) 배포 순서: API(Flyway V30)를 batch 보다 먼저 올린다. batch 가 먼저 뜨면 level 95 저장이 CHECK 에 막혀 진행률 95 이상인 동안 그 회차 상태·outbox 저장이 실패한다.
  롤백: 이전 코드는 level 95 를 읽지 못하므로(`require`) 롤백 전에 `UPDATE account_pnl_monitor_state SET liquidation_level = 90 WHERE liquidation_level = 95` 로 내린다.

## 헤지 풀림·보유 기한 체크리스트 (#163)

- [ ] (a) Discord 가 켜진 상태에서 기동 INFO `owner-alert routes:` 에 `hedge-broken=discord(PNL,HERE)` 와 `box-timeout=discord(PNL,SOUND)` 가 보인다(Discord 가 꺼져 있으면 둘 다 `off`).
- [ ] (b) 배포 뒤 `flyway_schema_history` 에 V33(`add position guard state`)이 성공으로 있다.
- [ ] (c) 배포 순서: API(Flyway V33)를 batch 보다 먼저 올렸다. 롤백 시 이전 binary 는 새 열을 모른 채 무시하므로 롤백 SQL 은 없다.
- [ ] (d) `ACCOUNT_PNL_POSITION_HISTORY_ENABLED=false` 라면 batch 로그에 WARN `BOX_TIMEOUT disabled: position history is off` 가 보이고 보유 기한 알림은 오지 않는 것을 안다.

## 청산 근접 단계 알림 (#141)

바이낸스 선물 포지션의 진입가→청산가 진행률이 50·60·70·80·90·95% 경계를 넘을 때 알린다. 같은 모니터 회차·outbox·라우팅을 쓰며 새 Job·테이블은 없다
(상태는 `account_pnl_monitor_state` 의 V27 nullable 3열에 outbox 와 같은 트랜잭션으로 저장, level 95 허용은 V30). 문구 정본은 [message-spec](../work/alert-message-template/message-spec.md) 이다.

- **진행률** = `(마크가 − 진입가) / (청산가 − 진입가) × 100`. 숏·롱 모두 이 식 하나다. 소수 4자리에서 0 쪽으로 절사해 49.99 가 50 으로 올라가지 않는다(표시도 소수 1자리 절사).
  유리한 쪽(숏에서 마크가 < 진입가)이면 0 이하다. 청산가와 진입가가 같거나 청산가가 반대쪽이면 판정하지 않는다.
- **경계**: 50·60·70·80·90·95%. 한 회차에 여러 경계를 넘으면 **가장 높은 하나만** 보낸다(45→93 은 90 한 건, 45→96 은 95 한 건).
- **95% = 예약 손절 지점**(#158): 3배면 진입가 +31.2% 다. 제목이 `청산 근접 95% · 예약 손절 곧 발동 — 빗썸 매도 준비` 이고
  메일에 "빗썸 매도를 준비하세요" 안내가 붙는다.
- **재무장**: 알린 경계에서 10%p 아래 밑으로 내려가야 그 경계를 다시 알린다(60 을 알렸다면 진행률이 50 아래, 95 를 알렸다면 85 아래로 가야 한다).
  55↔49·96↔86 진동에는 반복 알리지 않는다. 95 를 알린 뒤 80~85 로 내려가면 완화 1건(95→90)이고, 그 뒤 90 은 80 밑으로 가야 다시 알린다.
- **완화 알림**: 재무장될 만큼 내려가면 `LIQUIDATION_EASED` 1건(기본 Discord pnl 무음, 메일 없음)을 보낸다. 한 회차에 경계 여럿이 재무장돼도 1건이다.
  진입가 변경 재무장·포지션 종료·방향 변경에는 보내지 않는다.
- **포지션 종료**: 실계정 성공 회차에서 바이낸스 leg 가 flat 이면 상태를 비운다(알림 없음).
- **진입가 변경**: 추가 진입 등으로 진입가가 바뀌면 현재 경계가 1회 다시 올 수 있다. 방향이 바뀌면 level 0 에서 판정한다.
- **판정하지 않는 회차**(상태 유지): 관측 실패, 수동 모드(`MANUAL_ENV`), 청산가 없음(0·조회 실패), 계정 알림이 꺼진 설정.

한계:

- 1분 회차라 그 사이의 급등은 회차 시점 값으로만 본다. 여러 경계를 한 번에 넘으면 가장 높은 것 하나만 온다.
- 관측 실패 회차(호가 지연·환율 지연 등)에는 판정하지 않는다. 청산가는 거래소 추정값이다.
- 교차 마진은 지갑 잔고가 청산가를 움직이므로 같은 포지션에서도 진행률이 바뀔 수 있다.
- hedge mode 의 LONG 행은 바이낸스 어댑터가 읽지 않아 판정하지 않는다.
- 전달은 at-least-once 다(다른 owner 알림과 같다).

## 헤지 풀림·보유 기한 알림 (#163)

같은 모니터 회차·outbox·라우팅을 쓰며 새 Job·테이블은 없다. 경로는 위 "기본 라우팅" 표(`hedge-broken` pnl·`@here`, `box-timeout` pnl·소리, 둘 다 메일 없음)와 종류별 override env 를 따른다.
문구 정본은 [message-spec](../work/alert-message-template/message-spec.md) 이다. 상태는 `account_pnl_monitor_state` 의 V33 5열에 outbox 와 같은 version 조건부 트랜잭션으로 저장한다.

- **헤지 풀림(`HEDGE_BROKEN`)**: 빗썸 현물·바이낸스 선물 중 한쪽만 남은 상태가 **연속 2회차** 성공 회차에서 이어지면 1건 보낸다. 제목은 남은 레그로 갈린다(빗썸만 남음 `헤지 풀림 · 빗썸 현물 즉시 매도 필요`, 바이낸스만 남음 `헤지 풀림 · 바이낸스 선물 정리 필요`).
  - 에피소드당 1회다. 헤지가 회복되면(두 레그가 다시 모두 있으면) 회차 카운트가 0 으로 돌아가고 발송 표시가 풀려(재무장) 다시 풀릴 때 다시 알린다.
  - 에피소드가 바뀐 것을 보면(닫힘을 놓침) 처음부터 다시 센다. 두 레그가 모두 없으면 상태를 비운다.
- **보유 기한(`BOX_TIMEOUT`)**: 열린 포지션 건이 `OWNER_ALERT_BOX_MAX_HOLD_DAYS`(기본 60일)를 넘으면 1건 보낸다. 기한 시작은 건의 열린 시각이다. 에피소드당 1회이고 재무장은 없다.
- **판정하지 않는 회차**: 실패 회차와 바이낸스 수동 모드(`MANUAL_ENV`)는 판정하지 않고 상태도 그대로 둔다.
- **이력 기록 실패 뒤 재진입 보정**: 상태는 포지션 이력보다 먼저 저장된다. 닫힘 회차의 이력 기록이 실패한 뒤 재진입하면 이력은 새 포지션을 이전 건의 연속으로 기록하므로, 모니터가 직접 본 마지막 닫힘 시각(`guard_closed_observed_at`)이 건의 열린 시각보다 늦으면 그 시각을 기한 시작으로 쓴다.
- **`ACCOUNT_PNL_POSITION_HISTORY_ENABLED=false` 면 `BOX_TIMEOUT` 은 나가지 않는다**(열린 건을 읽을 수 없다). 기동 시 WARN `BOX_TIMEOUT disabled: position history is off` 한 줄이 남는다. 헤지 풀림 판정은 그대로 동작한다.
- 열린 건 조회가 일시 실패한 회차는 `BOX_TIMEOUT` 판정만 건너뛰고 헤지 풀림은 판정한다.
- **V33**: `account_pnl_monitor_state` 에 열 5개(`guard_episode_id`·`unhedged_rounds`·`hedge_broken_sent`·`box_timeout_sent`·`guard_closed_observed_at`)와 CHECK 하나를 더한다. 수량·가격은 저장하지 않는다. 기존 행은 기본값(에피소드 없음·미헤지 0회·미발송)으로 채워진다.

### V33 배포와 롤백

- V33 은 **additive** 다 — 롤백 SQL 은 없다. 이전 binary 의 INSERT·UPDATE 는 열 이름을 명시하고 새 열은 기본값/NULL 허용이라 새 열을 모른 채 그대로 동작하고, 새 열 값은 무시된다(보존된다).
- **API(Flyway V33) 먼저 → batch.** 새 batch 가 V33 보다 먼저 뜨면 상태 로드가 `Unknown column` 으로 실패해 회차가 실패로 남는다.
- 신 → 구 binary 로 되돌리면 이 두 알림만 멈춘다. 다시 신 binary 로 올리면 보존된 상태에서 이어 판정한다. 스키마는 되돌리지 않는다.

## V34 배포 순서 (#198)

V34 는 `account_pnl_observation_breakdown` 테이블을 새로 만든다(CREATE TABLE only, additive, 롤백 SQL 없음). batch 모니터 회차가 HOLDING 관측을 남길 때 같은 트랜잭션에서 거래소별 손익·비용 분해 행을 함께 INSERT 하고, API `GET /api/v1/account-pnl/live` 가 이를 읽는다. 설계는 [design](../work/issue-198-account-live-position/design.md)이다.

- **API(Flyway V34) 먼저 → batch.** batch 가 V34 보다 먼저 뜨면 HOLDING 회차의 breakdown INSERT 가 실패해 그 회차의 관측·사건 기록이 롤백된다(알림·`account_pnl_latest` 는 별개라 영향 없다).
- 이전 binary 는 새 테이블을 모른 채 그대로 동작하므로 롤백 SQL 은 없고 스키마는 되돌리지 않는다.
- 배포 직후 V34 이전 관측만 있으면 `/live` 의 `observation.breakdown` 은 `null`(200)이다. 다음 HOLDING 회차부터 채워진다.
- 보존 정리(#148)는 breakdown 행을 레그 행과 함께 관측보다 먼저 지운다(FK).

### V34 체크리스트

- [ ] (a) 배포 뒤 `flyway_schema_history` 에 version 34 가 성공으로 있다.
- [ ] (b) V34 확인 뒤 batch 를 재시작했다.
- [ ] (c) HOLDING 중이면 `account_pnl_observation_breakdown` 행이 회차마다 늘어난다.

## 알림 문구 템플릿화 배포 (V23)

owner 알림 21종과 회원 김프 메일 1종의 문구는 `domain.alertmessage` 템플릿이 만들고, Discord 는 embed 칸으로 보낸다.
칸 배치는 outbox `account_pnl_mail.discord_layout`(V23, `TEXT NULL`, additive)에 JSON 으로 보존한다. 문구 정본은 [message-spec](../work/alert-message-template/message-spec.md) 이다.

- **배포 순서: API(Flyway V23) 먼저 → batch.** 새 batch 가 V23 보다 먼저 뜨면 `account_pnl_mail` INSERT·claim SELECT 가 `Unknown column 'discord_layout'` 로 실패하고
  해당 batch Job 이 Failure 가 되어 OperatorAlert(Slack)가 온다. 이때 owner 실계정·운영·시장 알림의 enqueue 와 기존 대기 행(EMAIL 포함) 전달이 V23 적용 전까지 모두 멈춘다.
  **데이터 손상은 없다** — 대기 행은 남아 있다가 V23 적용 뒤 전달된다.
- 롤백 SQL 은 없다. 열은 남겨 둬도 구 binary 에 영향이 없다.
- `discord_layout` 이 `NULL` 인 행(V23 이전에 쌓인 옛 행)은 제목·설명만 있는 embed(`title`·`description`·`color`)로 그대로 보낸다.
- 손상 행(JSON 오류·`v` 불일치·필수 키 누락·`DiscordMessage` 조립 실패 — reason 이 각각 `json`·`version`·`shape`)도 그 행만 `layout = null` 로 보고 같은 embed 로 보낸다.
  claim 전체는 멈추지 않으며 WARN `Owner alert discord layout unreadable; sending plain description: id={}, reason={}` 한 줄만 남는다(본문·칸 값·URL·예외 메시지는 남기지 않는다).

## 포지션 이력 (#129)

모니터가 회차마다 포지션 변화와 그 시점의 순손익·김프를 DB 에 남긴다. 알림과 별개의 기록이며, 이 기록이 실패해도 회차 결과·알림 전달은 바뀌지 않는다
(실패하면 WARN `Account position history record failed: error=<예외 클래스>` 한 줄만 남고 수량·가격·예외 메시지는 남지 않는다).

### 무엇이 쌓이는가

| 테이블 | 내용 |
|---|---|
| `account_position_episode` | 포지션 한 건. 어느 한 leg 라도 있으면 열림(`status='OPEN'`), 둘 다 비면 닫힘(`'CLOSED'`). 열린 건은 항상 최대 1개 |
| `account_position_event` | 건 안의 사건(`OPENED`·`INCREASED`·`REDUCED`·`ADJUSTED`·`CLOSED`). 회차당 최대 1건, `seq` 로 순서 |
| `account_pnl_observation` | 1분 관측. `kind='HOLDING'`(열린 건 — 순수익률·순손익 있음), `kind='FLAT'`(열린 건 없음 + 기준 건 있음 — 순수익률·순손익은 `NULL`, 김프·환율·청산가만) |
| `account_foreign_leg_observation` | 바이낸스 leg 관측(V28, #139). 키 `(episode_id, observed_at)`, HOLDING 관측과 같은 트랜잭션에만 생긴다(FLAT·관측 0행이면 없음). 수동 모드면 행이 없다. `leverage`·`margin_type`·`liquidation_price`·`mark_price`·`isolated_margin`·`maint_margin`·`entry_commission_usdt`·`funding_usdt`·`position_source='EXCHANGE_API'`. 반영되지 않은 값은 0 이 아니라 `NULL` |
| `account_korea_leg_observation` | 한국 leg 관측(V28, #139). 키 `(episode_id, observed_at)`, HOLDING 관측과 같은 트랜잭션에만 생긴다. `entry_fee_krw`, 미반영이면 `NULL` |

- 수량·평단은 소수 손실 없이 비교하려고 10진 **문자열** 열로 저장한다(`korea_quantity` 등). 숫자 연산이 필요하면 `CAST` 한다.
- 건 행의 `position_source` 는 개설 시 출처이며, 이후 바뀐 출처(바이낸스 manual 모드 env 변경 등)는 사건 행의 `position_source` 에 남는다.
- 실계정 값이므로 테이블 내용은 이슈·PR·채팅에 붙여넣지 않는다.

### 첫 배포 시 `opened_at` 의미

배포 시점에 이미 포지션을 들고 있으면 첫 회차에 `OPENED` 가 남는다. 이때 `opened_at` 은 **실제 진입 시각이 아니라 첫 관측 시각**이다.
포지션이 없고 과거 건도 없으면 아무것도 쌓이지 않고, 첫 포지션을 정리한 뒤부터 `FLAT` 관측이 시작된다.

### 한계

- 관측은 **1분 표본**이다. 두 회차 사이에 열렸다 닫힌 포지션은 어느 회차에도 보이지 않아 기록되지 않는다(체결 기준 복원은 #130).
- 상태 저장에 성공한 회차의 관측만 남는다. 버전 충돌·취소로 건너뛴 회차의 관측은 버린다.
- `FLAT` 청산가 계산이 실패하는 회차(호가 깊이 부족 등)는 관측 행이 없다.
- `entry_premium_percent` 분모는 2026-12-08 배포(#192)부터 진입 평단에서 현재 국내 정리가로 바뀌었다. 그 전 행은 옛 정의이며 재계산하지 않는다. 두 구간을 직접 비교하지 않는다.

### 확인 쿼리

수량·금액 열은 조회하지 않는다.

```sql
-- 1) 지금 열린 건과 사건 수 (0 또는 1행)
SELECT id, opened_at, position_source, event_count
FROM account_position_episode
WHERE status = 'OPEN';

-- 2) 최근 사건 10건
SELECT episode_id, seq, event_type, occurred_at, hedged, position_source
FROM account_position_event
ORDER BY occurred_at DESC, id DESC
LIMIT 10;

-- 3) 최근 1시간 관측이 매분 쌓이는지 (종류별 건수·마지막 관측 시각)
SELECT kind, COUNT(*) AS rounds, MAX(observed_at) AS last_observed_at
FROM account_pnl_observation
WHERE observed_at >= UTC_TIMESTAMP(6) - INTERVAL 1 HOUR
GROUP BY kind;
```

시각 열은 UTC `DATETIME(6)` 이다. 정상이면 3) 의 `rounds` 가 약 60 이다(열린 건도 기준 건도 없는 기간에는 0).

### 끄는 법

`ACCOUNT_PNL_POSITION_HISTORY_ENABLED=false` 후 batch 재시작. 이력 기록만 멈추고 알림·정시 보고·계정 알림은 그대로다.
다시 켜면 그 시점의 포지션을 새 관측으로 이어 쓰며, 꺼 둔 동안의 변화는 사건으로 복원되지 않는다.

### 보존 정리 (#148)

배치 Job `AccountObservationRetentionJob`(JobId `account_observation_retention`, 락 `lock:account-pnl:observation-retention`, lease 150s, timeout 120s)이
1시간(`fixedDelay`)마다 `observed_at < now − retention`(기본 365일) 인 `account_pnl_observation` 행과 그 키의
`account_foreign_leg_observation`·`account_korea_leg_observation` 행을 오래된 순 1000행씩, 레그 먼저·관측 나중으로 한 트랜잭션에 지운다.
`account_position_episode`·`account_position_event`(건·사건)는 **절대 지우지 않는다.** `ACCOUNT_PNL_MONITOR_ENABLED`·`ACCOUNT_PNL_POSITION_HISTORY_ENABLED` 와 무관하게
돈다(batch scheduling 이 켜져 있고 `ACCOUNT_PNL_OBSERVATION_RETENTION_ENABLED` 가 `true` 이면).

- **삭제는 되돌릴 수 없다.** 복구는 DB 백업뿐이다.
- **시작 검증:** `ACCOUNT_PNL_OBSERVATION_RETENTION` 이 `account-pnl-monitor.realized-pnl.max-age`(기본 90d) + 1일 이하이면 batch 가 시작하지 않는다
  (`IllegalStateException`). 정산(#130)이 정리 시점 환율을 관측에서 찾기 때문이다(`findFxAt`, 10분 허용). 실패 메시지:
  `account-pnl-monitor.position-history.retention.retention (PT2160H) must be longer than account-pnl-monitor.realized-pnl.max-age (PT2160H) plus PT24H` (Duration 은 ISO-8601 로 찍힌다 — `PT2160H` = 90일, `PT24H` = 1일).
  두 키 중 하나를 고친다.
- **긴급 중지:** `ACCOUNT_PNL_OBSERVATION_RETENTION_ENABLED=false` 후 batch 재시작. migration·롤백 SQL 은 없다. 이미 지운 행은 돌아오지 않는다.
- **처리량:** 회차당 최대 50배치(5만 행). 1h 간격이면 하루 약 120만 행이다. 상한에 닿으면 WARN 을 남기고 다음 회차에 이어 간다.
- **확인할 로그:**
  - `Account observation retention done - deleted=…, batches=…` — 정상 종료(INFO).
  - `Account observation retention reached per-run safety cap - deleted=…, maxBatches=…, batchSize=…` — 상한 도달(WARN). 밀린 양이 많다는 뜻이며 다음 회차에 이어진다.
  - `Account observation retention failed - error=…` — 삭제 실패(ERROR). 그 회차는 Failure 다.
  - `Account observation retention cancelled - deleted=…, batches=…` — 종료·취소로 중단(WARN).
- **주의:** `..._BATCH_SIZE` 를 크게 올리면 레그 DELETE 의 row constructor 가 최대 2만 placeholder 가 되고, MySQL `range_optimizer_max_mem_size` 를 넘으면
  full scan 으로 떨어질 수 있다. 올리기 전에 EXPLAIN 으로 확인한다. `..._BATCH_SIZE` 와 `..._MAX_BATCHES_PER_RUN` 을 함께 올리면 120s timeout 에 걸릴 수 있다.

### V24 배포와 롤백

- V24 는 **additive** 다 — 새 테이블 3개와 인덱스만 만들고 기존 테이블을 건드리지 않는다. **롤백 SQL 은 없다.**
- **API(Flyway V24) 먼저 → batch.** 새 batch 가 V24 보다 먼저 뜨면 이력 INSERT 가 `Table ... doesn't exist` 로 실패하지만 위 WARN 만 남고
  알림은 정상이다. API 배포 뒤 다음 회차부터 기록된다.
- 구 binary 로 되돌려도 안전하다 — 구 binary 는 새 테이블을 쓰지 않으며 테이블은 남는다.
- 완전히 접으려면 끄는 법대로 끄고 테이블의 행을 `account_foreign_leg_observation`·`account_korea_leg_observation` → `account_pnl_observation` → `account_position_event` → `account_position_episode` 순(FK)으로 지운다.
  테이블 자체는 migration 소유이므로 drop 하지 않는다.

### V25 배포와 롤백 (#131)

- V25 는 **additive** 다 — `account_pnl_monitor_state` 에 NULL 허용 열 6개(기준 leg 4·국면·단계)와 CHECK 하나를 더할 뿐이다. **롤백 SQL 은 없다.**
- **API(Flyway V25) 먼저 → batch.** 새 batch 가 V25 보다 먼저 뜨면 상태 로드가 `Unknown column` 으로 실패해 회차가 실패로 남는다.
- 구 binary 로 되돌려도 안전하다 — 구 binary 의 INSERT·UPDATE 는 새 열을 건드리지 않아 그대로 동작하고 새 열 값을 보존한다. 단계 알림만 멈춘다.
  다시 신 binary 로 올리면 보존된 기준·단계에서 이어 판정한다. 이때 단계 상태는 롤백 시점의 값이다 — 롤백 기간 중 같은 가격으로 재진입한 경우에만 오래된 level 때문에 알림이 한 번 나갈 수 있다. 스키마는 되돌리지 않는다.

### V28 배포와 롤백 (#139)

- V28 은 **additive** 다 — 새 테이블 2개(`account_foreign_leg_observation`·`account_korea_leg_observation`)만 만들고(CREATE TABLE) 기존 테이블을 건드리지 않는다. **롤백 SQL 은 없다.**
- **API(Flyway V28) 먼저 → batch.** 새 batch 가 V28 보다 먼저 뜨면 레그 INSERT 가 `Table ... doesn't exist` 로 실패한다. 레그 저장 실패는 그 회차의 관측·건·사건까지 롤백하지만 Job 은 기존처럼 best-effort 라 WARN 만 남고 알림은 정상이다. API 배포 뒤 다음 회차부터 기록된다.
- 구 binary 로 되돌려도 안전하다 — 구 binary 는 새 테이블을 쓰지 않으며 테이블은 남는다.
- 레그 테이블의 행을 지워야 하면 자식인 두 레그 테이블을 먼저 지운 뒤 `account_pnl_observation` 을 지운다(FK). 테이블 자체는 migration 소유이므로 drop 하지 않는다.

## 확정 손익 (#130)

정리 사건(`REDUCED`·`ADJUSTED`·`CLOSED`)이 생긴 포지션 건에 대해, 별도 Job `account_realized_pnl`이 5분마다 거래소 체결 내역을 읽어 실현 손익을 건 행에 확정한다.
모니터 회차(순손익·알림)와 분리돼 있어 정산이 실패해도 알림은 바뀌지 않는다. 거래소 호출은 모두 GET이다.

### 어떻게 계산하나

- 조회 창은 `(max(앞 건 closed_at, opened_at − 1시간), 정리 사건 시각]`이다. 앞 건이 없으면 `opened_at − 1시간`부터다. 사건 시각 뒤 2분이 지나야 읽는다(체결 반영 지연).
  - 앞 건이 90일 넘게 전에 닫혔어도 창은 진입 1시간 전부터라 새 건은 정산 대상이다.
  - 대신 모니터가 1시간 넘게 꺼진 동안 연 체결은 창 밖이 되어 수량이 맞지 않고 `PENDING`(`KOREA_QUANTITY`·`FOREIGN_QUANTITY`)으로 남는다.
- 빗썸(KRW): 창 안 KRW-BTC 체결을 시각 순으로 이동평균 원가(매수 수수료 포함)에 적용한다. 매도마다 `(체결금액 − 수수료) − 판 수량 × 평균 원가`를 더한다.
  - 보유 0 에서 dust(0.0001 BTC) 미만을 팔면(앞 건의 dust 잔량을 이 건 첫 매수 전에 판 경우) 원가 0 으로 `(체결금액 − 수수료)`를 실현한다. dust 이상이면 원가를 정할 수 없어 `KOREA_QUANTITY`로 미확정이다.
- 바이낸스(USDT): 창 안 BTCUSDT 체결의 `realizedPnl` 합 − 수수료(절댓값) 합 + 펀딩(`FUNDING_FEE`) 합. BNB 수수료는 체결 시각 1분봉 시가로 USDT 환산한다.
- 합계(KRW) = 빗썸 + 바이낸스 순 × 환율. 환율은 정리 회차에 모니터가 남긴 관측 행의 환율(실시간)이고, 없으면 10분 안 직전 관측, 그것도 없으면 FX 최신 값이다. `fx_observed_at`이 실제로 쓴 환율 시각이다.
- 매번 창 전체를 다시 계산한다. 같은 사건을 다시 정산해도 증분을 더하지 않으므로 같은 체결이 두 번 세어지지 않는다.

### 확정 조건과 상태

- 창 안 체결의 순수량이 사건 시점 보유량과 맞아야 그 쪽을 확정한다. 빗썸은 dust(0.0001 BTC) 미만 차이, 바이낸스는 정확히 같아야 한다.
- `korea_settlement`·`foreign_settlement`: `PENDING`(미확정) · `CONFIRMED`(확정) · `MANUAL`(바이낸스 수동 모드 — 바이낸스 값과 합계는 `NULL`). `NULL`이면 정리 사건이 아직 없다.
- 두 쪽이 확정(또는 바이낸스 MANUAL)되면 `settled_seq`·`settled_at`이 채워진다.
- **값의 뜻:** `total_realized_krw`·`fx_rate`·`fx_observed_at`은 `settled_seq` 사건 기준의 확정 합계다. 뒤 사건 정산이 미확정으로 끝나도 지워지거나 바뀌지 않는다.
  쪽별 값(`korea_realized_krw`, 바이낸스 3값)은 그 쪽의 마지막으로 성공한 계산 결과다(환율 실패로 `foreign_settlement = PENDING`인 바이낸스 값 포함). 조회·수량 실패로 계산하지 못한 시도는 이전 값을 그대로 둔다. `settlement_target_seq`가 `settled_seq`보다 크면 쪽 값이 합계보다 새 사건 기준일 수 있다.
- 두 쪽이 모두 확정됐는데 환율을 못 구하면 `foreign_settlement = PENDING`, `settlement_failure = FX`다. 이때 바이낸스 값은 채워져 있지만 합계는 `NULL`이고 다음 시도에 다시 계산한다.
- 실패 사유 `settlement_failure`: `KOREA_READ`·`FOREIGN_READ`(조회 실패) · `KOREA_QUANTITY`·`FOREIGN_QUANTITY`(순수량 불일치 — 체결 반영 지연이나 창 밖 체결) · `FX` · `WINDOW_LIMIT`(빗썸 20페이지, 바이낸스 한 7일 창 1000건 초과).
- 시도 횟수와 `settlement_next_at`(5분 × 2^(시도−1), 최대 6시간)은 **거래소를 읽기 전, 시도를 시작할 때** 기록한다. 그래서 timeout·취소로 결과를 기록하지 못한 시도도 미뤄진다.
  확정되면 `settlement_attempts`·`settlement_next_at`·`settlement_failure`를 비운다.
  미룬 건은 건너뛰고 다음 건을 정산하므로 한 건이 다른 건을 막지 않는다. 새 정리 사건이 생기면 바로 다시 본다.

### 전제와 한계

- **전용 계좌 전제:** 포지션 건은 계좌의 빗썸 KRW-BTC와 바이낸스 BTCUSDT **전체**다. 같은 계좌에서 전략과 무관한 BTC 거래를 하면 그 손익도 건에 들어간다. 바이낸스 롱 체결도 창 안이면 합산되며, 사건 시점에 롱이 남아 있으면 수량이 맞지 않아 PENDING이다.
- **90일 한도:** 조회 창 시작이 90일보다 오래된 건은 정산하지 않는다(바이낸스 펀딩 이력 보관 3개월). 상태가 `NULL`이나 `PENDING`으로 남는다. 창 시작은 늦어도 `opened_at − 1시간`이므로 진입 뒤 90일 안에 정리한 건은 이 한도에 걸리지 않는다.
- **dust:** 팔지 않고 남은 dust(0.0001 BTC 미만)의 원가는 실현 손익에 넣지 않는다. 그만큼 `Σ매도 − Σ매수` 현금 흐름과 다를 수 있다.
- **잔여 위험:** 7일보다 오래 전에 낸 지정가 주문 두 개가 창 안에서 같은 수량으로 사고팔면, 순수량이 0이라 대조를 통과하고 그 왕복 손익만 빠진 채 확정될 수 있다.
- 입출금으로 BTC가 들어오고 나가면 수량이 맞지 않아 그 건은 PENDING으로 남는다.

### 확인 쿼리

금액 열은 이슈·PR·채팅에 붙여넣지 않는다.

```sql
-- 정산 상태 (금액 제외)
SELECT id, status, closed_at, korea_settlement, foreign_settlement, settled_seq, settled_at,
       settlement_attempts, settlement_failure, settlement_next_at, fx_observed_at
FROM account_position_episode
ORDER BY id DESC
LIMIT 10;
```

### owner 대조 체크리스트 (#130 AC10)

seed 건(2026-10-28~11-08) 또는 실제 정리 건으로 로컬 batch를 띄워 확인하고, 결과를 **PR 코멘트**로 남긴다(금액은 적지 않고 일치 여부만).

- [ ] (a) 정산 로그 `Account realized PnL settlement`에 대상 건 id·seq와 상태가 남는다.
- [ ] (b) 위 쿼리에서 그 건의 두 상태가 `CONFIRMED`다. `PENDING`이면 `settlement_failure` 범주를 기록한다(seed 건은 `opened_at`이 근사값이라 수량이 맞지 않을 수 있다).
- [ ] (c) `korea_realized_krw`가 빗썸 거래 내역(해당 기간 KRW-BTC 매수·매도 체결금액과 수수료)으로 손계산한 값과 맞는다.
- [ ] (d) `foreign_realized_pnl_usdt`·`foreign_commission_usdt`·`foreign_funding_usdt`가 바이낸스 거래 내역(실현 손익·수수료·펀딩비)의 기간 합과 맞는다.

### 끄는 법

`ACCOUNT_PNL_REALIZED_PNL_ENABLED=false` 후 batch 재시작. 정산만 멈추고 다시 켜면 남은 정리 사건을 이어서 정산한다.

### V26 배포와 롤백

- V26은 **additive**다 — `account_position_episode`에 NULL 허용 열과 CHECK 두 개를 더한다. **롤백 SQL은 없다.**
- **API(Flyway V26) 먼저 → batch.** 새 batch가 V26보다 먼저 뜨면 정산 Job이 `Unknown column`으로 실패한다(ops 신호 대상). 모니터·알림은 영향 없다.
- 구 binary로 되돌려도 안전하다 — 구 binary는 새 열을 쓰지 않는다.

## 확정 손익 장부 (#183)

정산이 끝난 건(위 확정 손익 #130)을 owner 만 모아 보는 읽기 전용 장부다. `account_position_episode` 만 읽고 새 테이블·migration 은 없다.
화면은 web 거래통계 › 기록(`/stats/history`, 옛 `/pnl`은 이리로 307 이동)이고 헤더 "거래통계" 메뉴는 owner 일 때만 보인다. 호출 예는 `http/api/account-pnl.http`다.

### endpoint

| endpoint | 내용 |
|---|---|
| `GET /api/v1/account-pnl/episodes?from&to&size&cursor` | 건 목록. `opened_at DESC, id DESC`, `[from,to)`는 `opened_at`에 적용. `size` 기본 100·최대 500, 다음 페이지는 응답 `nextCursor`를 `cursor`로 넘긴다 |
| `GET /api/v1/account-pnl/summary` | 전체 기간 요약(확정 합계·건수·월별·누적 곡선·시드 대비 수익률) |

### 접근 규칙 (fail-closed)

- 토큰이 없으면 401. 허가 목록에 없는 회원·회원 행 없음·허가 목록이 빈 경우는 모두 404 `ACCOUNT_PNL_NOT_FOUND`로 같다 — 응답만으로 원인을 구분할 수 없다.
- 허가 목록은 `ACCOUNT_PNL_OWNER_EMAILS`(쉼표 구분)다. **지정하지 않으면 `TRADE_PREPARATION_OWNER_EMAILS`를 쓴다.** 둘 다 비면 아무도 못 본다. **주의:** `ACCOUNT_PNL_OWNER_EMAILS=` 처럼 빈 값으로 정의하면 `${A:${B:}}` 폴백이 일어나지 않아 `TRADE_PREPARATION_OWNER_EMAILS` 를 써도 전원 404 다(정의하지 않거나 줄을 지운다).
- 값은 `member.email`에 **저장된 표기와 정확히 일치**해야 한다. 대소문자만 달라도 404다([deployment 런북](deployment.md)의 허가 목록 절 참조).
- 형식이 틀린 쿼리 파라미터(날짜·숫자)는 owner 판정 전에 400 `INVALID_ARGUMENT`가 나므로 400 으로 owner 여부를 판단하지 않는다.

### 설정

| 이름 | 필수 | 설명 |
|---|---|---|
| `ACCOUNT_PNL_OWNER_EMAILS` | 아니오 | 장부 허가 목록. 기본은 `TRADE_PREPARATION_OWNER_EMAILS` |
| `ACCOUNT_PNL_SEED_KRW` | 아니오 | 시드(원). 비우면 `seedKrw`·`returnPercent`가 `null`이라 수익률을 내지 않는다. **0 이하이거나 숫자가 아니면 api 가 기동하지 않는다** |

알림 라우팅 override 는 위 "종류별 override env"의 `OWNER_ALERT_REALIZED_PNL_SETTLED_{EMAIL,DISCORD,PUSH}`다. 이 env 는 api 가 아니라 batch 가 읽는다.

### 합계 정의

- 각 건은 `ledgerState`로 분류된다. **`confirmedTotalKrw`·월별·곡선은 `CONFIRMED`(정산 확정 + 합계 있음) 건의 `totalRealizedKrw`만 합친다.**
- `MANUAL`(바이낸스 수동 모드라 합계 없음)·`PENDING`(아직 정산 안 됨)은 `counts`로 건수만 센다. 합계에 넣지 않는다.
- 쪽별 값(빗썸 KRW·바이낸스 USDT)은 서로 단위가 달라 **합산하지 않는다.** 특히 MANUAL 건의 빗썸 값은 합계에 들어가지 않는다.
- 확정된 건 뒤에 새 정리 사건이 PENDING 이면 건은 `CONFIRMED`로 남고 확정 시점 합계를 쓴다. 이런 건은 `counts.pending`에도 센다.
- **덮어쓰기 주의:** 건 합계는 건 전체의 마지막 확정 값이다. 재정산되면 이전 값이 바뀌므로 과거에 본 합계·월별 값이 달라질 수 있다.
- 월은 `settled_at`의 **KST(`Asia/Seoul`)** 월이다. 재정산된 건은 최신 `settled_at`의 월로 옮겨 간다. 곡선은 `settled_at ASC, id ASC` 누적이다.
- `returnPercent = confirmedTotalKrw / 시드 × 100`(소수 둘째 자리 반올림). CONFIRMED 건이 없으면 시드가 있을 때 0.00이다.

### 정산 확정 알림

- 정산이 확정되면(`settled`) **정산 기록과 같은 DB 트랜잭션에서** outbox 행을 넣는다. 건·seq 당 행은 하나다. 같은 seq 는 다시 기록되지 않는다.
- 행을 넣다 실패하면 정산 기록도 롤백되고, 다음 회차가 같은 seq 로 다시 한다.
- event key 는 `account-realized-pnl-settled-{건 id}-{seq}`다.
- 기본 경로는 Discord `pnl` 채널·**무음**이고 **메일은 꺼져 있다.** 두 채널이 모두 꺼지도록 override 하면 행을 만들지 않지만 정산은 그대로 기록된다.
- 전달은 기존 outbox 계약대로 **at-least-once**다. 발송 뒤 `markSent` 전에 멈추면 재발송될 수 있고, 중복은 본문 footer `건 #{id} · 정산 {seq}`로 가린다.
- 로그에는 건 id·seq 만 남고 금액은 남지 않는다.

### 증상과 확인

| 증상 | 확인 |
|---|---|
| 로그인은 되는데 `/stats`가 접근 불가 또는 API 404 | 주입된 `ACCOUNT_PNL_OWNER_EMAILS`(또는 폴백인 `TRADE_PREPARATION_OWNER_EMAILS`)와 `SELECT email FROM member`의 저장 표기를 대조한다 |
| 수익률이 비어 있음 | `ACCOUNT_PNL_SEED_KRW`가 주입됐는지 확인한다 |
| api 기동 실패 | `ACCOUNT_PNL_SEED_KRW`가 0 이하이거나 숫자가 아닌지 확인한다 |
| 합계가 건 목록의 숫자 합과 다름 | MANUAL·PENDING 은 합계에서 빠진다. 재정산으로 값이 바뀌었을 수도 있다. 표의 바이낸스 칸은 순손익(실현 − 수수료 + 펀딩)이고 빗썸·바이낸스 쪽 값은 최근 계산값이라 합계(정산 확정 시점 값)와 다를 수 있다 |

## 끄는 법과 데이터 정리

- 끄기: `ACCOUNT_PNL_MONITOR_ENABLED=false`(또는 미설정) 후 batch 재시작. `BATCH_SCHEDULING_ENABLED=false` 면 전체 스케줄러가 꺼진다.
- Discord 만 끄기: `OWNER_ALERT_DISCORD_ENABLED=false` 후 batch 재시작(쌓여 있던 Discord 행은 1회 시도 후 `FAILED`). 이후 Discord 로 가던 알림은 메일을 따로 켜지(`OWNER_ALERT_EMAIL_ENABLED=true` + 종류별 `_EMAIL=true`) 않으면 어느 채널로도 가지 않고, 채널이 하나도 준비되지 않으면 전달·운영 알림·모니터가 시작되지 않는다.
- 모드 전환(`api` ↔ `manual`)은 env 수정 + batch 재시작이다. 수량·진입가가 같으면 에피소드가 유지된다.
- 상태·outbox 테이블:
  - `account_pnl_monitor_state` — 단일 행(`id=1`). 에피소드·마지막 발송·중단 알림 여부 + 계정 알림 leg·급변 기준선·리마인더 보낸 날·수동 펀딩 변경 시각 + 기준 포지션 단계 상태(기준 leg·국면·단계, V25) + 헤지 풀림·보유 기한 상태(에피소드 id·미헤지 회차·발송 표시 2개·마지막 닫힘 관측 시각, V33).
  - `account_pnl_mail` — owner 알림 공용 outbox(메일·Discord, `channel` 컬럼 `EMAIL`/`DISCORD`, Discord 칸 배치 `discord_layout`; 상태 `PENDING`/`PROCESSING`/`SENT`/`FAILED`). 수신 주소·webhook URL 은 저장하지 않는다.
- 기능을 완전히 접으려면 두 테이블의 행을 지운다(테이블 자체는 migration 소유이므로 drop 하지 않는다).
- **`FAILED` 메일은 redrive 하지 않는다.** 시간이 지난 수익 알림은 보낼 가치가 없다. 필요하면 원인만 확인하고 행을 정리한다.
- 일반 알림 outbox 의 redrive 절차는 [durable-notification-delivery.md](durable-notification-delivery.md)이며 이 기능과 별개다.
