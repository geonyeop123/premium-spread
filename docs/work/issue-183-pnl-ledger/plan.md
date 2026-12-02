# 확정 손익 장부 (#183) — 구현 계획

설계: `design.md`(D1~D9), 계약: `dod.md`(FROZEN, AC1~AC14). 이 문서는 결정만 적는다 — 코드는 구현자가 관용적으로 쓴다.
공통 규칙: 금액·수량·환율은 로그·예외 메시지·`toString` 에 넣지 않는다. 테스트는 고정 `Clock`·명시 zone. TDD — 각 AC 테스트를 먼저
쓰고 기대한 assertion 으로 실패하는 RED 를 확인한 뒤 구현한다. RED/GREEN 출력 요약을 태스크 보고에 넣는다.

## Task 1. Domain — 장부 모델·정책·owner 정책 (AC3·AC4·AC5)

파일(`domain/src/main/kotlin/io/premiumspread/domain/accountpnl/`):
- `AccountPnlLedger.kt`
  - `enum class LedgerState { CONFIRMED, MANUAL, PENDING, NONE }`
  - `data class LedgerEpisode(id: Long, status: String /*OPEN|CLOSED*/, openedAt: Instant, closedAt: Instant?, koreaSettlement: SettlementStatus?, foreignSettlement: SettlementStatus?, settlementFailure: SettlementFailure?, settledSeq: Int?, settledAt: Instant?, koreaRealizedKrw: BigDecimal?, foreignRealizedPnlUsdt: BigDecimal?, foreignCommissionUsdt: BigDecimal?, foreignFundingUsdt: BigDecimal?, fxRate: BigDecimal?, fxObservedAt: Instant?, totalRealizedKrw: BigDecimal?)`
    - `val ledgerState: LedgerState` (design D4 표), `val hasPendingEvent: Boolean` (D4 pending 조건). `toString` 은 id·상태만.
  - `data class LedgerCursor(openedAt: Instant, id: Long)`
  - `data class LedgerPage(episodes: List<LedgerEpisode>, next: LedgerCursor?)`
  - `interface AccountPnlLedgerReadPort { fun page(from: Instant?, to: Instant?, cursor: LedgerCursor?, size: Int): LedgerPage; fun summaryInputs(): List<LedgerEpisode> }`
  - `@JvmInline value class SeedKrw(val value: BigDecimal)` — `init { require(value > 0) }`
  - `data class LedgerSummary(confirmedTotalKrw: BigDecimal, confirmedCount: Int, manualCount: Int, pendingCount: Int, months: List<LedgerMonth>, curve: List<LedgerCurvePoint>, seedKrw: BigDecimal?, returnPercent: BigDecimal?)`,
    `LedgerMonth(month: YearMonth, totalKrw: BigDecimal, count: Int)`, `LedgerCurvePoint(at: Instant, episodeId: Long, totalKrw: BigDecimal, cumulativeKrw: BigDecimal)`
  - `object AccountPnlLedgerPolicy { val ZONE: ZoneId = ZoneId.of("Asia/Seoul"); fun summarize(episodes: List<LedgerEpisode>, seed: SeedKrw?): LedgerSummary }`
    - CONFIRMED 만 합계·월·곡선. 쪽 값은 읽지 않는다. 월은 `settledAt.atZone(ZONE)`. 곡선 정렬 `settledAt, id`. months 오름차순.
    - `returnPercent = total / seed × 100`, `setScale(2, HALF_UP)`; seed null → null.
- `AccountPnlOwnerPolicy.kt` — `class AccountPnlOwnerPolicy(allowedEmails: Collection<String>) { val allowedEmails: Set<String>; fun isAuthorized(email: String?): Boolean }` (TradePreparationOwnerPolicy 와 같은 규칙, 별도 타입).

테스트(`domain/src/test/.../accountpnl/`):
- `AccountPnlLedgerPolicyTest` — 상태 분류 표 전 행, 혼합 픽스처 합계, MANUAL korea 값 바꿔도 합계 불변, MANUAL total 을 0 으로 바꾸면 manualCount 가 달라짐(분류가 total NULL 로 갈림), 확정 후 PENDING 건이 confirmed·pending 둘 다. `AccountPnlOwnerPolicy` 빈 목록·trim·정확 일치도 여기 또는 `AccountPnlOwnerPolicyTest`.
- `AccountPnlLedgerMonthTest` — AC4 경계 2건, `TimeZone.setDefault` UTC·America/New_York 에서 동일(테스트 후 복원), 곡선 순서·누적.
- `AccountPnlLedgerReturnTest` — AC5.

