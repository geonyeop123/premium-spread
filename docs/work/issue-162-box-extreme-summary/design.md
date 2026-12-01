# 30일 박스 밖 극단 알림과 일일 요약 박스 정보 (#162, 2-C) — 설계

- 상위 설계(정본): `docs/work/kimp-box-alarm/design.md` (브랜치 `docs/kimp-box-range-analysis`) D13·D16·D17. 이 문서는 그 결정을 현행 코드에 붙이는 방법과 이슈가 "착수 시 정한다"고 남긴 것만 정한다.
- 트랙: M (새 알림 종류 1개 + 요약 본문 필드 추가, domain·apps:batch 2모듈. migration·동시성 변경 없음)
- 착수 시 확인(dev 26f3723): #161 박스 신호가 `OwnerMarketSignalJob` 에 `BoxSignalSource`(박스 저장소+설정)로 들어와 있고, 박스 판정은 직전 완성 분봉(`floorMinute(now) − 1분`)만 쓴다. #163 으로 `AccountOpenEpisodeReadPort.findOpenEpisode()`(열린 에피소드 id·opened_at)가 있고 `JdbcAccountPositionHistoryStore` 가 구현한다. 시장 알림 상태는 `owner_market_alert_state` 의 `last_notified_at` 으로 쿨다운을 표현할 수 있다.

## 결정

