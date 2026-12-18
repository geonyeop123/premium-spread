# owner 시장 알림 Runbook

owner 가 김프 시장 변화를 메일·Discord 로 받는 기능이다(#90). 김프 급변, 기준선 돌파, 신고가·신저가, 일일 요약 4종과 박스 신호·박스 밖 극단을 30초마다 판정한다.
batch 가 이미 수집·집계하는 김프 데이터만 쓰고 거래소 API 를 새로 호출하지 않는다. 채널·outbox 는 실계정 순손익 알림·운영 알림과 같은 것을 쓴다
([account-pnl-alert.md](account-pnl-alert.md), [owner-ops-alert.md](owner-ops-alert.md)). PnL 모니터를 켜지 않아도 동작한다.
단위 `%p` 는 김프 퍼센트 포인트다. 대상은 `batch.market` 의 기본 pair 하나(`btc-bithumb-binance`)다.

## 무엇을 알리나

| 알림 | 판정 기준 (기본값) | 경계 | 알림 종류 |
|---|---|---|---|
| 김프 급변 | 최근 10분 분봉 종가의 저점 대비 현재 김프가 **+0.5%p 이상**(급등), 고점 대비 **−0.5%p 이하**(급락) | 정확히 0.5%p 는 알림. 방향마다 독립이며 같은 방향은 30분 쿨다운(30분 정확히 경과하면 다시 알림) | `PREMIUM_SWING` |
| 기준선 돌파 | owner 가 정한 상단 이상으로 진입 / 하단 이하로 진입. 히스테리시스 0.1%p | 현재값 == 상단은 돌파. 상단 아래로 히스테리시스만큼(`상단 − 0.1`) 내려와야 벗어난 것으로 보고, 그 뒤 다시 넘으면 알림. 복귀는 알리지 않음 | `PREMIUM_THRESHOLD_CROSSED` |
| 신고가·신저가 | 현재 김프가 직전 1시간(24시간) 고점을 0.1%p 이상 넘음(저점은 반대) | 정확히 0.1%p 는 알림. 둘 다 해당하면 24시간 하나만. 쿨다운 1시간 창 30분, 24시간 창 2시간 | `PREMIUM_NEW_EXTREME` |
| 일일 요약 | 09:00(KST) 이후 첫 회차에 하루 1회. 전일 김프 시가·고가·저가·종가·평균, 오늘 박스(P30·P80·폭·현재 위치), 환율, 실계정 순수익률·보유 기간 | 날짜 키로 하루 1통. 재시작해도 같은 날 다시 보내지 않음 | `DAILY_SUMMARY` |

- 급변은 분봉 **종가**를 쓴다(1초 튀는 값 하나로 알림이 나지 않게). 신고가·신저가는 분·시 **고가·저가**를 쓴다(튀는 값은 기준을 높여 알림을 줄이는 쪽).
- 기준선은 `OWNER_ALERT_MARKET_UPPER_THRESHOLD`·`_LOWER_THRESHOLD` 중 **하나 이상** 설정해야 동작한다(기본 꺼짐). 둘 다 비면 기준선만 쉬고 나머지 3종은 그대로 동작한다.
- **기준선을 설정한 직후 이미 넘어 있으면 알리지 않는다.** 그 회차는 현재 구역만 기록(기준 재설정)하고, 이후 구역이 바뀔 때부터 알린다. 기준선 값을 바꿔도 같다.
- 알림은 하나의 판정마다 켜진 채널 수만큼 outbox 행(`account_pnl_mail`)이 되고, 발송은 독립 전달 Job(60초)이 한다. 판정 지연은 신호 Job 주기 30초 + 전달 주기 60초가 더해진다.

## 근거가 부족하면 쉰다

가짜 알림을 막으려고 근거가 부족한 판정은 **알리지도, 상태를 바꾸지도 않는다**(다음 회차에 다시 본다). 재시작 직후에도 영속 집계를 읽으므로 가짜 알림이 나지 않는다.

| 원천 | 쉬는 조건 | 영향 |
|---|---|---|
| 현재 김프 | 없음, pair 다름, 나이 10초 초과, 읽기 예외 | 급변·기준선·신고가 모두 쉼 |
| 분 집계 | 읽기 예외, pair 불일치 | 급변·1시간·24시간 쉼 |
| 시간 집계 | 읽기 예외, pair 불일치 | 24시간만 쉼(1시간은 판정) |
| 창별 bucket 수 | 기대 수의 **80% 미만**(급변 10분 → 8개, 1시간 → 48개, 24시간 시간 집계 23개 → 19개) | 그 창만 쉼 |
| 요약 입력(일 집계·환율·실계정·오늘 박스·열린 포지션 에피소드) | 읽기 **예외** | 그 회차 요약 보류, 다음 회차 재시도 |
| 시간당 보고 입력(박스·실계정·열린 에피소드) | 읽기 **예외** | 그 회차 보고 보류, 다음 회차 재시도([박스 시간당 보고](#박스-시간당-보고)) |

- 요약 입력의 값이 **없음**(전일 집계 없음·환율 없음·실계정 없음)은 쉬는 조건이 아니다. 해당 줄을 "없음"으로 표시하고 보낸다. 오늘 박스가 없거나 박스 기능이 꺼져 있으면 "박스 없음", 열린 에피소드가 없으면 보유 기간 "확인 불가"다.
- 80% 는 상수라 env 로 바꿀 수 없다. 수집이 몇 분 끊긴 정도는 판정을 계속하고, 24시간 중 약 4시간 40분을 넘게 비면 쉰다.

## 한계

- **분 집계 지연:** 분 집계는 다음 분 0초 cron 이 쓴다. 분이 바뀐 직후 수 초 동안 직전 분 bucket 이 없을 수 있어, 기준이 **최대 약 2분** 덜 최신일 수 있다. 진행 중인 분은 현재값이 대표한다.
- 신고가 쿨다운 동안 더 큰 신고가가 나와도 같은 창·방향은 쿨다운이 끝나야 다시 알린다.
- 24시간 근거가 부족하면(시간 집계 공백) 1시간 신고가로만 나갈 수 있다. 문장은 사실이지만 24시간 신고가이기도 했을 수 있다.
- 요약은 첫 배포·장기 정지 뒤 기동했을 때 **그날 것만** 즉시 1회 보낸다(지난 날짜는 소급하지 않는다).
- 이 기능은 batch 한 인스턴스를 전제한다. 시장 Job 이 3회·5분 연속 실패하면 운영 알림 `JOB_CONSECUTIVE_FAILURES`(신호 `job-failures.owner_market_signal`)로 알려진다([owner-ops-alert.md](owner-ops-alert.md)). 시장 알림 경로 자신으로는 알리지 않는다.

## 일일 요약

09:00(`OWNER_ALERT_MARKET_SUMMARY_HOUR`, zone `Asia/Seoul`) 이후 첫 회차에 전일(00:00~24:00)을 요약한다. 시각 하한이 01시인 이유는 일 집계 cron(00:00:10) 전에 "전일 집계 없음"으로 확정 발송되지 않게 하기 위해서다.

| 줄 | 값 없을 때 |
|---|---|
| 김프 시가·고가·저가·종가·평균 | `김프: 전일 집계 없음` |
| 환율 전일 마감 | `환율(USD/KRW) 전일 마감: 없음` |
| 환율 현재 | `환율(USD/KRW) 현재: 없음` |
| 실계정 순수익률 %와 순손익 원 | 포지션 없음이면 `포지션 없음`, PnL 모니터 꺼짐·기록 없음·최근 10분(`OWNER_ALERT_MARKET_SUMMARY_PNL_MAX_AGE`) 안에 계산 없음이면 `없음` |

- 실계정 값은 PnL 모니터가 매 회차 `account_pnl_latest`(단일 행)에 남긴 순수익률(%)과 순손익(원) **두 값만** 쓴다. 거래소 API 를 추가로 부르지 않는다. 수량·평균가·청산가·수수료·포지션 방향은 담지 않는다.
- **노출 범위:** 실계정 금액은 일일 요약에만, market 채널(또는 fallback 채널)과(메일을 켠 경우) 메일에 나간다. 이미 PNL 채널 정시 보고에 나가는 값이다. **market 채널을 다른 사람과 공유한다면 금액이 노출되므로** 채널을 분리하거나 `OWNER_ALERT_DAILY_SUMMARY_DISCORD=none` 으로 요약의 Discord 를 끈다. 같은 값이 [박스 시간당 보고](#박스-시간당-보고)에도 **매시간** 나가므로 그쪽은 `OWNER_ALERT_BOX_HOURLY_DISCORD=none` 으로 끈다.
- 본문에는 webhook URL, 수신 주소, API key, 예외 메시지, 거래소 원천 가격을 담지 않는다. 로그에도 금액을 남기지 않는다.

## 라우팅

| 알림 | Discord 대상 | 알림 방식 | 메일 |
|---|---|---|---|
| 김프 급변(`PREMIUM_SWING`) | 없음(기본 꺼짐) | — | **아니오** |
| 기준선 돌파(`PREMIUM_THRESHOLD_CROSSED`) | market | 소리 | **아니오** |
| 신고가·신저가(`PREMIUM_NEW_EXTREME`) | 없음(기본 꺼짐) | — | **아니오** |
| 일일 요약(`DAILY_SUMMARY`) | market | 무음 | **아니오** |
| 박스 시간당 보고(`BOX_HOURLY`, [절](#박스-시간당-보고)) | market | 무음 | **아니오** |

- **기본 구성에서는 Discord 설정이 필수**다(#157). 4종 모두 기본 메일이 없고 `OWNER_ALERT_EMAIL_ENABLED` 도 기본 꺼짐이라, Discord 가 없으면 채널이 준비되지 않아 시장 알림은 시작되지 않는다.
  예전의 "Discord 가 꺼져 있으면 4종 모두 메일" 폴백은 없다.
- **기본으로 끈 종류(`PREMIUM_SWING`·`PREMIUM_NEW_EXTREME`)**: 급변·신고가·신저가는 기본 Discord 가 꺼져 있다(계좌 순수익률 급변 `NET_PERCENT_SWING` 도 같다). 판정과 상태 저장(쿨다운)은 그대로 돌고 outbox 행만 0개다.
  다시 켜려면 `OWNER_ALERT_PREMIUM_SWING_DISCORD=market`, `OWNER_ALERT_PREMIUM_NEW_EXTREME_DISCORD=market` 처럼 대상을 준다. **`_PUSH` 를 주지 않으면 SOUND** 다(신고가를 무음으로 받으려면 `OWNER_ALERT_PREMIUM_NEW_EXTREME_PUSH=silent` 를 함께 준다).
- **메일만 쓰는 구성(예외)**: `OWNER_ALERT_EMAIL_ENABLED=true` + `NOTIFICATION_EMAIL_ENABLED=true` + `ACCOUNT_PNL_ALERT_RECIPIENT` + 받을 종류마다 `OWNER_ALERT_{KIND}_EMAIL=true` 가 모두 있어야 한다.
  종류별 `_EMAIL=true` 가 없으면 readiness 는 통과해도 메일 행은 0개다. 메일로 받으면 알림이 많아질 수 있다. 종류별 메일 상한은 다음과 같다.

  | 알림 | 메일 상한 |
  |---|---|
  | 급변 | 방향별 30분마다 |
  | 1시간 신고가·신저가 | 방향별 30분마다 |
  | 24시간 신고가·신저가 | 방향별 2시간마다 |
  | 기준선 돌파 | 쿨다운 없음. 히스테리시스 폭을 넘게 출렁이면 그때마다 반복 |
  | 일일 요약 | 하루 1통 |

  메일을 켜더라도 급변·신고가·기준선 메일은 Discord 로 받고 일일 요약만 메일로 받는 식으로 줄이는 것을 권장한다.
- 일일 요약만 메일로 받기 예(Discord 는 그대로, 메일 채널은 위 조건을 모두 갖춘 경우):

  ```text
  OWNER_ALERT_DAILY_SUMMARY_EMAIL=true
  ```

  Discord 도 꺼져 있고 메일도 켜지 않은 급변은 어느 채널로도 가지 않아 행이 만들어지지 않는다(기동 INFO `owner-alert routes:` 에 `premium-swing=off`).
- **market webhook(`OWNER_ALERT_DISCORD_WEBHOOK_MARKET`)을 설정하지 않으면** 기존 fallback 으로 `PNL → MARKET → OPS` 순서의 첫 설정 대상으로 간다. 예: `https://discord.example.test/api/webhooks/market-example`.
- override env 는 `OWNER_ALERT_{KIND}_EMAIL`·`_DISCORD`·`_PUSH` 12개(`{KIND}` = `PREMIUM_SWING`, `PREMIUM_THRESHOLD_CROSSED`, `PREMIUM_NEW_EXTREME`, `DAILY_SUMMARY`)다.
  값과 의미는 [account-pnl-alert.md](account-pnl-alert.md#종류별-override-env)와 같다. 두 채널이 모두 꺼지도록 override 한 알림은 행을 만들지 않는다.

## 환경변수

| env | property | 기본 | 의미 |
|---|---|---|---|
| `OWNER_ALERT_MARKET_ENABLED` | `owner-alert.market.enabled` | `true` | 시장 알림 Job on/off. 빈 값 = true, 그 밖은 trim 후 `equalsIgnoreCase("true")` |
| `OWNER_ALERT_MARKET_SWING_WINDOW` | `owner-alert.market.swing-window` | `10m` | 급변 비교 창. 1m~60m, 정확히 분 단위 |
| `OWNER_ALERT_MARKET_SWING_THRESHOLD` | `owner-alert.market.swing-threshold` | `0.5` | 급변 폭(%p, 이상). 양수 |
| `OWNER_ALERT_MARKET_SWING_COOLDOWN` | `owner-alert.market.swing-cooldown` | `30m` | 같은 방향 급변 재알림 간격(이상) |
| `OWNER_ALERT_MARKET_UPPER_THRESHOLD` | `owner-alert.market.upper-threshold` | 빈 값(꺼짐) | 상단 기준선(%). **소수 넷째 자리까지**(`3.1234` 가능, `3.12345` 는 기동 실패), 절댓값 100만 미만 |
| `OWNER_ALERT_MARKET_LOWER_THRESHOLD` | `owner-alert.market.lower-threshold` | 빈 값(꺼짐) | 하단 기준선(%). 같은 제한. 상단·하단 모두 있으면 `상단 − 하단 > 히스테리시스 × 2` |
| `OWNER_ALERT_MARKET_THRESHOLD_HYSTERESIS` | `owner-alert.market.threshold-hysteresis` | `0.1` | 기준선 히스테리시스(%p). 0 이상, 소수 넷째 자리까지 |
| `OWNER_ALERT_MARKET_EXTREME_MIN_DELTA` | `owner-alert.market.extreme-min-delta` | `0.1` | 신고가·신저가 최소 폭(%p, 이상). 양수 |
| `OWNER_ALERT_MARKET_EXTREME_HOUR_COOLDOWN` | `owner-alert.market.extreme-hour-cooldown` | `30m` | 1시간 창 재알림 간격 |
| `OWNER_ALERT_MARKET_EXTREME_DAY_COOLDOWN` | `owner-alert.market.extreme-day-cooldown` | `2h` | 24시간 창 재알림 간격 |
| `OWNER_ALERT_MARKET_SUMMARY_HOUR` | `owner-alert.market.summary-hour` | `9` | 일일 요약 시각(KST 시). **1~23** (0 은 기동 실패) |
| `OWNER_ALERT_MARKET_SUMMARY_PNL_MAX_AGE` | `owner-alert.market.summary-pnl-max-age` | `10m` | 요약에 쓰는 실계정 값의 최대 나이(정확히 같으면 유효) |
| `OWNER_MARKET_SIGNAL_FIXED_RATE` | `batch.scheduling.owner-market-signal.fixed-rate` | `30s` | 시장 신호 Job 주기 |
| `OWNER_MARKET_SIGNAL_STARTUP_DELAY` | `batch.scheduling.owner-market-signal.startup-delay` | `10s` | 기동 후 첫 회차까지 지연(첫 premium 계산 뒤에 돌게) |
| `OWNER_MARKET_SIGNAL_LOCK_KEY`·`_LEASE`·`_TIMEOUT` | `batch.jobs.owner-market-signal.*` | `lock:owner-market:signal` · `20s` · `10s` | 시장 신호 Job lock (lease > timeout) |
| `OWNER_ALERT_{KIND}_EMAIL`·`_DISCORD`·`_PUSH` | `owner-alert.routes.{key}.*` | 빈 값 | `{KIND}` ∈ `PREMIUM_SWING`, `PREMIUM_THRESHOLD_CROSSED`, `PREMIUM_NEW_EXTREME`, `DAILY_SUMMARY` (12개) |

채널 env(`OWNER_ALERT_EMAIL_ENABLED`·`OWNER_ALERT_DISCORD_ENABLED`·`OWNER_ALERT_DISCORD_WEBHOOK_*`·`ACCOUNT_PNL_ALERT_RECIPIENT`·SMTP)는
[account-pnl-alert.md](account-pnl-alert.md)와 같다. `owner-alert.market.*` 잘못된 값(`0s`, 음수, 정밀도 초과, 요약 시각 0 등)은 기동 실패다. 실제 webhook URL·수신 주소는 이 문서에 쓰지 않는다.
기준선 설정 예(가짜 값): `OWNER_ALERT_MARKET_UPPER_THRESHOLD=3.5`, `OWNER_ALERT_MARKET_LOWER_THRESHOLD=1.2`.

**기준선 히스테리시스 주의:** `OWNER_ALERT_MARKET_THRESHOLD_HYSTERESIS` 를 0 이나 아주 작게 두면 김프가 기준선 근처에서 흔들릴 때 진입·이탈이 반복돼
**소리 알림이 회차(30초)마다 날 수 있다.** 기본 0.1%p 이상을 권장하고, 변동이 큰 구간에서는 더 크게 둔다.

## 기동 판정과 로그

시장 신호 Job·Scheduler 는 **batch scheduling 켜짐 ∧ 채널 준비(ready) ∧ `OWNER_ALERT_MARKET_ENABLED` 가 꺼지지 않음**일 때 뜬다. 채널 준비 규칙은 [owner-ops-alert.md](owner-ops-alert.md#기동-판정과-로그)와 같고 PnL 모니터와는 무관하다.

- **채널이 준비되지 않으면 시장 알림도 같은 조건으로 시작되지 않는다.** 이때 로그는 기존 `owner-alert channel not ready; owner alert delivery and ops alerts not started: …`(WARN) 또는
  `owner-alert email channel has no owner recipient; owner alert delivery and ops alerts not started: …`(INFO, `OWNER_ALERT_EMAIL_ENABLED=true` ∧ SMTP 켜짐 ∧ 수신 주소 없음일 때만) 한 줄이며 시장 알림을 따로 언급하지 않는다. 채널이 아무것도 켜지지 않은 로컬 기본은 로그가 없다.
- ready 인데 `OWNER_ALERT_MARKET_ENABLED=false`: INFO `owner-alert market alerts disabled by OWNER_ALERT_MARKET_ENABLED`.
- 종류별 최종 경로는 기동 INFO `owner-alert routes:` 한 줄에 나온다. 시장 알림 4종 기본값은 `premium-swing=off, premium-threshold-crossed=discord(MARKET,SOUND), premium-new-extreme=off, daily-summary=discord(MARKET,SILENT)` 이다(Discord 가 꺼져 있고 메일도 켜지 않으면 4종 모두 `off`. 메일을 켠 종류는 `email+discord(...)` 처럼 `+` 로 잇는다).
- 기준선 env 가 모두 비어 있어도 기동은 정상이다(기준선만 쉼). 로그에는 env 이름과 boolean 만 찍히고 값은 찍히지 않는다.

## 알림 메시지 예

문구 정본은 [message-spec](../work/alert-message-template/message-spec.md) 이다. 고정 시각 기준 가짜 값이고 모든 시각은 KST 다.
메일 subject 는 `[시장] ` + 핵심이고 본문 마지막 줄은 `기준 시각 …` 이다. Discord 는 author `시장 · BTC 빗썸/바이낸스`, 이모지 + 핵심 제목
(급등 `📈`, 급락 `📉`, 상단 `🔺`, 하단 `🔻`, 신고가 `⬆️`, 신저가 `⬇️`, 요약 `🗓️`), 칸·footer·timestamp 로 간다. 알림에 runbook 경로는 싣지 않는다.

급변 (메일 subject `[시장] 김프 급등 +0.60%p → +2.60% (BTC)`. Discord 칸은 `현재 김프`·`10분 저점`·`변화`):

```text
BTC 김프가 10분 사이 0.60%p 올랐습니다. (빗썸/바이낸스)

현재 김프  +2.60% (08:59 관측)
10분 저점  +2.00%
변화       +0.60%p

기준: 10분 안에서 ±0.5%p 이상. 같은 방향은 30분 동안 다시 알리지 않습니다.

기준 시각 2026-10-29 09:00 KST
```

일일 요약 (실계정 값은 가짜. 메일 subject `[시장] 김프 일일 요약 10/28 (BTC)`):

```text
2026-10-28 BTC 김프 요약입니다. (빗썸/바이낸스, 00:00 ~ 24:00 KST)

■ 김프
시가 +2.10% · 고가 +2.80% · 저가 +1.90%
종가 +2.50% · 평균 +2.35%

■ 오늘 박스
P30        +1.00%
P80        +2.00%
폭         1.00%p
현재 위치  약 P40 (+1.25%)

■ 환율 (USD/KRW)
전일 마감  1,385.20원
현재       1,390.50원

■ 실계정
순수익률   +1.23% (+123,457원)
보유 기간  11일 (10/17 진입)

기준 시각 2026-10-29 09:00 KST
```

- **오늘 박스**는 그날(KST) 저장된 박스 행의 P30·P80, 폭(P80 − P30)이다. **현재 위치**는 요약 회차의 현재 김프를 박스 행의 다섯 점(30일 최저 0·P30·P50·P80·30일 최고 100) 사이에 선형 보간한 근사 백분위다(분포 전체는 저장하지 않는다). 박스 밖이면 "30일 최고 위"·"30일 최저 아래", 현재 김프가 없으면 "위치 확인 불가"다.
- **보유 기간**은 실계정이 보유 중일 때만 나온다. 열린 포지션 에피소드(`account_position_episode.opened_at`)부터 지난 시간을 일 단위로 내림한다(60일 보유 기한 알림과 같은 기준). 열린 에피소드가 없으면 "확인 불가"다.

## 상태 확인과 정리

신호 상태 한 행이 신호 하나다(급변 방향 2·기준선 1·신고가 4·요약 1, 대상 pair 마다 `market.<pk>.…` key). 현재 상태를 본다.

```sql
SELECT signal_key, alert_kind, last_notified_at, premium_zone, summary_date FROM owner_market_alert_state;
```

`batch.market` 을 바꿔 더 이상 관측하지 않는 pair 의 행은 남는다. 다른 알림 상태에는 영향이 없다. 해당 pair 키(`<pk>`, 예 `btc-bithumb-binance`)를 확인하고 아래로 정리한다.

```sql
DELETE FROM owner_market_alert_state WHERE signal_key LIKE 'market.<pk>.%';
```

기준선 구역·쿨다운이 사라지므로 같은 pair 를 다시 쓰면 기준선은 재설정(알림 없음)부터 시작한다. 요약의 `summary_date` 도 지워지므로 오늘 요약 시각 이후라면 그날 요약이 한 번 더 나갈 수 있다.

## 30일 김프 박스 기준선

전일까지 30일 분봉으로 김프의 진입·중간·청산 분위수(기본 30%·50%·80%)와 고가·저가를 계산해 하루 1행으로 저장한다(#159). 알림을 직접 보내는 판정이 아니라
이후 판정이 읽는 기준값이다. 대상은 `batch.market` 의 기본 pair 하나다.

### 실행 시각

- Job `PremiumBoxBaselineJob` 은 cron `30 * * * * *`(매분 30초, `PREMIUM_BOX_CRON`)로 호출된다. 분 집계 cron(0초)이 쓴 뒤에 읽기 위해 30초로 둔다.
- 매일 `OWNER_ALERT_BOX_COMPUTE_AT`(기본 `00:05`, KST `Asia/Seoul` 고정 — `AGGREGATION_ZONE` 과 무관) 이전 회차는 건너뛴다. 박스 날짜·입력 구간·마감도 같은 KST 기준이다. 이후 그날 행이 저장될 때까지 매분 다시 시도한다.
- `OWNER_ALERT_BOX_COMPUTE_DEADLINE`(기본 `01:00`)은 마감이다. 마감 전까지 못 하면 `BOX_UNAVAILABLE` 을 낸다. 마감 뒤에도 **그날 끝까지 매분 재시도**하며, 성공하면 그때 저장한다.
- 그날 행이 이미 있으면 계산하지 않는다(이 회차는 Job 성공으로 기록돼 연속 실패 기록을 지운다). 저장은 `saveIfAbsent` 이고 **저장된 행은 갱신하지 않는다**(재계산·덮어쓰기 없음). 날짜·pair 가 유일 키다.

### 계산 선행조건

1. 직전 날짜 **23:59 분봉이 있어야 한다.** 없으면 30일 조회를 하지 않고 대기한다(자정 직후 대기는 정상이라 Job 실패가 아닌 건너뜀이다).
2. 창(기본 30일)의 분봉 표본 수가 기대 수의 **80% 이상**(`OWNER_ALERT_BOX_MIN_EVIDENCE`, 기본 `0.8`)이어야 한다. 근거는 시장 알림의 창별 bucket 기준과 같다(위 [근거가 부족하면 쉰다](#근거가-부족하면-쉰다)).

### BOX_UNAVAILABLE 대응

마감까지 저장하지 못하면 운영 알림 `BOX_UNAVAILABLE`(OPS 채널·소리, 메일 없음 `email=false`)이 나간다. **날짜·pair 당 채널별 1건**이며 마감 뒤 회차가 다시 넣어도 `(event_key, channel)` 유일로 늘어나지 않는다.
- 메일: Discord 채널을 쓸 수 없어도 메일로 대체되지 않는다. 메일 대체는 `OWNER_ALERT_BOX_UNAVAILABLE_EMAIL=true` override 가 있을 때만이다(owner 알림 공통 규칙, [account-pnl-alert.md](account-pnl-alert.md#종류별-override-env)).

알림 본문의 `사유` 줄로 두 경우를 구분한다.

| 사유 | 의미 | 조치 |
|---|---|---|
| `23:59 분봉 없음` | 직전 날짜 마지막 분 집계가 없다 | 분 집계 cron·시세 수집 상태를 확인한다. 집계가 복구되면 마감 뒤에도 매분 재시도하므로 저장된다 |
| `표본 N / 기대 M (xx.xx%)` | 30일 분봉 수가 기대 수의 80% 미만이다 | 수집 공백 구간을 확인한다. 수집이 복구돼도 과거 공백은 채워지지 않아 며칠 이어질 수 있다 |

- **근거 기준(80%, 창 길이)을 낮추지 않는다.** 표본이 모자란 기준선은 가짜 박스이므로 `OWNER_ALERT_BOX_MIN_EVIDENCE` 를 낮춰 알림을 없애지 말고 수집 공백을 해결한다.
- 23:59 분봉이 있는데 표본이 부족한 상태가 이어지면 **매분 30일 분봉 조회가 반복된다.** 조회가 Job 실행 제한(`PREMIUM_BOX_BASELINE_TIMEOUT`, 40s)을 넘기면 Job 이 실패하고
  연속 실패 알림 `JOB_CONSECUTIVE_FAILURES`(신호 `job-failures.premium_box_baseline`)가 울릴 수 있다([owner-ops-alert.md](owner-ops-alert.md)). 이 경우 표본 부족의 원인부터 해결한다.
- OPS 채널을 끄려면 `OWNER_ALERT_BOX_UNAVAILABLE_EMAIL`·`_DISCORD`·`_PUSH`(빈 값 = 기본)로 경로를 덮어쓴다. 값 의미는 [account-pnl-alert.md](account-pnl-alert.md#종류별-override-env)와 같다.

### 설정

| env | property | 기본 | 의미 |
|---|---|---|---|
| `OWNER_ALERT_BOX_ENABLED` | `owner-alert.market.box.enabled` | `true` | 박스 기준선 on/off |
| `OWNER_ALERT_BOX_WINDOW_DAYS` | `owner-alert.market.box.window-days` | `30` | 조회 창 일수 |
| `OWNER_ALERT_BOX_ENTRY_PERCENTILE` | `owner-alert.market.box.entry-percentile` | `0.30` | 진입 분위수 |
| `OWNER_ALERT_BOX_MID_PERCENTILE` | `owner-alert.market.box.mid-percentile` | `0.50` | 중간 분위수 |
| `OWNER_ALERT_BOX_EXIT_PERCENTILE` | `owner-alert.market.box.exit-percentile` | `0.80` | 청산 분위수. `0 < 진입 < 중간 < 청산 < 1` |
| `OWNER_ALERT_BOX_MIN_EVIDENCE` | `owner-alert.market.box.min-evidence` | `0.8` | 필요 표본 비율 |
| `OWNER_ALERT_BOX_COMPUTE_AT` | `owner-alert.market.box.compute-at` | `00:05` | 계산 시작 시각(KST 고정) |
| `OWNER_ALERT_BOX_COMPUTE_DEADLINE` | `owner-alert.market.box.compute-deadline` | `01:00` | 마감. 넘기면 BOX_UNAVAILABLE |
| `PREMIUM_BOX_CRON` | `batch.scheduling.premium-box.cron` | `30 * * * * *` | Job 호출 cron |
| `PREMIUM_BOX_BASELINE_LOCK_KEY`·`_LEASE`·`_TIMEOUT` | `batch.jobs.premium-box-baseline.*` | `lock:owner-market:box-baseline` · `50s` · `40s` | Job lock (lease > timeout) |
| `OWNER_ALERT_BOX_UNAVAILABLE_EMAIL`·`_DISCORD`·`_PUSH` | `owner-alert.routes.box-unavailable.*` | 빈 값 | 기본은 OPS·소리·메일 없음 |

잘못된 값(분위수 순서 위반 등)은 기동 실패다. 매일 BOX_UNAVAILABLE 만 내는 설정을 막기 위해서다.

### 저장 테이블과 조회

테이블은 `premium_box_baseline`(V32)이고 날짜·pair(`korea_exchange`·`foreign_exchange`·`symbol`·`box_date`)당 1행이다. `sample_count`/`expected_count` 가 근거 표본 수다.

거래소 값은 enum 이름(`BITHUMB`·`BINANCE`)으로 저장된다. 기본 pair 가 다르면 값을 바꾼다.

```sql
SELECT box_date, entry_value, mid_value, exit_value, high, low, sample_count, expected_count, computed_at
FROM premium_box_baseline
WHERE korea_exchange = 'BITHUMB' AND foreign_exchange = 'BINANCE' AND symbol = 'BTC'
ORDER BY box_date DESC LIMIT 7;
```

## 박스 진입·정리·근접 신호

위 박스 기준선(P30·P50·P80)과 직전 완성 분봉 close 로 진입·정리·근접을 판정해 알린다(#161). `OwnerMarketSignalJob` 이 30초마다 다른 시장 신호와 같은 회차에서 판정한다. 대상은 기본 pair 하나다. `OWNER_ALERT_BOX_ENABLED=false` 면 박스 판정이 없다.

### 판정 규칙

c = **직전 완성 분봉**(`observedAt = 회차 분 − 1분`)의 close 다. 1초 현재값은 판정에 쓰지 않는다.

| 신호 | 종류 | 발사 구역 | 포지션 조건 | 재무장 |
|---|---|---|---|---|
| 진입 | `BOX_ENTRY` | `c < P30` | 포지션 없음 | `c ≥ P50` |
| 근접 | `BOX_APPROACH` | `P30 ≤ c < P30 + approach-margin` | 포지션 없음 | `c ≥ P50` |
| 정리 | `BOX_EXIT` | `c ≥ P80` | 보유 중 | `c ≤ P50` |

- **무장/해제**: 신호마다 무장 상태에서만 알린다. 알리면 해제(`last_notified_at = 알린 시각`)하고 재무장 조건을 만나면 무장(`last_notified_at = NULL`)으로 돌린다. 상태 행이 없으면 무장이다 — 그날 박스가 저장된 직후 첫 회차에 이미 진입 구역이면 알린다.
- 재무장은 그 신호 자신의 발사 구역 밖일 때만 한다(좁은 박스에서 재무장·발사가 번갈아 일어나는 것을 막는다).
- 진입 알림이 나간 회차에 근접이 무장이면 근접도 함께 해제한다(진입 뒤 근접 알림은 무의미).
- 같은 분봉의 중복 enqueue 는 eventKey `owner-market.{pairKey}.box-{entry,exit,approach}.{분봉 epochSecond}` 와 `(event_key, channel)` 유일로 막힌다.

### 보류 조건 (판정도 상태 변경도 없다)

| 입력 | 보류 조건 |
|---|---|
| 직전 완성 분봉 | 없음·읽기 실패·그보다 오래됨(분 집계가 아직 안 돈 회차는 30초 뒤 회차가 판정) |
| 박스 | 그날(KST) 행이 없음·읽기 실패. 전날 박스로 대체하지 않는다 |
| 포지션(`account_pnl_latest`) | 행 없음·읽기 실패·`now − calculatedAt > position-max-age`. 5분 0초는 알려짐, 5분 1초는 모름 |

보류 회차는 재무장도 하지 않는다(상태 행 version 불변). 다른 시장 신호(급변·기준선·신고가·요약)는 영향이 없다.

### 진입 알림의 이동 금액

진입 알림에는 빗썸 원화·Binance 사용 가능 USDT 잔고와, 두 쪽을 맞추는 송금 방향·금액·이동 뒤 진입 금액이 나온다. 숫자는 **참고용 근사**다.

- 현재 김프 스냅샷의 한국가 K·해외가 F, 빗썸 USDT/KRW U, 레버리지 L 로 계산한다. 방향은 수수료 전 불균형으로 정하고 금액은 받는 쪽에서 송금 수수료(`transfer-fee-usdt`)를 뺀 균형식으로 푼다.
- 이동액이 진입 금액의 0.5% 미만이거나 받는 금액이 0 이하이면 "이동 불필요"다.
- K·F·U 가 없거나 0 이하, 잔고가 없거나 음수, 현재값이 10초보다 오래되면 "잔고 확인 불가"로 알림은 나간다.
- **예약 손절**은 Binance 현재가 F × (1 + 0.95 / L) 이다(진입가 대비 `+95/L %`). 유지증거금을 무시한 근사라 "약"으로 표시한다. 실제 95% 경계는 기존 청산 근접 알림(거래소 청산가 기준)이 알린다.
- 정리 알림에는 최신 순수익률·순손익이 함께 나온다. 근접 알림은 박스 값과 close 만 나온다.

### 설정

| env | property | 기본 | 의미 |
|---|---|---|---|
| `OWNER_ALERT_BOX_LEVERAGE` | `owner-alert.market.box.leverage` | `3` | 레버리지 L. 0 이하는 기동 실패 |
| `OWNER_ALERT_BOX_APPROACH_MARGIN` | `owner-alert.market.box.approach-margin` | `0.10` | 진입선 위 근접 폭(김프 %p). 0 이하는 기동 실패 |
| `OWNER_ALERT_BOX_POSITION_MAX_AGE` | `owner-alert.market.box.position-max-age` | `5m` | 포지션 관측 최대 나이. 0 이하는 기동 실패 |
| `OWNER_ALERT_BOX_TRANSFER_FEE_USDT` | `owner-alert.market.box.transfer-fee-usdt` | `0` | 송금 수수료(USDT). 음수는 기동 실패 |
| `OWNER_ALERT_BOX_ENTRY_EMAIL`·`_DISCORD`·`_PUSH` | `owner-alert.routes.box-entry.*` | 빈 값 | 기본 market·알림 소리 `@here`·메일 없음 |
| `OWNER_ALERT_BOX_EXIT_EMAIL`·`_DISCORD`·`_PUSH` | `owner-alert.routes.box-exit.*` | 빈 값 | 기본 pnl·`@here`·메일 없음 |
| `OWNER_ALERT_BOX_APPROACH_EMAIL`·`_DISCORD`·`_PUSH` | `owner-alert.routes.box-approach.*` | 빈 값 | 기본 market·무음·메일 없음 |

route override 값 의미는 [account-pnl-alert.md](account-pnl-alert.md#종류별-override-env)와 같다.

### 상태 행 조회

상태는 기존 `owner_market_alert_state` 에 신호당 1행(`market.{pairKey}.box-entry`·`.box-exit`·`.box-approach`)이다. `last_notified_at IS NULL` 이면 무장, 값이 있으면 해제다. `zone`·`summary_date` 는 쓰지 않는다.

```sql
SELECT signal_key, alert_kind, last_notified_at, version
FROM owner_market_alert_state
WHERE signal_key LIKE 'market.%.box-%';
```

수동으로 지우면 무장 상태로 돌아가 조건이 맞는 다음 회차에 다시 알린다.

## 30일 박스 밖 극단

직전 완성 분봉 close 가 **그날(KST) 박스 행의 30일 최고(`high`)를 넘거나 30일 최저(`low`) 아래로** 내려가면 무음으로 알린다(#162, `PREMIUM_BOX_EXTREME`). 1시간·24시간 신고가·신저가(`PREMIUM_NEW_EXTREME`, 기본 꺼짐)와는 다른 종류다.

- 경계와 같은 close 는 극단이 아니다. 최소 폭 조건은 없다.
- 기준은 **그날 저장값 고정**이다. 저장 뒤 그날 새로 쓴 최고·최저는 반영하지 않는다 — 같은 날은 쿨다운으로 어차피 다시 알리지 않고, 다음 날 박스(00:05 저장)가 전날 극단을 포함한다.
- 방향(최고·최저)마다 독립 쿨다운 `OWNER_ALERT_BOX_EXTREME_COOLDOWN`(기본 `1d`). 마지막 알림 뒤 쿨다운이 정확히 지나면 다시 알릴 수 있다. 상태는 `owner_market_alert_state` 의 `market.{pairKey}.box-extreme-high`·`.box-extreme-low` 행 `last_notified_at` 이다.
- **포지션과 무관**하다(계좌 모니터 관측이 없거나 오래돼도 판정). 그날 박스 행이 없거나 읽기 실패, 직전 완성 분봉이 없으면 판정을 보류하고 상태를 쓰지 않는다. `OWNER_ALERT_BOX_ENABLED=false` 면 판정하지 않는다.
- eventKey `owner-market.{pairKey}.box-extreme-{high,low}.{분봉 epochSecond}`.

| env | property | 기본 | 의미 |
|---|---|---|---|
| `OWNER_ALERT_BOX_EXTREME_COOLDOWN` | `owner-alert.market.box.extreme-cooldown` | `1d` | 같은 방향 재알림 간격. 0 이하는 기동 실패 |
| `OWNER_ALERT_PREMIUM_BOX_EXTREME_EMAIL`·`_DISCORD`·`_PUSH` | `owner-alert.routes.premium-box-extreme.*` | 빈 값 | 기본 market·무음·메일 없음 |

## 박스 시간당 보고

박스 기능이 켜져 있으면(`OWNER_ALERT_BOX_ENABLED`) 정시마다 박스 안 위치를 1회 보고한다(#185, `BOX_HOURLY`). 시장 신호 Job(30초) 회차가 판정하며 기본 경로는 Discord market·무음·메일 없음이다.

- **발송 시점:** 직전 마지막 분봉(59분)과 10초 이내의 현재 김프가 **모두** 있을 때 보낸다. 하나라도 없으면 그 회차는 보내지 않고 30초 주기로 재시도한다. 보류 INFO `Box hourly deferred: current premium unavailable, reason={}` 는 **59분 분봉은 준비됐는데 현재 김프가 없거나 10초보다 오래됐을 때만** 남긴다(분봉이 없어서 보류하면 로그가 없다). 정시 + 5분 grace 가 지나면 없는 항목은 `확인 불가`(현재 김프)·`직전 1시간 집계 부족`(분봉)으로 표시해 1건 발송한다(WARN `Box hourly sent without current premium, reason={}`). 직전 1시간 분봉이 60개 중 48개 미만일 때만 `직전 1시간 집계 부족`이 되고, 59분 분봉 하나만 빠진 것으로는 그렇게 되지 않는다. `reason` 은 `unavailable`(키 없음·pair 불일치·Redis 읽기 실패를 모두 포함) 또는 `stale(ageMs=<n>)`(10초보다 오래됨, n 은 나이 ms)이다. 읽기 예외는 별도로 `Owner market observation failed: source=current` 로도 남는다.
- **시간당 1건:** 상태 `owner_market_alert_state` 의 `market.{pairKey}.box-hourly` `last_notified_at` 의 정시 bucket 과 eventKey `owner-market.{pairKey}.box-hourly.{정시 epochSecond}` 로 막는다. 여러 시간을 건너뛰고 깨어나도 지금 시간 1건만 보낸다.
- **본문:** 제목 `📦 박스 정시 보고 HH:00`, footer `매시 정각 발송 · 대상 HH-1:00 ~ HH:00 KST`. 현재 김프·박스 내 위치, P30·P50·P80·30일 최고·30일 최저까지 거리(현재 − 기준선 %p), 직전 1시간 시가·고가·저가·종가, 실계정 순수익률·순손익과 보유 기간이 나온다.
- **결측은 표시하고 보낸다:** 박스 없음, 직전 1시간 분봉 60개 중 48개 미만(`직전 1시간 집계 부족`), 실계정 값이 10분 넘게 오래됨(`없음`), 포지션 없음(`포지션 없음`). 현재 김프는 예외로, 바로 보내지 않고 정시 + 5분까지 기다린 뒤 `확인 불가`로 보인다.
- **보류:** 박스·실계정·열린 에피소드 읽기 **예외**면 그 회차는 보내지 않고 상태도 바꾸지 않으며 다음 회차에 다시 시도한다.
- **노출 범위:** 실계정 순수익률·순손익이 **매시간** market 채널(또는 fallback 채널)에 나간다. market 채널을 다른 사람과 공유하면 채널을 분리하거나 `OWNER_ALERT_BOX_HOURLY_DISCORD=none` 으로 끈다.

한계:

- 00시 보고는 오늘 박스가 00:05 이후 계산되므로 대개 `박스 없음` 이다.
- market 채널에 하루 24건이 쌓인다.
- 현재 김프가 없으면 정시 보고가 최대 5분 늦을 수 있다.
- 분 집계 읽기 실패는 5분 유예 뒤 `직전 1시간 집계 부족`으로, 현재 김프 읽기 실패는 5분 유예 뒤에야 `확인 불가`로 보인다. 그래서 본문만으로는 수집 공백과 DB 읽기 실패를 구분할 수 없다(batch 로그 `Owner market observation failed: source=minutes|current` 를 확인한다).

| env | property | 기본 | 의미 |
|---|---|---|---|
| `OWNER_ALERT_BOX_HOURLY_EMAIL`·`_DISCORD`·`_PUSH` | `owner-alert.routes.box-hourly.*` | 빈 값 | 기본 market·무음·메일 없음 |

route override 값 의미는 [account-pnl-alert.md](account-pnl-alert.md#종류별-override-env)와 같다. migration·API 변경은 없다.

## 인프라 정지 구간 김프 백필

인프라가 멈춰 분봉이 비면 `PremiumBackfillJob`(#195, cron `40 * * * * *`)이 기동 직후와 `scan-interval` 마다 lookback 안의 공백 분을 빗썸·바이낸스·Twelve Data 과거 시세로 채운다. `premium_minute` 에는 없는 분만 넣고(`INSERT IGNORE`) Redis 분봉 캐시에도 쓴다. 채운 분은 표본 수 `count=4` 로 구분한다. migration·Redis 계약·API 변경은 없다.

백필이 정리되기 전에는 일일 요약·`BOX_HOURLY` 판정과 `BOX_UNAVAILABLE` 알림을 미룬다(`PremiumBackfillGate`). `gate-max-wait` 가 지나면 degraded 로 열어 그 시점의 데이터로 판정한다. 원천이 끊기면 그 회차는 실패로 남고 다음 스캔에서 다시 시도한다.

| env | property | 기본 | 의미 |
|---|---|---|---|
| `PREMIUM_BACKFILL_ENABLED` | `premium-backfill.enabled` | `true` | `false` 면 Job·Scheduler 가 없고 게이트는 처음부터 열려 있다 |
| `PREMIUM_BACKFILL_CRON` | `batch.scheduling.premium-backfill.cron` | `40 * * * * *` | Job 호출 cron |
| `PREMIUM_BACKFILL_LOOKBACK` | `premium-backfill.lookback` | `7d` | 공백을 찾는 범위(최소 1d) |
| `PREMIUM_BACKFILL_SCAN_INTERVAL` | `premium-backfill.scan-interval` | `10m` | 스캔 주기 |
| `PREMIUM_BACKFILL_GATE_MAX_WAIT` | `premium-backfill.gate-max-wait` | `30m` | 알림 게이트 최대 대기 |
| `PREMIUM_BACKFILL_ROLLUP_SETTLE` | `premium-backfill.rollup-settle` | `2m` | 백필 뒤 집계가 따라잡기를 기다리는 시간 |
| `PREMIUM_BACKFILL_FLAT_FILL_MAX_MINUTES` | `premium-backfill.flat-fill-max-minutes` | `5` | 원천 값이 없는 분을 직전 값으로 메우는 최대 분 수 |
| `PREMIUM_BACKFILL_MAX_BATCHES_PER_SCAN` | `premium-backfill.max-batches-per-scan` | `3` | 스캔당 최대 배치 수 |
| `PREMIUM_BACKFILL_BITHUMB_BASE_URL`·`_BINANCE_BASE_URL` | `premium-backfill.source.*` | 각 거래소 공개 API | 원천 주소 |
| `PREMIUM_BACKFILL_LOCK_KEY`·`_LEASE`·`_TIMEOUT` | `batch.jobs.premium-backfill.*` | 빈 값(Job 기본) | Job lock |

## 배포

- **V32(`premium_box_baseline` 신규 테이블)는 additive 다.** 순수 `CREATE TABLE` 이라 롤백 SQL 은 없다. V22 와 같이 **API 를 먼저 배포한다.**
- **V22(`owner_market_alert_state`·`account_pnl_latest` 신규 테이블 둘)는 additive 다.** 순수 `CREATE TABLE` 이라 구 binary 와 호환되고 **롤백 SQL 은 없다.** 스키마는 되돌리지 않는다.
- **API 를 먼저 배포한다.** Flyway 는 API 만 실행한다. 신 batch 가 V22 적용 전에 뜨면 첫 회차 상태 조회와 PnL 최신값 저장이 테이블 없음으로 실패한다.
- 신 → 구 batch 로 되돌리면 시장 알림만 멈춘다. 상태 행은 마지막 값으로 남고 다시 올리면 이어서 판정한다.
- Redis key·TTL·payload, 공개 endpoint 는 바뀌지 않는다. 새 lock key `lock:owner-market:signal` 은 기존 `lock:*` 경로의 Job 설정 값이다([redis-contract.md](redis-contract.md) 무변경).

## Discord 수신 체크리스트 (owner-market-alerts AC17)

자기 Discord 서버에 market 채널 webhook 을 만들어 로컬 batch 를 띄운 뒤 확인하고, 결과를 **PR 코멘트**로 기록한다. (c)(d) 는 관찰 기회가 없으면 "미관찰"로 기록한다.

- [ ] (a) 기동 INFO `owner-alert routes:` 에 시장 알림 4종이 기본 경로로 보인다(`premium-swing=off, premium-threshold-crossed=discord(MARKET,SOUND), premium-new-extreme=off, daily-summary=discord(MARKET,SILENT)`).
- [ ] (b) 다음 09:00 KST 이후 market 채널에 **무음** 일일 요약이 1통 온다(메일은 `OWNER_ALERT_DAILY_SUMMARY_EMAIL=true` 등 메일 조건을 갖춘 경우만 1통).
- [ ] (c) `OWNER_ALERT_MARKET_UPPER_THRESHOLD` 를 현재 김프 바로 위로 두고 기다리면 돌파 시 **소리** 알림이 온다. 설정 직후 이미 넘어 있으면 알리지 않는 것이 정상이다.
- [ ] (d) 급변·신고가는 기본이 꺼져 있다. `OWNER_ALERT_PREMIUM_SWING_DISCORD=market` 등으로 켠 뒤 관찰되면 기록한다(`_PUSH` 를 주지 않으면 둘 다 **소리**). 관찰 기회가 없으면 "미관찰"로 기록한다.
