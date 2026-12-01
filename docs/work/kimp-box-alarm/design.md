# 김프 30일 박스 기준 운영자 알람 재구성 — 설계

- 상태: 설계 확정(2026-12-01 사용자 승인). 이슈: parent #156, child #157(1-A) · #158(1-B) · #159(2-A) · #160(2-E) · #161(2-B) · #162(2-C) · #163(2-D)
- 근거 분석: `docs/work/kimp-box-range-analysis/` (research.html F6·F12, `lab_alarm_freq.py` 결과)
- 채택 전략: 수동 BTC 30일 박스 3배 — 매일 KST 00:00 직전 30일 분 단위 김프의 P30·P80, 김프 < P30 진입, ≥ P80 또는 60일 경과 정리, 95% 강제청산 근접 정리
- 수행: 이슈별 `feature-track`. 이 문서가 설계 정본이다 — 구현 세션은 설계 단계를 다시 하지 않는다

## 1. 현행 실측 사실

구현 착수 시 아래가 달라졌으면 해당 결정(D)을 다시 검토한다.

| # | 사실 | 근거 |
|---|---|---|
| S1 | 운영자 알림 종류별 기본 경로(email·Discord 대상·푸시)는 enum 한 곳이 소유한다. email=true 는 PROFIT·MONITORING_OUTAGE·POSITION_CHANGED·LIQUIDATION_PROXIMITY·JOB_CONSECUTIVE_FAILURES·DAILY_SUMMARY 6종 | `domain/.../owneralert/OwnerAlertRouting.kt:21-38` |
| S2 | Discord 를 쓸 수 없으면 명시적 `email=false` override 가 없는 한 모든 알림이 메일로 간다(대체 규칙 D1) | `OwnerAlertRouting.kt:84` |
| S3 | `owner-alert.email.enabled` 기본값 true, 값이 비어 있어도 true 로 읽는다 | `apps/batch/src/main/resources/application.yml:127`, `apps/batch/.../config/OwnerAlertDeliveryConfiguration.kt:80-81` |
| S4 | 쓸 수 있는 채널이 없으면 기동 실패가 아니라 owner 알림 전달·운영 알림을 시작하지 않고 로그만 남긴다 | `OwnerAlertDeliveryConfiguration.kt:90-107` |
| S5 | default route 의 discord 가 null 이어도 env override(`discordTarget`)로 다시 켤 수 있다 | `OwnerAlertRouting.kt:74-78` |
| S6 | 시장 신호 Job 은 30초마다 기본 쌍 하나(BTC·BITHUMB·BINANCE)에 대해 급변·임계값·1h/24h 신고저·일일 요약을 판정한다 | `apps/batch/.../interfaces/scheduling/BatchSchedulingProperties.kt:32`, `apps/batch/.../job/ownermarket/OwnerMarketSignalJob.kt:102-131`, `application.yml:17` |
| S7 | 시장 신호 Job 은 이미 `AccountPnlLatestStore` 를 읽는다. `AccountPnlLatest.position` = 포지션 보유 여부, `calculatedAt` = 관측 시각 | `OwnerMarketSignalJob.kt:47,171`, `domain/.../accountpnl/AccountPnlLatest.kt:11-16` |
| S8 | 임계값 정책은 기준선이 바뀐 첫 회차에 이미 넘어 있어도 알리지 않는다(H2) | `domain/.../ownermarket/PremiumThresholdPolicy.kt:22` |
| S9 | 분 단위 김프 집계 `premium_minute` 에는 close·fx_rate 가 있고 삭제·보존 정리 코드가 없다. 읽기 포트 `read(pair, window, unit)` | `infrastructure/common/.../db/migration/V5__create_premium_aggregation_tables.sql:2`, `domain/.../aggregation/AggregationPorts.kt:48` |
| S10 | 근거 충분성 공용 규칙: 실제 ≥ 기대 × 0.8 | `domain/.../ownermarket/MarketObservation.kt:59` |
| S11 | 시간별 리포트는 관측이 `Computed`(포지션 보유)일 때만 나간다 — 포지션 없음(`NoPosition`)이면 나가지 않는다 | `apps/batch/.../job/accountpnl/AccountPnlMonitorJob.kt:421`, `domain/.../accountpnl/PnlAlertPolicy.kt:14-18` |
| S12 | 강제청산 근접 단계는 50·60·70·80·90 이고 DB CHECK 가 같은 값만 허용한다 | `domain/.../accountpnl/LiquidationProximity.kt:46`, `V27__add_liquidation_proximity_state.sql:8` |
| S13 | 포지션 에피소드 판정이 '열림'(어느 한쪽이라도 보유)과 'hedged'(양쪽 모두)를 따로 계산한다 | `domain/.../accountpnl/PositionEpisodePolicy.kt:16-17` |
| S14 | 에피소드 시작 시각 `account_position_episode.opened_at` 이 있으나 도메인 저장소 포트는 쓰기(`record`)만 있다 | `V24__create_account_position_history.sql:7`, `domain/.../accountpnl/AccountPositionHistoryStore.kt:12-13` |
| S15 | 순수익률 급변은 계좌 알림 판정 안에서 계산된다 | `domain/.../accountpnl/AccountAlertPolicy.kt:26` |
| S16 | 시장 알림 상태 `MarketAlertState.zone` 은 임계값 종류에만 허용된다 | `domain/.../ownermarket/MarketAlertModel.kt:84-86` |
| S17 | 마지막 Flyway 버전은 V28 | `infrastructure/common/src/main/resources/db/migration/` |
| S18 | 계좌 모니터가 회차마다 빗썸 원화 잔고(`/v1/accounts`)와 Binance USDT 증거금·사용 가능 잔고(`/fapi/v3/account`)를 읽는다. Binance 잔고 조회는 포지션 유무와 무관하게 실행된다. 수동 모드(MANUAL_ENV)면 Binance 잔고는 없다 | `infrastructure/batch/.../exchange/bithumb/BithumbPrivateAccountAdapter.kt:79-89`, `.../exchange/binance/BinanceFuturesPrivateAccountAdapter.kt:45,68-69`, `domain/.../accountpnl/AccountPnlBreakdown.kt:60` |
| S19 | 잔고는 지금 수익 알림·시간별 리포트의 '잔여 금액'에만 쓰인다(포지션 보유 중에만 나가는 알림) | `domain/.../accountpnl/AccountPnlAlertContent.kt:254-295` |
| S20 | 최신 read model 은 포지션 없음 회차에도 기록되지만(관측 시각만) 잔고 필드가 없다. 테이블은 V22 에서 생성 | `apps/batch/.../job/accountpnl/AccountPnlMonitorJob.kt:212-213`, `AccountPnlLatest.kt:11-16`, `V22__create_owner_market_alert_state.sql` |