검증: `./gradlew :domain:test --tests 'io.premiumspread.domain.accountpnl.AccountPnlLedger*' --offline`

## Task 2. Domain — 확정 알림 종류·문구 (AC8)

- `OwnerAlertKind.REALIZED_PNL_SETTLED(OwnerAlertRoute(email = false, discord = DiscordRoute(DiscordTarget.PNL, DiscordPush.SILENT)))`.
  이 enum 에 대한 `when` 이 있는 곳(테스트·설정 표)이 있으면 함께 갱신한다 — `grep -rn "OwnerAlertKind\." ` 로 확인.
- `domain/.../accountpnl/RealizedPnlSettledContent.kt` — `object RealizedPnlSettledContent { fun eventKey(episodeId: Long, seq: Int): String; fun message(outcome: SettlementOutcome, zone: ZoneId): OwnerAlertMessage }`
  - key `account-realized-pnl-settled-{episodeId}-{seq}`. `outcome.settled` 가 아니면 `require` 실패.
  - CONFIRMED: 제목 `💰 확정 손익 {+/-N}원`(total), 칸 빗썸 `{±a}원` · 바이낸스 `{±b} USDT`(netUsdt) · 환율. MANUAL: 제목 `💰 확정 손익(빗썸) {±a}원`, 칸 빗썸 · `바이낸스 수동 — 합계 제외`.
  - footer `건 #{id} · 정산 {seq}`, timestamp = `decidedAt`. 메일 문서도 같은 정보(메일은 기본 꺼짐이지만 override 대비).
  - 색은 기존 `AccountAlertContent` 의 상승/하락 색 상수를 재사용(합계 부호, MANUAL 은 빗썸 부호). 숫자 포맷은 `AlertFormat`.
- `AlertMessageSpecConformanceTest` 표에 두 행 추가, `docs/work/alert-message-template/message-spec.md` 에 "계정 알림 — 확정 손익" 절 추가.
- 테스트 `RealizedPnlSettledContentTest` — 두 상태 제목·칸·footer·key, 미확정 입력 거절, 음수 부호.

검증: `./gradlew :domain:test --tests io.premiumspread.domain.accountpnl.RealizedPnlSettledContentTest --tests io.premiumspread.domain.alertmessage.AlertMessageSpecConformanceTest --offline`

## Task 3. infrastructure:common — 조회 adapter (AC6)

- `infrastructure/common/.../persistence/jdbc/accountpnl/JdbcAccountPnlLedgerReader.kt` `@Repository` : `AccountPnlLedgerReadPort`.
  - `page`: `WHERE (? IS NULL OR opened_at >= ?) AND (? IS NULL OR opened_at < ?) AND (cursor 없음 OR (opened_at < ? OR (opened_at = ? AND id < ?))) ORDER BY opened_at DESC, id DESC LIMIT size+1` — size+1 번째가 있으면 `next` = size 번째 행의 (opened_at, id).
  - `summaryInputs`: `settled_seq IS NOT NULL OR korea_settlement='PENDING' OR foreign_settlement='PENDING' OR (status='CLOSED' AND settled_seq IS NULL)`.
  - DECIMAL 은 `getBigDecimal`, NULL 은 null. enum 열은 `valueOf`.
  - 자동 구성에 등록이 필요하면 `CommonInfrastructureAutoConfiguration` 패턴을 따른다(기존 Jdbc*Store 가 어떻게 잡히는지 확인).
- 테스트 `JdbcAccountPnlLedgerReaderIntegrationTest` (`SharedMySqlContainer.database(...)`, 기존 `JdbcAccountRealizedPnlStoreIntegrationTest` 픽스처 방식 참고): from 포함·to 제외, 같은 opened_at 3행을 size 2 로 두 페이지 읽어 누락·중복 없음과 마지막 next null, NULL 매핑, summaryInputs 가 NONE 건 제외.

검증: `./gradlew :infrastructure:common:integrationTest --tests io.premiumspread.infrastructure.common.persistence.jdbc.accountpnl.JdbcAccountPnlLedgerReaderIntegrationTest --offline`

## Task 4. 정산 기록 + 알림 한 트랜잭션 (AC14) 과 Job (AC7)

- Domain port 변경: `AccountRealizedPnlStore.record(outcome: SettlementOutcome, nextAttemptAt: Instant?, alerts: List<AccountPnlMail> = emptyList()): Boolean`.
  KDoc: settled 이고 UPDATE 1행이면 같은 트랜잭션에서 [alerts] 를 넣는다; 미확정이면 [alerts] 는 비어 있어야 한다(`require`).
