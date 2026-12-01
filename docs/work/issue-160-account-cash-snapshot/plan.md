# #160 구현 계획 (결정 수준)

설계: `design.md` E1~E9 · 완료 기준: `dod.md`(FROZEN) AC1~AC8.
태스크는 순서대로 한다(T2·T3 는 T1 의 타입을 쓴다). 각 태스크는 테스트를 먼저 쓰고 기대한 assertion 으로 실패(RED)를 확인한 뒤 구현한다. RED·GREEN 출력은 `dod.md` 증거 로그에 덧붙인다.

## Task 1 — domain `AccountCash` 와 `AccountPnlLatest.cash`

- 파일
  - 신규 `domain/src/main/kotlin/io/premiumspread/domain/accountpnl/AccountCash.kt`
  - 변경 `domain/src/main/kotlin/io/premiumspread/domain/accountpnl/AccountPnlLatest.kt`
  - 신규 테스트 `domain/src/test/kotlin/io/premiumspread/domain/accountpnl/AccountCashTest.kt`
  - 변경 테스트 `AccountPnlLatestTest.kt`
- 공개 시그니처
  - `data class AccountCash(val bithumbKrwBalance: BigDecimal?, val binanceAvailableUsdt: BigDecimal?, val bithumbUsdtPriceKrw: BigDecimal?)`. `toString()` = `"AccountCash"`
  - `AccountCash.NONE`(세 값 null), `AccountCash.of(korea: KoreaSpotAccountSnapshot, foreign: ForeignPerpAccountSnapshot): AccountCash`
    - `bithumbKrwBalance = korea.krwBalance`, `bithumbUsdtPriceKrw = korea.usdtLastPriceKrw`
    - `binanceAvailableUsdt = if (foreign.positionSource == MANUAL_ENV) null else foreign.balance?.availableBalanceUsdt`
  - `AccountPnlLatest` 에 마지막 생성자 인자 `val cash: AccountCash = AccountCash.NONE`. 기존 불변식(position ↔ net)은 그대로. `toString` 은 지금처럼 position·calculatedAt 만
  - `computed(pnl)` → cash = `AccountCash.of(pnl.position.korea, pnl.position.foreign)`
  - `noPosition(calculatedAt: Instant, cash: AccountCash = AccountCash.NONE)`
- 테스트 (`AccountCashTest`)
  - `스냅샷의 세 값을 그대로 옮긴다` — AC1/AC2 의 원천 값
  - `수동 모드면 Binance 잔고만 null 이다` — AC3 (빗썸 두 값은 스냅샷 값)
  - `값 하나가 null 이면 그 값만 null 이다` — AC4, 세 경우 각각(빗썸 잔고·Binance balance null·USDT 가격)
  - `toString 에 금액이 없다` — AC6, `AccountCash` 와 cash 가 채워진 `AccountPnlLatest` 둘 다 숫자 문자열 미포함
- `AccountPnlLatestTest` 에 `computed 는 포지션 스냅샷의 cash 를 싣는다` 추가 — AC2 의 domain 측
- 검증: `./gradlew :domain:test --offline`

## Task 2 — migration·JDBC store·batch fixture

- 파일
  - 신규 `infrastructure/common/src/main/resources/db/migration/V31__add_account_pnl_latest_cash.sql`
  - 변경 `infrastructure/common/.../persistence/jdbc/accountpnl/JdbcAccountPnlLatestStore.kt`
  - 변경 `apps/batch/src/integrationTest/resources/batch-schema.sql` (`account_pnl_latest` 블록에 같은 세 열)
  - 변경 테스트 `JdbcAccountPnlLatestStoreIntegrationTest.kt`
- V31 (설정값이라 그대로 적는다)

```sql
-- 계좌 최신 상태에 보유 현금·빗썸 USDT 가격(#160, kimp-box-alarm D18). 모두 NULL 허용, 기존 행 변환 없음(다음 회차에 채워짐).
ALTER TABLE account_pnl_latest
    ADD COLUMN bithumb_krw_balance    DECIMAL(24,8) NULL,
    ADD COLUMN binance_available_usdt DECIMAL(30,8) NULL,
    ADD COLUMN bithumb_usdt_price_krw DECIMAL(20,8) NULL;
```