데이터 근거(BTC 1분, 2025~ 연 횟수, `lab_alarm_freq_results.json`): 1h 신고저 1,005 · 24h 170 · 10분 급변 248 · 박스 진입(히스테리시스 0.05만) 806 → P50 재무장 시 포지션 없을 때 33 · 박스 정리(보유 중, P50 재무장) 26 · 진입선 근접(포지션 없음) 60 · 30일 박스 밖 극단 37 · 3배 강제청산 진행률 50% 도달 1.0, 60% 이상 0.

## 2. 결정

| ID | 결정 | 근거 |
|---|---|---|
| D1 | 운영자 이메일은 **기본값만 끈다**: 모든 기본 경로 email=false, `owner-alert.email.enabled` 기본 false(빈 값도 false), Discord 불가 시 메일 대체(S2)는 명시적 `email=true` override 가 있을 때만. 메일 코드·설정 키는 남긴다 | 사용자 결정. S1·S2·S3 |
| D2 | 회원 구독 임계값 메일(`notification.email.*`, `PremiumThresholdDeliveryService`)은 범위 밖 | 사용자 결정 |
| D3 | 끄는 기존 알림(PREMIUM_SWING·PREMIUM_NEW_EXTREME·NET_PERCENT_SWING)은 default route 의 discord 를 null 로 둔다 — 판정 코드는 남고 env 로 다시 켤 수 있다 | S5, D1 과 같은 '기본값만' 원칙 |
| D4 | 푸시 재조정: POSITION_CHANGED HERE→SILENT, PROFIT HERE→SILENT, REFERENCE_STEP SOUND→SILENT, LIQUIDATION_PROXIMITY SOUND→HERE | 박스 전략의 정리 기준은 P80 이지 수익률이 아니다. 강제청산 근접은 3배에서 연 1회 수준 |
| D5 | 시간별 리포트는 변경하지 않는다 — 이미 보유 중에만 나간다 | S11 |
| D6 | 강제청산 근접 단계에 95 를 더한다(3배면 +31.2% = 예약 손절 지점). DB CHECK 를 새 migration 으로 넓힌다 | S12 |
| D7 | 30일 박스 기준선(P30·P50·P80·30일 최고·최저, 표본 수, 입력 구간 [from,to), 계산 시각)은 매일 한 번 `premium_minute` close 로 계산해 DB 에 저장한다(정본). 실행은 KST 00:05(분 집계 cron `0 * * * * *` 와 같은 시각을 피한다). **선행조건**: 입력 구간의 마지막 분(23:59)의 분봉이 존재해야 한다 — 없으면 저장하지 않고 다음 회차(1분 뒤)에 재시도, 01:00 까지 못 채우면 BOX_UNAVAILABLE(OPS·SOUND). 표본 < 기대 × 0.8 이어도 같은 경로. 그날 행이 저장되면 그날은 다시 계산하지 않는다(입력 구간이 행에 남아 사후 대조 가능). 그날 행이 없는 동안 신호 판정은 전날 박스를 쓰지 않고 보류한다 | S9·S10. codex 리뷰 #1(자정 경합) |
| D8 | 박스 신호는 **직전 완성 분봉 close** 로 판정한다(백테스트와 같은 해상도) | 1초 튀는 값 배제. 연 횟수 근거 |
| D9 | 재무장 = 박스 중앙선(P50) 통과. 진입 알림 뒤 close ≥ P50 이 돼야 다시 진입 알림, 정리 알림 뒤 close ≤ P50 이어야 다시 정리 알림 | 히스테리시스만이면 연 806회 → 33회 |
| D10 | 포지션 인지: 진입 신호는 포지션 없음일 때만, 정리 신호는 보유 중일 때만 보낸다(반대 경우는 보내지 않음). `AccountPnlLatest` 가 없거나 `calculatedAt` 이 position-max-age(5분)보다 오래되면 '모름' — 진입·정리·근접 판정과 재무장 상태 갱신을 모두 보류한다(그 회차는 상태를 쓰지 않는다). 계좌 모니터 장애는 기존 MONITORING_OUTAGE 가 알린다 | S7. codex 리뷰 #2 — 모를 때 보내면 반대 행동을 유도하고 재무장 상태를 잘못 전진시킨다 |
| D11 | 그날 박스가 저장된 뒤 첫 판정 회차(00:05 이후)에 이미 진입 구역이면 진입 알림을 보낸다(재무장 상태일 때) — 기존 임계값 H2(S8)와 반대 | 백테스트는 그 시점에 진입한다 |
| D12 | 새 알림 종류와 기본 경로(모두 email=false): BOX_ENTRY(MARKET·HERE), BOX_EXIT(PNL·HERE), BOX_APPROACH(MARKET·SILENT, 포지션 없을 때·P50 재무장), BOX_UNAVAILABLE(OPS·SOUND), PREMIUM_BOX_EXTREME(MARKET·SILENT, 1일 쿨다운), HEDGE_BROKEN(PNL·HERE), BOX_TIMEOUT(PNL·SOUND) | 사용자 승인 목록 |
| D13 | 30일 박스 밖 극단은 기존 PREMIUM_NEW_EXTREME 과 다른 종류로 둔다 | D3 으로 꺼 둔 종류를 재사용하면 기본값 의미가 섞인다 |
| D14 | 헤지 풀림 = 에피소드가 열려 있고 hedged 가 아닌 상태가 연속 2회차(모니터 60초 주기) 이상. 에피소드당 한 번, hedged 로 돌아오거나 닫히면 재무장 | S13 |
| D15 | 60일 기한 = 열린 에피소드의 opened_at 으로부터 60일. 에피소드당 한 번. opened_at 읽기 포트를 추가한다 | S14 |
| D20 | D14·D15 상태(에피소드 id, 연속 미헤지 회차 수, HEDGE_BROKEN 발송 여부, BOX_TIMEOUT 발송 여부)는 DB 에 둔다 — 새 append-only migration. 상태 갱신과 outbox 행 삽입은 기존 계좌 알림 저장과 같은 version 조건부 한 트랜잭션으로 묶는다. 재기동 뒤에도 회차 수·발송 여부가 이어진다 | codex 리뷰 #3. 기존 계좌 알림 상태·outbox 원자 저장 패턴 |
| D16 | 일일 요약(09시)에 오늘의 박스(P30·P80·폭), 현재 박스 내 위치, 보유 일수를 더한다 | 사용자 승인 목록 |
| D18 | 보유 현금: 계좌 모니터가 최신 read model 에 빗썸 원화 잔고·Binance 사용 가능 USDT·빗썸 USDT/KRW 가격·관측 시각을 포지션 유무와 무관하게 기록한다(nullable). 박스 진입 알림 본문에 두 잔고, **이동 방향과 금액**, 이동 뒤 진입 금액을 표시한다(D19). 잔고·가격 중 하나라도 없거나 오래되면 '잔고 확인 불가'로 표시하고 알림은 그대로 보낸다(포지션 상태는 D10 으로 따로 판정). 별도 잔고 부족 알림은 만들지 않는다 | S18·S19·S20. 사용자 요청. 진입 순간에 필요한 정보이고 알림을 늘리지 않는다 |
| D19 | 이동 금액 계산(배율 L = `owner-alert.market.box.leverage`, env `OWNER_ALERT_BOX_LEVERAGE`, 없으면 3, 0 보다 큰 값만 허용 — 아니면 기동 실패). 같은 BTC 수량 q 를 빗썸에서 사고 Binance 에서 같은 수량 Short 한다: 빗썸 필요 원화 = q·K, Binance 필요 증거금 = q·F / L (K = 빗썸 BTC 원화가, F = Binance 가격 — 김프가 K/F 에 들어 있다). 이동은 빗썸 USDT/KRW 가격 U 로 환산한다(옮기는 쪽 환전가 — 테더 프리미엄 포함). r = F / (K·L) 이라 하면 (1) 빗썸 → Binance 원화 x = (KRW·r − USDT) / (1/U + r) 가 0 보다 크면 x 원을 USDT 로 바꿔 보낸다. (2) 아니면 Binance → 빗썸 USDT y = (USDT − KRW·r) / (1 + U·r) 를 보낸다. 이동 뒤 진입 금액 N = 빗썸 원화(이동 반영). 송금 수수료 `transfer-fee-usdt`(기본 0)는 받는 쪽에서 뺀다. 이동액이 0 에 가까우면(N 의 0.5% 미만) '이동 불필요' | 사용자 요청. 김프·테더 프리미엄을 실제 환전 경로 가격으로 반영 |
| D17 | 박스 설정 키 `owner-alert.market.box.*`: enabled, window-days 30, entry-percentile 0.30, mid-percentile 0.50, exit-percentile 0.80, approach-margin 0.10(%p), min-evidence 0.8, compute-at 00:05, compute-deadline 01:00, position-max-age 5m, extreme-cooldown 1d, max-hold-days 60, leverage 3(env OWNER_ALERT_BOX_LEVERAGE), transfer-fee-usdt 0. 쌍은 기본 쌍 하나. 진입 알림의 예약 손절 안내(강제청산선의 95%)도 같은 leverage 로 계산한다 | 다중 쌍(XRP 60일)은 자동 운용 단계에서 별도 |