| ID | 결정 | 근거 |
|---|---|---|
| C1 | 새 종류 `PREMIUM_BOX_EXTREME` = email=false · MARKET · SILENT. `OwnerAlertKind` **행 추가만** 하고 기존 `PREMIUM_NEW_EXTREME` 은 건드리지 않는다. `application.yml` routes 에 `premium-box-extreme` 세 줄 추가 | D13·D12. 1-A 가 끈 종류를 재사용하면 기본값 의미가 섞인다 |
| C2 | **판정 값** = #161 과 같은 직전 완성 분봉 close(`observedAt == floorMinute(now) − 1분` 일 때만). **기준** = 그날(KST) 저장된 박스 행의 `high`·`low`. `close > high` 면 위쪽 극단, `close < low` 면 아래쪽 극단(경계 같음은 극단 아님, compareTo). 최소 폭 조건은 두지 않는다 | D13·D8. 박스 행의 high·low 가 30일 최고·최저다(#159) |
| C3 | **저장 시각 이후 그날 갱신된 값은 반영하지 않는다** — 기준은 그날 박스 행의 high·low 고정. 같은 날 더 높은 close 는 쿨다운(C4)으로 이미 막혀 있어 반영해도 결과가 같고, 다음 날 박스(00:05 저장)는 전날 극단을 입력 구간에 포함하므로 자연히 갱신된다. 테스트로 고정: 10:00 알림 뒤 같은 날 더 높은 close → 0건, 알림의 기준값은 저장된 high | 이슈가 착수 시 결정으로 남긴 항목. 저장 행이 정본이고 다시 계산하지 않는다(#159 B1) |
| C4 | 쿨다운 = `owner-alert.market.box.extreme-cooldown`(env `OWNER_ALERT_BOX_EXTREME_COOLDOWN`, 기본 1d, 0 보다 커야 — 아니면 기동 실패). 방향별 독립 상태 2행: `market.{pairKey}.box-extreme-high`·`.box-extreme-low`(alertKind PREMIUM_BOX_EXTREME). 알리면 `lastNotifiedAt = now`, `now − lastNotifiedAt ≥ cooldown` 이면 다시 알릴 수 있다. 새 migration 없음(V34 미사용) | D13·D17. 상태가 마지막 알림 시각 하나뿐이고 기존 열로 표현된다 |
| C5 | 극단은 **포지션과 무관**하다 — `AccountPnlLatest` 가 없거나 오래돼도 판정한다. 박스 행 없음·박스 읽기 실패·직전 분봉 없음이면 보류(상태 미기록) | D13 "그날 박스가 없으면 판정을 보류". 극단은 시장 정보라 포지션 '모름'(D10)의 대상이 아니다 |
| C6 | 알림 eventKey = `owner-market.{pairKey}.box-extreme-{high,low}.{분봉 observedAt epochSecond}`. 본문: 방향, 직전 완성 분봉 close, 30일 최고(또는 최저) 기준값과 차이, 박스 P30·P80, 1초 현재 김프(표시용, 없으면 생략), 쿨다운 안내 | 기존 박스 알림 eventKey·본문 패턴(#161 B7) |
| C7 | **일일 요약 박스 줄** = 그날(KST) 박스 행의 P30·P80·폭(P80 − P30, %p). 박스 행이 없으면 "박스 없음". 박스 기능이 꺼져 있어도(`owner-alert.market.box.enabled=false`) "박스 없음" | D16, 이슈 수용 기준 |
| C8 | **현재 김프의 박스 내 위치** = 요약 회차의 1초 현재 김프를 박스 저장값의 점 (low, 0)·(P30, 30)·(P50, 50)·(P80, 80)·(high, 100) 사이 선형 보간한 백분위, 정수 HALF_UP, "약 P42" 로 표시. high 초과는 "30일 최고 위", low 미만은 "30일 최저 아래". 현재 김프가 없으면 "위치 확인 불가". 백분위 점은 박스 행의 `entry/mid/exit.percentile` 을 쓴다 | D16 "백분위". 박스 행에는 분포 전체가 아니라 5개 점만 저장되므로 근사임을 "약"으로 밝힌다. 분포를 다시 읽는 것은 저장 행 정본 원칙(#159)과 30초 Job 비용에 맞지 않는다 |
| C9 | **보유 일수**는 요약 실계정 줄이 '보유 중'(`SummaryPnl.Value`)일 때만 표시한다. 값 = `floor((now − openedAt) / 1일)` 일과 진입일(KST `MM/DD`) — 예 "12일 (11/20 진입)". 열린 에피소드가 없거나 읽기 포트가 없으면 "확인 불가". 포지션 없음·실계정 없음이면 줄 자체를 두지 않는다 | D16. 보유 일수 정본은 #163 에피소드 opened_at |
| C10 | 요약 입력 읽기 실패 규칙은 기존과 같다 — 박스·에피소드 읽기가 예외면 그 회차 요약 전체를 보류하고 다음 회차에 다시 시도한다(기존 전일 집계·환율·실계정과 같은 `attempt` 규칙). 박스 읽기는 회차당 한 번만 하고 박스 신호·극단·요약이 같은 결과를 쓴다 | 기존 요약 보류 계약 유지, 읽기 중복 제거 |
| C11 | 배선: `OwnerMarketSignalJob` 에 nullable `openEpisodes: AccountOpenEpisodeReadPort?` 를 더한다(`ObjectProvider.ifAvailable`). 극단 쿨다운은 `BoxSignalSettings.extremeCooldown` 으로 `BoxSignalSource` 를 통해 받는다 — 박스 기능이 꺼지면 극단도 꺼진다 | #161 B13 과 같은 on/off 키 |

## 기각

| 대안 | 기각 사유 |
|---|---|
| 그날 갱신된 최고·최저를 기준에 반영(분봉 재조회) | C3 — 1일 쿨다운 안에서는 결과가 같고, 30초마다 하루치 분봉을 더 읽어야 한다 |
| 쿨다운을 박스 날짜 단위(하루 1회)로 | 상위 설계가 `extreme-cooldown 1d` 를 Duration 설정 키로 정했다. 자정 직후 재알림(예: 23:50·00:06 연속)도 막는다 |
| 박스 내 위치를 P30~P80 사이 비율(0~100%)로 | D16 이 "백분위"라고 명시했다. 진입·정리 구역 해석은 P30·P80 값과 함께 보면 된다 |
| 보유 일수를 달력 날짜 차이로 | 00:05 진입과 23:55 진입이 같은 날 1일로 묶여 60일 기한(#163, 경과 시간 기준)과 어긋난다 |

## 외부 계약

없음. 새 env 키 1개(`OWNER_ALERT_BOX_EXTREME_COOLDOWN`)와 route override 1종(`OWNER_ALERT_PREMIUM_BOX_EXTREME_*`)은 runbook 에 적는다. 요약 본문 변경은 문구 정본 `docs/work/alert-message-template/message-spec.md` 에 반영한다.
