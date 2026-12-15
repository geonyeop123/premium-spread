# 이슈 #197 구현 계획 (결정 수준)

design.md D1~D10, dod.md(FROZEN) AC1~AC3·R1~R5 를 따른다. 위임: 없음 — 태스크 4개이고 T2 가 대부분의 파일을 순차로 지운다(위임 조건 불충족).

## T1 — RED 테스트 (AC1·AC2)

- 파일: `apps/api/src/integrationTest/.../tradeprep/TradePreparationContractTest.kt` 의 `PREPARATION_KEYS` 에서 `previousTracking` 제거,
  같은 파일의 `previousTracking` null 단언 삭제. `apps/web/src/components/Header.test.tsx` 에 "로그인한 owner 에게도 `/trackings` 링크가 없다" 추가.
- 테스트: `prepare 응답 키 집합이 …`(키 집합 = 27개, `previousTracking` 없음), `Header` 새 케이스(`href="/trackings"` 링크 0개).
- DoD: AC1, AC2. RED 확인 후 증거 로그에 붙인다.
- 검증: `./gradlew :apps:api:integrationTest --tests io.premiumspread.interfaces.api.tradeprep.TradePreparationContractTest --offline`, `npx vitest run src/components/Header.test.tsx`

## T2 — 백엔드 삭제와 거래 준비 의존 제거

- 삭제: `domain/.../tracking/**`(+test), `infrastructure/common/.../jpa/tracking/**`, `apps/api/.../application/tracking/**`,
  `.../interfaces/api/tracking/**`, api unit·integration tracking 테스트, `TradePreparationActiveTrackingContractTest.kt`,
  `TrackingFixtures`(api `TestFixtures.kt`·domain `DomainTestFixtures.kt`), `AccountNetPnlTest` 의 Tracking 비교 테스트.
- 수정:
  - `CommonInfrastructureAutoConfiguration` — `JpaTrackingRepositoryAdapter` import·`@Import` 한 항목만.
  - `ApplicationError` 4개 값, `GlobalExceptionHandler` 매핑·메시지, `GlobalExceptionHandlerTest`.
  - `TradePreparationFacade` — 생성자에서 `TrackingService` 제거, `rejectWhenActiveTrackingExists`·`findPreviousTracking`·`toPreviousTracking` 제거,
    `registerTarget` 잠금 유지(D2) 하고 KDoc 근거 교체. 파일 이름 유지.
  - `TradePreparationResult.PreviousTracking`·`Preparation.previousTracking`, `TradePreparationResponse` 동일.
  - Domain `TradePreparation.invalidateOnTrackingEvent`, `TradePreparationService.invalidateActiveOnTrackingEvent` 삭제(D3).
    `TradePreparationInvalidationReason.TRACKING_EVENT` KDoc "더 이상 생성되지 않음".
  - `TradePreparationInvalidationTest` — tracking 사건 테스트를 지우거나 다른 사유로 바꾸고, `valueOf("TRACKING_EVENT")` 보존 테스트 추가(R2).
  - `TradePreparationFacadeTest`·`TradePreparationControllerTest`·`TradePreparationArmingContractTest`(`previousTracking`·`position` 단언 삭제, D5)·
    batch `TradePreparationEvaluationJobIntegrationTest`(D5)·`BatchComponentScanBoundaryTest`.
  - KDoc·주석만: `MemberRepository`·`MemberService`·`SpringDataMemberRepository`·`TradePreparationCriteria`·`TradePreparationEvaluation`·
    `TradePreparationReconcileService`·`TradePreparation`·`AccountNetPnl`·`TradePreparationContractTestBase`.
- DoD: AC1 GREEN, R2·R3.
- 검증: `./gradlew :domain:test :apps:api:test :apps:batch:compileIntegrationTestKotlin :apps:api:compileIntegrationTestKotlin --offline`, AC1 명령.

## T3 — web 삭제

- 삭제: `app/trackings/**`, `components/TrackingList.tsx`·`RecordTrackingForm.tsx`·`TrackingNotices.tsx`(+test), `hooks/useTrackings.ts`(+test).
- 수정: `Header.tsx` NAV `/trackings` 한 줄. `components/ui/tabs.tsx` 는 남긴다.
- DoD: AC2 GREEN, R4.
- 검증: `npx vitest run src/components/Header.test.tsx`, `npm run lint`.

## T4 — 문서·http 샘플

- 삭제: `http/api/trackings.http`.
- 수정: `http/api/auth.http`(D7), `http/api/trade-preparations.http`(previousTracking 서술), `http/README.md`, `README.md`, `.ai/PROJECT_STATUS.md`(tracking 줄만),
  `.ai/architecture/ARCHITECTURE_DESIGN.md`, `.ai/context/project-overview.md`, `docs/runbooks/deployment.md`,
  `.claude/skills/swagger-interface-pattern/SKILL.md`, `docs/harness-changelog.md` 한 행.
- DoD: AC3, R5.
- 검증: `./gradlew harnessCheck harnessCheckTest --offline`, `bash docs/check-documentation.sh`, AC3 명령.