## 3. 기각한 대안

| 대안 | 기각 사유 |
|---|---|
| 이메일 채널 코드 삭제(추천안이었음) | 사용자가 '기본값만 끄기' 선택. 대가: env 하나(`OWNER_ALERT_EMAIL_ENABLED=true`)로 메일이 다시 켜질 수 있고 메일 코드가 유지보수 대상으로 남는다 |
| 박스 경계 히스테리시스(0.05%p)만으로 재무장 | 연 806회 — 분봉 김프가 P30 근처에서 계속 흔들린다 |
| 기존 임계값 정책에 매일 기준선 주입 | H2(S8) 때문에 00:00 에 이미 넘어 있으면 알리지 않고, zone 이 임계값 종류 전용(S16) |
| 1초 현재값으로 판정 | 백테스트와 해상도가 다르고 순간값 잡음이 섞인다 |
| 끄는 알림의 판정 코드 삭제 | '기본값만' 원칙(D1)과 맞춰 되돌릴 수 있게 둔다 |
| 시간별 리포트를 보유 중에만 켜는 변경 | 이미 그렇게 동작(S11) |

## 4. 외부 계약

없음. Discord webhook 주소·운영 env 는 운영자가 설정한다. 확인 필요 항목: 운영 서버 `premium_minute` 이 30일 이상 끊김 없이 쌓였는지(운영 DB 는 이번 분석에서 접근하지 않음), 운영 env 에 이미 있는 owner-alert route override.