- record SQL (E8, 비자명한 SQL 이라 적는다). 대입 순서가 의미를 가진다 — `calculated_at` 이 마지막이어야 앞 열의 조건이 갱신 전 값을 본다.

```sql
INSERT INTO account_pnl_latest (id, has_position, net_percent, net_krw, bithumb_krw_balance, binance_available_usdt,
                                bithumb_usdt_price_krw, calculated_at, updated_at)
VALUES (1, ?, ?, ?, ?, ?, ?, ?, ?) AS new
ON DUPLICATE KEY UPDATE
    has_position           = IF(new.calculated_at >= account_pnl_latest.calculated_at, new.has_position, account_pnl_latest.has_position),
    net_percent            = IF(new.calculated_at >= account_pnl_latest.calculated_at, new.net_percent, account_pnl_latest.net_percent),
    net_krw                = IF(... , new.net_krw, ...),
    bithumb_krw_balance    = IF(... , new.bithumb_krw_balance, ...),
    binance_available_usdt = IF(... , new.binance_available_usdt, ...),
    bithumb_usdt_price_krw = IF(... , new.bithumb_usdt_price_krw, ...),
    updated_at             = IF(... , new.updated_at, ...),
    calculated_at          = IF(... , new.calculated_at, account_pnl_latest.calculated_at)
```

  `has_position`·`net_*` 가 같은 조건으로 함께 움직이므로 `ck_account_pnl_latest_values` 는 깨지지 않는다.
- `find()` 는 세 열을 읽어 `AccountCash` 로 싣는다(null 보존).
- 테스트 (`JdbcAccountPnlLatestStoreIntegrationTest`, 기존 h 테스트 유지)
  - `cash 세 값을 기록하면 같은 값을 읽는다` — AC5 (compareTo, 소수 8자리 값 포함)
  - `이어서 null 이 섞인 cash 를 기록하면 null 을 읽는다` — AC5 (이전 값이 남지 않음)
  - `더 이른 calculated_at 기록은 행을 바꾸지 않는다` — AC7 (position·net·cash·calculated_at·updated_at 모두 동일)
  - `같은 calculated_at 기록은 모든 열을 갱신한다` — AC7
- 검증: `./gradlew :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest --tests '*JdbcAccountPnlLatestStoreIntegrationTest' --offline`

## Task 3 — `AccountPnlMonitorJob` 기록 지점

- 파일
  - 변경 `apps/batch/src/main/kotlin/io/premiumspread/application/job/accountpnl/AccountPnlMonitorJob.kt`
  - 변경 테스트 `apps/batch/src/test/kotlin/io/premiumspread/application/job/accountpnl/AccountPnlMonitorLatestRecordTest.kt` (필요하면 `AccountPnlMonitorJobTest` fake 에 `positionSource` 설정 필드 추가)
- 결정
  - `Observed` 에 `cash: AccountCash? = null` 추가. `observe()` 의 두 성공 분기에서 `AccountCash.of(koreaSnapshot, foreignSnapshot)` 를 싣는다
  - `recordLatest`: NoPosition → `AccountPnlLatest.noPosition(observedAt, observed.cash ?: AccountCash.NONE)`. Computed 는 `computed(pnl)` 그대로(T1 이 cash 를 채움)
  - `recordLatest` 첫머리에서 `Thread.currentThread().isInterrupted` 면 기록 없이 반환, 플래그 유지(E9)
  - 로그에 금액을 싣지 않는다
- 테스트 (`AccountPnlMonitorLatestRecordTest`)
  - `NoPosition 회차는 잔고와 USDT 가격을 함께 기록한다` — AC1
  - `Computed 회차도 잔고와 USDT 가격을 기록하고 순수익 값은 그대로다` — AC2
  - `수동 모드 회차는 Binance 잔고를 null 로 기록한다` — AC3 (job 경로)
  - `저장 뒤 인터럽트 상태면 기록하지 않는다` — AC8 (FakeStore.save 안에서 인터럽트를 거는 훅)
  - 기존 `NoPosition 회차는 ... noPosition 을 한 번 기록한다` 는 기대값을 cash 포함으로 고친다
- 검증: `./gradlew :apps:batch:test --tests io.premiumspread.application.job.accountpnl.AccountPnlMonitorLatestRecordTest --offline`

## 마무리 검증 (회귀 방어선 R1~R5)

```bash
./gradlew test architectureTest :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon
```
