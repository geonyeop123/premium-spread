# 계좌 최신 상태에 보유 현금·빗썸 USDT 가격 기록 (#160, 2-E)

- 상위: #156 · 확정 설계 `docs/work/kimp-box-alarm/design.md`(브랜치 `docs/kimp-box-range-analysis`) D18 앞부분
- 트랙: L (domain·infrastructure:common·apps:batch 3모듈). 이슈 지시에 따라 브레인스토밍은 생략하고 D18 을 그대로 따른다.

## 착수 시점 재확인 (S18~S20)

| 사실 | 현재 코드 | 일치 |
|---|---|---|
| S18 빗썸 원화 잔고·Binance 잔고를 회차마다 읽고, 수동 모드면 Binance 잔고 없음 | `BithumbPrivateAccountAdapter.kt:52-53,81` (`krwBalance`, `usdtLastPriceKrw`), `BinanceFuturesPrivateAccountAdapter.kt:45` (`readBalance()` 실패 시 null), `AccountPnlBreakdown.kt:60` | 예 |
| S19 잔고는 수익·정시 알림에만 쓰임 | `AccountPnlAlertContent.kt:295-296` | 예 |
| S20 최신 read model 은 포지션 없음 회차에도 관측 시각만 기록 | `AccountPnlMonitorJob.kt:209-224`, `AccountPnlLatest.kt:11-16`, V22 | 예 |

어댑터는 잔고·가격 조회 실패를 이미 스냅샷의 null 로 흡수한다(계좌 조회 자체가 실패한 회차는 `Failed` 라 기록하지 않음 — 기존 동작). 이 작업은 어댑터를 바꾸지 않는다.

## 결정

| # | 결정 | 근거 |
|---|---|---|
| E1 | domain 에 값 객체 `AccountCash(bithumbKrwBalance, binanceAvailableUsdt, bithumbUsdtPriceKrw)` 를 두고, 모두 nullable. `AccountCash.of(korea, foreign)` 가 스냅샷에서 뽑는다: 빗썸 원화 잔고 = `korea.krwBalance`, 가격 = `korea.usdtLastPriceKrw`, Binance = `foreign.positionSource == MANUAL_ENV` 이면 null, 아니면 `foreign.balance?.availableBalanceUsdt` | D18. 수동 모드 규칙은 `AccountAssetBreakdown.of` 와 같다. 세 값을 한 묶음으로 두면 `AccountPnlLatest` 의 기존 불변식(position ↔ net 값)과 섞이지 않는다 |
| E2 | `AccountPnlLatest` 에 `cash: AccountCash` 를 추가한다(기본값 `AccountCash.NONE`, 세 값 모두 null). `computed(pnl)` 는 `pnl.position` 의 두 스냅샷에서 cash 를 만든다. `noPosition(calculatedAt, cash)` 로 바꾼다 | 포지션 유무와 무관하게 기록(D18). 기본값으로 기존 호출부(일일 요약 테스트·fake)가 그대로 컴파일된다 |
| E3 | 관측 시각은 기존 `calculated_at` 을 쓴다. 별도 시각 열을 만들지 않는다. 잔고는 같은 회차 안에서 `calculated_at` 보다 먼저 읽히며 그 차이의 상한은 실행 timeout(`ACCOUNT_PNL_MONITOR_TIMEOUT`, 기본 40s)이다 — E9 가 timeout 을 넘긴 회차의 기록을 막는다. **2-B 인계 계약:** 잔고 '오래됨' 기준은 이 상한(40s)보다 커야 한다 | 두 경로 모두 `calculated_at` = 해당 회차 조회 완료 시각(`completedAt`). 세 값마다 시각을 두면 소비 측 판정만 복잡해진다(codex 스펙 리뷰 ISSUE-2 — MAINTAINED 였으나 E9 로 상한을 강제하는 조건으로 유지 결정) |
| E4 | 잔고는 (E8 조건 안에서) 회차마다 덮어쓴다. 이번 회차에 null 이면 이전 값을 남기지 않고 null 로 쓴다 | 이전 회차 잔고를 현재 시각과 함께 남기면 2-B 가 오래된 잔고를 신선하다고 오판한다 |
| E5 | `AccountPnlMonitorJob` 은 `observe()` 의 성공 경로(NoPosition·Computed)에서 `AccountCash.of(koreaSnapshot, foreignSnapshot)` 를 `Observed.cash` 에 싣고 `recordLatest` 가 쓴다. 기록 시점·실패 흡수(로그에 예외 클래스명만)는 바꾸지 않는다 | `AccountPnlMonitorJob.kt:212-213` 이 기록 지점(D18) |
| E6 | migration `V31__add_account_pnl_latest_cash.sql`: `ALTER TABLE account_pnl_latest ADD COLUMN bithumb_krw_balance DECIMAL(24,8) NULL, ADD COLUMN binance_available_usdt DECIMAL(30,8) NULL, ADD COLUMN bithumb_usdt_price_krw DECIMAL(20,8) NULL`. 기존 행 변환 없음(다음 회차에 채워짐). batch 통합 테스트 fixture `batch-schema.sql` 도 같은 열을 더한다 | 예약 번호 V31. 정밀도는 V26·V28 의 금액(24,4)/(30,8)·환율(20,8) 관례에 소수 8자리를 맞췄다(빗썸 잔고는 소수 원화가 올 수 있음) |
| E7 | JDBC adapter 는 세 열을 upsert·조회한다. 금액은 로그·`toString` 에 넣지 않는다(`AccountCash.toString` = `"AccountCash"`) | 실계정 값 규칙(D18) |
| E8 | upsert 는 조건부다: 새 `calculated_at` 이 기존 행의 `calculated_at` 이상일 때만 모든 열(has_position·net·cash·updated_at·calculated_at)을 갱신하고, 더 이전 회차의 기록은 아무 열도 바꾸지 않는다. 저장소 관례인 `VALUES(col)` 과 `IF(VALUES(calculated_at) >= calculated_at, VALUES(x), x)` 로 한 문장 안에서 원자적으로 하고(행 별칭 `AS new` 는 MySQL 8.0.19+ 전용이라 쓰지 않는다 — codex 코드 리뷰), `calculated_at` 을 마지막에 대입한다(앞 열의 조건이 갱신 전 값을 보도록). 기존 순수익 값에도 같이 적용된다 | codex 스펙 리뷰 ISSUE-1(ACCEPT): 잠금을 잃은 늦은 회차가 저장 뒤 기록하면 더 새 값을 이전 값으로 덮는다. 2-B 가 그 값을 최신 현금으로 읽게 된다 |
| E9 | `recordLatest` 는 현재 스레드가 인터럽트 상태면 기록하지 않는다(`recordHistory` 와 같은 규칙, 플래그는 유지) | E3 의 상한을 쓰기 지점에서 강제한다. 협조적 timeout 에서 I/O 가 인터럽트를 무시하고 늦게 돌아와도 플래그는 남는다 |

## 하지 않는 것

- 시장 알림(2-B)에서의 사용, 잔고 표시·이동 금액 계산
- 어댑터 조회 방식·실패 처리 변경
- Binance 증거금 잔고(margin) 기록 — D18 은 사용 가능 USDT 만 요구한다
- `AccountAssetBreakdown` 의 수동 모드 규칙 리팩터링

## 병렬 작업 영향

- #158(!164, V30)이 domain accountpnl 패키지와 `batch-schema.sql` 을 만진다. MR 전에 dev 로 rebase 한다. `batch-schema.sql` 은 `account_pnl_latest` 블록만 고치므로 겹쳐도 해소가 쉽다.