## 5. 테스트 전략

- 라우팅(1-A): 종류 전부에 대해 기본 경로 email=false 를 enum 전수 순회로 단정. Discord 불가 + override 없음 → 메일 없음, override email=true → 메일 있음(판별력: 같은 입력에서 override 만 바꿔 결과가 갈리는지). 꺼진 3종은 default 에서 행 0개, env override 로 행 생성.
- 강제청산(1-B): 95 경계 상향 돌파 알림, 재무장 폭, migration 이 95 를 받고 96 은 거부하는 통합 테스트.
- 박스 기준선(2-A): 백분위 계산을 numpy 기본(linear) 값과 고정 표본으로 대조, 표본 79% 에서 미저장 + BOX_UNAVAILABLE, 80% 에서 저장. 23:59 분봉이 없는 회차는 미저장 → 분봉이 생긴 다음 회차에 저장(자정 경합 재현), 01:00 까지 없으면 BOX_UNAVAILABLE 1건. 저장 뒤 같은 날 재실행은 행을 바꾸지 않음. 저장 행의 입력 구간이 [D−30일 00:00, D 00:00).
- 박스 신호(2-B): 고정 Clock + 분봉 시퀀스로 P30 근처 흔들림이 P50 통과 전엔 재알림하지 않음(음성 단정은 P50 을 넘는 시퀀스에선 알림이 나와 판별력 입증), 포지션 있음/없음 분기, 포지션 '모름'(없음·오래됨)에선 알림 0건이고 상태 version 도 그대로(모름이 풀린 뒤 같은 시퀀스에서 알림이 나와 판별력 입증), 그날 박스 행이 없으면 판정 보류, 00:05 새 박스 + 이미 진입 구역 → 알림. 이동 금액: 빗썸 쪽이 많은 경우(x>0)·Binance 쪽이 많은 경우(y>0)·거의 균형(이동 불필요) 3가지를 손계산 값과 대조, 이동 뒤 '빗썸 원화 = q·K, Binance 증거금 = q·F/L' 항등식 확인, leverage env 미설정 시 3·설정 시 그 값·0 이하 기동 실패.
- 극단·요약(2-C): 30일 최고 갱신 1회 + 1일 쿨다운, 요약 본문에 박스 값.
- 포지션 감시(2-D): 한쪽 레그만 1회차 → 알림 없음, 2회차 → 1건, 재무장. opened_at + 60일 경계 전후. 통합 테스트: 미헤지 1회차 뒤 재기동 → 다음 회차에 1건(회차 수 유지), 발송 직후 재기동 → 중복 0건, version 충돌 시 상태·outbox 둘 다 미기록.
- 보유 현금(2-E·2-B): 포지션 없음 회차에도 잔고가 기록되는지, 수동 모드에서 Binance 잔고 null, 진입 가능 금액이 두 잔고 중 작은 쪽으로 정해지는지(빗썸이 작은 경우·Binance 가 작은 경우 둘 다), 잔고 오래됨 → '확인 불가' 표시.