- `JdbcAccountRealizedPnlStore`: 생성자에 `PlatformTransactionManager` + `Clock`(outbox `created_at` 용; `JdbcOwnerAlertOutbox` 와 같게) 추가. settled 경로를
  `TransactionTemplate.execute { UPDATE; if (1행) alerts.forEach { OwnerAlertOutboxRows.validate(it); OwnerAlertOutboxRows.insert(jdbcTemplate, it, now) } }`.
  `OwnerAlertOutbox.enqueue` 는 부르지 않는다(design D7).
- `AccountRealizedPnlJob`: 생성자에 `routing: OwnerAlertRouting` 추가(기본값 없음 — 테스트는 명시 주입), `zone: ZoneId` 는 `AccountPnlLedgerPolicy.ZONE` 사용.
  settled 이면 `OwnerAlertRows.expand(RealizedPnlSettledContent.message(outcome, zone), routing.resolve(REALIZED_PNL_SETTLED))` 를 alerts 로 넘긴다.
  로그는 건 id·seq·행 수만.
- `AccountRealizedPnlConfiguration`: `routing: OwnerAlertRouting` 주입. 이 bean 이 없을 수 있는 조건이 있으면(owner-alert 비활성) `ObjectProvider` 로 받아 없으면 빈 경로(`OwnerAlertRouting(OwnerAlertChannels(false,false))`)를 쓴다 — 기존 `AccountPnlMonitorConfiguration` 의 처리와 맞춘다.
- 기존 단위 테스트(`AccountRealizedPnlJobTest`, `AccountRealizedPnlWiringTest`)와 fake store 를 새 시그니처에 맞춘다.
- 테스트
  - `JdbcAccountRealizedPnlStoreAlertIntegrationTest` (common): settled + alerts → episode 갱신과 행 1개; INSERT 실패 주입(예: `JdbcTemplate` 을 감싸 `account_pnl_mail` INSERT 에서 예외) → `settled_seq`·`total_realized_krw` 이전 값, 행 없음; 단조 막힘 → 행 없음.
  - `AccountRealizedPnlSettledAlertIntegrationTest` (batch, `apps/batch/src/integrationTest/.../application/job/`, 기존 `AccountRealizedPnlSettlementIntegrationTest` 의 MockWebServer·픽스처 방식): CONFIRMED·MANUAL 확정 시 DISCORD 행 1·EMAIL 0, 같은 seq 재실행·새 Job 인스턴스 재실행에 행 불변, 미확정 회차 행 0, 새 seq 재정산 시 그 키로 1행 추가.

검증: 위 두 클래스 명령(dod AC7·AC14) + `./gradlew :apps:batch:test --offline`

## Task 5. apps:api — 설정·Facade·Controller (AC1·AC2·AC9)

- 설정 `apps/api/src/main/resources/application.yml`:
  ```yaml
  account-pnl:
    owner:
      allowed-emails: ${ACCOUNT_PNL_OWNER_EMAILS:${TRADE_PREPARATION_OWNER_EMAILS:}}
    seed-krw: ${ACCOUNT_PNL_SEED_KRW:}
  ```
  `config/AccountPnlLedgerProperties.kt` `@ConfigurationProperties("account-pnl")` (`owner.allowedEmails: Set<String>`, `seedKrw: BigDecimal?`) + `AccountPnlLedgerConfiguration` 이 `AccountPnlOwnerPolicy`·`SeedKrw?` bean 을 만든다. 시드 0 이하·비숫자는 기동 실패(바인딩/`SeedKrw` require).
  `SeedKrw?` 는 nullable bean 이 불편하면 `AccountPnlLedgerSettings(seed: SeedKrw?)` 같은 작은 holder 로 둔다 — 구현자 재량.
- `ApplicationError.ACCOUNT_PNL_NOT_FOUND` → 404, 메시지 "손익 장부를 찾을 수 없습니다." (`GlobalExceptionHandler` 두 곳).
- `application/accountpnl/AccountPnlLedgerCriteria.kt` (`Episodes(memberId, from, to, cursor: String?, size)`, `Summary(memberId)`), `AccountPnlLedgerResult.kt` (`EpisodePage`, `Episode`, `Summary`, `Month`, `CurvePoint`).
- `application/accountpnl/AccountPnlLedgerFacade.kt` — `MemberService`, `AccountPnlOwnerPolicy`, `AccountPnlLedgerReadPort`, seed 주입.
  - 첫 줄에서 `rejectWhenNotOwner(memberService.findById(memberId))` → 아니면 `ACCOUNT_PNL_NOT_FOUND`.
  - 커서 인코딩: `base64url("{openedAtEpochMicros}:{id}")`, 디코딩 실패는 `ApplicationError.INVALID_REQUEST` 류(기존 400 코드 확인해 재사용).
  - 입력 검증(`to <= from`, size 1..500)은 400. Controller validation 또는 Facade — 기존 관례 확인.
