# #185 박스권 시간당 알람 — design

이슈: https://github.com/geonyeop123/premium-spread/issues/185 · 트랙 M (새 알림 종류 1개, `domain`·`apps:batch`, migration 없음)

## 목표

매 정시 Discord MARKET 채널(SILENT)에 김프 박스 상황 한 장을 보낸다. 담는 것은 ① 현재 김프와 박스 안 위치,
② 기준선 5개까지 거리, ③ 직전 1시간 김프 시가·고가·저가·종가, ④ 실계정 순수익률과 보유 기간이다.

## 결정

| # | 결정 | 근거 |
|---|---|---|
| D1 | 새 종류 `OwnerAlertKind.BOX_HOURLY`, 기본 경로 `email=false, discord=MARKET/SILENT`. 설정 key `box-hourly`는 enum 이름에서 자동으로 나오고, env override는 `application.yml` `owner-alert.routes.box-hourly.*`(`OWNER_ALERT_BOX_HOURLY_{EMAIL,DISCORD,PUSH}`)로 다른 종류와 같은 형태로 둔다 | 라우팅 표의 유일한 코드 위치가 이 enum이다(`OwnerAlertRouting.kt`). 이름은 11자라 `alert_kind VARCHAR(32)`에 들어간다 |
| D2 | `OwnerMarketSignalJob`의 회차(30초)에서 판정한다. 새 Job·스케줄러는 만들지 않는다 | 박스를 회차당 한 번만 읽는 규칙(#162 C10)과 상태 + outbox를 한 트랜잭션에 쓰는 `store.enqueue`를 그대로 쓴다 |
| D3 | 상태: 신호 key `market.{pairKey}.box-hourly` 한 행, 기존 `lastNotifiedAt`만 쓴다. **due** = `lastNotifiedAt == null` 또는 `floorHour(lastNotifiedAt, zone) < floorHour(now, zone)` | 새 컬럼 없이 "이번 시간에 이미 보냈는가"를 알 수 있다 → migration 없음. 여러 시간을 건너뛰고 깨어나도 지금 시간 1건만 나간다 |
| D4 | eventKey `owner-market.{pairKey}.box-hourly.{floorHour(now) epochSecond}` | 상태 version 경합으로 두 회차가 모두 enqueue에 이르러도 outbox가 같은 key를 무시한다(정시 보고 `account-pnl-hourly-*`와 같은 이중 장치). 길이는 약 55자로 `event_key VARCHAR(128)` 안이다 |
| D5 | **준비 조건(ready)**: 직전 시간의 마지막 분봉(`floorHour − 1분`)이 관측 분봉에 있거나, `now ≥ floorHour + 5분`(grace, 상수)이면 보낸다. due인데 준비가 안 됐으면 상태를 쓰지 않고 다음 회차에 다시 본다 | 분 집계는 매분 0초 cron이 쓰므로 정시 직후 첫 회차에는 59분 봉이 아직 없을 수 있다. 기다리지 않으면 매번 "59분까지"가 빠진 값이 나간다. 수집이 끊겼을 때 영원히 기다리지 않게 grace 상한을 둔다 |
| D6 | **직전 1시간 OHLC는 이미 읽은 분봉으로 계산한다**: `[floorHour − 1h, floorHour)`의 분봉에서 시가 = 첫 봉 open, 고가 = max high, 저가 = min low, 종가 = 마지막 봉 close. 봉 수가 기존 근거 규칙(`ceil(60 × 0.8)` = 48개) 미만이면 "직전 1시간 집계 부족"으로 표시한다 | Job이 읽는 시간봉 창은 `[floorHour − 24h, floorHour − 1h)`라 방금 끝난 시간이 없다. 시간 집계는 `HH:00:05`에 써져서 이것도 정시 직후에는 없다. 분봉 창 `[floorHour − 1h, floorMinute)`에는 이미 그 시간이 들어 있으니 추가 조회가 필요 없다 |
| D7 | 박스는 회차가 읽은 **오늘(KST) 박스**를 그대로 쓴다. 없으면 "박스 없음". 다른 날짜나 다른 pair 박스로 보정하지 않는다 | 다른 박스 신호·일일 요약과 같은 규칙이고, MarketPair 보존 규칙도 지킨다 |
| D8 | 기준선 거리 = `현재 김프 − 기준선` (부호 있는 %p). P30·P50·P80·30일 최고·30일 최저 5개를 각각 보인다. 현재 김프를 모르면(1초 현재값이 없거나 10초 넘게 오래됨) 위치와 거리 모두 "확인 불가"로 표시한다 | 음수면 기준선 아래, 양수면 위로 읽힌다. 위치 문구는 일일 요약의 `positionText`(`약 P40`/`30일 최고 위`/`30일 최저 아래`)를 재사용한다 |
| D9 | 실계정 값: `DailySummaryPolicy.summaryPnl`(최대 나이 `summaryPnlMaxAge` 10분)과 일일 요약의 `holdingText`를 재사용한다. 보유 중일 때만 보유 기간을 보인다 | 일일 요약과 같은 의미·표기를 쓴다. 금액은 이미 PNL 채널 정시 보고와 일일 요약으로 나가는 값이다 |
| D10 | 결측과 실패: 박스 없음·현재 김프 모름·분봉 부족·손익 없음은 표시만 하고 보낸다. **박스·손익·열린 에피소드 읽기 예외**가 나면 그 회차는 보류한다(상태를 안 씀). 박스 기능이 꺼져 있으면(`boxSignal == null`) 이 판정 자체를 하지 않는다 | 일일 요약의 보류 규칙(#162 C10)과 같다. 이슈 스코프에서 정한 대로, 박스 기능이 꺼지면 박스 알림은 하나도 나가지 않는다 |
| D11 | 메시지: 제목 `📦 박스 정시 보고 HH:00`(HH = floorHour, zone 기준). footer `매시 정각 발송 · 대상 HH−1:00 ~ HH:00 KST`. Embed 행 = 현재 김프·위치 / 기준선 5개 거리 / 직전 1시간 시·고·저·종 / 실계정 순수익률·보유 기간. 메일 문서도 같은 블록으로 만든다(기본 꺼짐, override로만 쓴다). 표기는 `AlertFormat`과 `OwnerMarketAlertContent`의 박스 헬퍼를 쓴다 | 다른 시장 알림과 author·color 규칙을 맞춘다. 박스 헬퍼가 `OwnerMarketAlertContent` 안에 private으로 있어서 본문도 그 파일에 둔다 |
| D12 | 일일 요약과는 독립이다. 요약 시각에는 두 건이 함께 나간다 | 사용자가 결정했다(매 정시 항상) |

## 컴포넌트

- `domain/ownermarket`
  - `MarketKeys.boxHourly(pairKey)`
  - `MarketNotice.BoxHourly(pair, at, hour: Instant /* floorHour */, box, currentRate, lastHour: HourBar?, pnl: SummaryPnl, openedAt)` — `kind = BOX_HOURLY`
  - `BoxHourlyPolicy` — `due(state, now, zone)`, `ready(minutes, now, zone)`, `lastHour(minutes, now, zone): HourBar?`, `decide(state, input, settings, now, zone): MarketDecision`. 순수 함수다.
  - `OwnerMarketAlertContent` — eventKey 분기와 `hourly(...)` 본문
- `domain/owneralert` — `OwnerAlertKind.BOX_HOURLY`
- `apps:batch` — `OwnerMarketSignalJob`(key 로드 목록, 판정 호출, pnl/episode 읽기), `application.yml` 라우팅 env
- 문서: `docs/runbooks/owner-market-alert.md`(알림 표·라우팅·노출 범위·한계), `docs/runbooks/account-pnl-alert.md` override 종류 목록, `.ai/PROJECT_STATUS.md`

## 한계 (문서화만 한다)

- 00시 회차: 오늘 박스는 00:05 이후에 계산되므로 00시 보고는 대개 "박스 없음"이다.
- MARKET 채널에 하루 24건이 쌓인다. 실계정 금액이 매시간 MARKET 채널에 나가므로, 채널을 공유한다면 `OWNER_ALERT_BOX_HOURLY_DISCORD=none`으로 끄거나 채널을 분리한다.
- 직전 1시간 봉은 수집이 끊기면 grace(5분) 뒤에 부족한 값으로 나간다.