## 6. 이슈 분해

parent 1건 + child 7건. 각 child 태스크 8개 이하.

| # | 이슈 | 주 변경 위치 | 블로킹 |
|---|---|---|---|
| 1-A | 운영자 이메일 기본값 끄기 + 기존 알림 경로 재조정(D1·D3·D4) | `OwnerAlertRouting.kt`, `OwnerAlertDeliveryConfiguration.kt` readiness, `application.yml`, 라우팅 테스트 | 없음 |
| 1-B | 강제청산 근접 95% 단계(D6) | `LiquidationProximity.kt`, `LiquidationProximityContent.kt`, 새 migration(CHECK) | 없음(1-A 와 병렬) |
| 2-A | 30일 박스 기준선 계산·저장 + BOX_UNAVAILABLE(D7·D17) | domain 박스 모델·백분위·저장 포트, 새 migration·JDBC adapter, 일일 Job·Scheduler·설정 | 1-A(새 종류의 email=false 기본값이 1-A 규칙을 따른다) |
| 2-E | 최신 read model 에 보유 현금·빗썸 USDT 가격 기록(D18 앞부분) | `AccountPnlLatest`·store·adapter, 새 migration(nullable 컬럼), `AccountPnlMonitorJob.kt:212-213` | 없음(2-A 와 병렬) |
| 2-B | 박스 진입·정리·근접 신호(D8~D12, D18·D19 본문 표시·이동 금액 계산) | domain `BoxSignalPolicy`·박스 알림 내용, `OwnerMarketSignalJob` | 2-A, 2-E |
| 2-C | 30일 박스 밖 극단 + 일일 요약 박스 정보(D13·D16) | domain 극단 정책·요약 내용, `OwnerMarketSignalJob` | 2-B(같은 Job 파일 — 순차) |
| 2-D | 헤지 풀림 + 60일 보유 기한(D14·D15·D20) | accountpnl 정책, 에피소드 opened_at 읽기 포트·adapter, 상태 migration·저장(상태+outbox 한 트랜잭션), `AccountPnlMonitorJob` | 1-A. 2-A~2-C 와 병렬. 2-E 와 같은 Job 파일 — 2-E 다음 |