- `interfaces/api/accountpnl/AccountPnlLedgerController.kt` `@RequestMapping("/api/v1/account-pnl")`, `GET /episodes`(`from`,`to` Instant optional, `size` 기본 100, `cursor`), `GET /summary`. Facade 하나만 주입. `AccountPnlLedgerResponse`(inner class) 매핑. month 는 `"YYYY-MM"` 문자열, 시각은 ISO-8601.
- 테스트
  - `AccountPnlEndpointNotPublicTest` (infrastructure:api test) — 두 경로 isPublic false.
  - `AccountPnlLedgerAuthContractTest` (api integrationTest) — 기존 `TradePreparationAuthContractTest`·`TradePreparationContractTestBase` 방식. owner 이메일을 property 로 주입한 컨텍스트와 빈 목록 컨텍스트 둘(또는 `@Nested` + `@TestPropertySource`)로 401/404/200 판별.
  - `AccountPnlLedgerContractTest` — episode 행을 JDBC 로 심어 summary·episodes shape, null, nextCursor, 400 세 경우, 시드 미설정 null.
- `http/api/account-pnl.http` 샘플 2개.

검증: dod AC1·AC2·AC9 명령 + `./gradlew :apps:api:test --offline`

## Task 6. apps/web — `/pnl` (AC10·AC11·AC12)

- 선행: worktree 에서 `npm --prefix apps/web ci --prefer-offline`.
- `src/lib/pnl/pnlApi.ts` — 타입(`PnlSummary`, `PnlEpisode`, `PnlEpisodePage`)과 `fetchPnlSummary()`, `fetchPnlEpisodes(cursor?)`(`apiClient` 사용).
- `src/lib/pnl/pnlView.ts` — 순수 함수: `summaryTiles(summary, nowKst)` (4개 타일: 누적 확정 손익·시드 대비 %(없으면 "시드 미설정")·이번 달(KST, 없으면 0원)·미확정 건수(manual 포함 문구)), `monthRows(summary)`, `curvePoints(summary)`(lightweight-charts `{ time: UTCTimestamp(초), value }`, 같은 초 충돌 시 기존 `lib/chart` 의 처리 방식 참고), `settlementBadge(episode)`(ledgerState → 라벨·tone). 숫자 포맷은 `lib/format.ts` 재사용.
- `src/lib/pnl/usePnlAccess.ts` — 로그인 사용자 기준 summary 1회 조회 → `'owner' | 'denied' | 'unknown'`, 사용자 바뀌면 초기화. 결과를 화면과 헤더가 공유(컨텍스트 또는 모듈 캐시 — 재량).
- `src/components/pnl/PnlScreen.tsx` (상태별 렌더, 차트·표 포함), `src/app/pnl/page.tsx`(얇은 래퍼).
  차트는 기존 `PremiumChart`/`chartTheme` 패턴, 색은 토큰(`--up`/`--down`) — hex·팔레트 직접 사용 금지(`noHexColors`·`noPaletteColors` 테스트).
- `Header.tsx`: `NAV_ITEMS` 에 `{ href: '/pnl', label: '손익', owner: true }`, owner 항목은 `usePnlAccess() === 'owner'` 일 때만.
- 하단 안내 한 줄(design D8).
- 테스트: `pnlView.test.ts`(AC10), `PnlScreen.test.tsx`(AC11 — `apiClient` mock 으로 비로그인·404), `Header.test.tsx`(AC12).

검증: dod AC10~12 명령 + `npm --prefix apps/web run lint` + `npm --prefix apps/web run test`

## Task 7. 문서 (D9)

- `docs/runbooks/account-pnl-alert.md` "확정 손익 장부 (#183)" 절: 두 endpoint, 거절 규칙(401/404, fail-closed), env 3개, 합계 정의(CONFIRMED 만), 알림 키·경로·at-least-once.
- `docs/runbooks/deployment.md` owner 허가 목록 절에 `ACCOUNT_PNL_OWNER_EMAILS`(기본 = 거래 준비 목록)·`ACCOUNT_PNL_SEED_KRW`.
- 그 밖 정본 문서 갱신은 마무리 단계 `tech-docs` 에이전트가 맡는다.

검증: `bash docs/check-documentation.sh`

## 순서

Task 1 → 2 → 3 → 4 → 5 → 6 → 7 (직렬). Task 4 는 L 위험 영역(트랜잭션·멱등)이라 가장 강한 모델로 구현한다.