공유 지점과 충돌 규칙:
- `OwnerAlertKind` enum: 1-A 가 기존 행을 고치고, 2-A·2-B·2-C·2-D 는 새 행만 **추가**한다. 기존 행을 고치는 것은 1-A 뿐이다.
- Flyway 번호: 1-B·2-A·2-D·2-E 가 각각 하나씩 쓴다.
- `AccountPnlMonitorJob`: 2-E → 2-D 순차(둘 다 이 Job 을 고친다). 번호는 구현 시점에 dev 의 마지막 번호 + 1 로 정하고, 병렬로 진행돼 겹치면 나중에 머지하는 쪽이 번호를 올린다(append-only 규칙).
- `OwnerMarketSignalJob`: 2-B → 2-C 순차. 2-D 는 이 파일을 건드리지 않는다.

## 7. 미해결 · 후퇴 지점

- 운영 `premium_minute` 30일 연속성: 부족하면 2-A 의 BOX_UNAVAILABLE 이 매일 울린다. 그 경우 근거 기준(0.8)을 낮추지 말고 데이터가 쌓일 때까지 기다린다.
- 다중 쌍(XRP 60일 3배)은 자동 운용 단계의 별도 이슈 — 지금 시세·김프 수집이 기본 쌍 하나다(S6).
- 회원 구독 메일(D2)은 필요해지면 별도 이슈.

## 8. 리뷰 이력

| 차수 | 지적 | 판정 | 반영 |
|---|---|---|---|
| codex 1차 #1 (high) | 자정 00:00 박스 계산이 같은 시각의 분 집계와 경합해 23:59 분봉 없이 저장될 수 있고, 같은 날 멱등이면 복구되지 않는다 | ACCEPT — 분 집계 cron `0 * * * * *`(application.yml) 확인 | D7: 00:05 실행, 23:59 분봉 선행조건·1분 재시도·01:00 마감, 입력 구간 저장, 그날 행 없으면 판정 보류. 테스트 추가 |
| codex 1차 #2 (high) | 포지션 '모름'에서 진입·정리 둘 다 보내면 반대 행동 유도 + 재무장 상태 오염 | ACCEPT | D10: 모름이면 판정·상태 갱신 보류, 장애는 MONITORING_OUTAGE 에 맡김. 테스트 추가 |
| codex 1차 #3 (high) | 헤지 풀림·60일 기한의 회차 수·발송 여부를 재기동 뒤에도 보존할 저장소와 migration 이 이슈 분해에 없다 | ACCEPT — 기존 상태 모델에 해당 필드 없음 확인 | D20 추가, 2-D 에 migration·원자 저장 배정, Flyway 소유에 2-D 추가. 통합 테스트 추가 |
| 사용자 요청(리뷰 중) | 진입 알림에 배율(env, 기본 3) 기준 빗썸↔Binance 이동 방향·금액, 옮기는 쪽 환전가·김프 반영 | 반영 | D18 확장, D19 추가, D17 설정 키, 2-E 에 빗썸 USDT 가격 기록, 2-B 테스트 |
