# 이슈 #197 — 포지션 기록(Tracking) 기능 완전 삭제 설계

- 출처: https://github.com/geonyeop123/premium-spread/issues/197 (상위 #196)
- 결정 요약: `feat/web-screen-restructure` 의 `docs/work/web-screen-restructure/README.md` §포지션 기록(Tracking) 완전 삭제
- 트랙: **L** — domain·infrastructure:common·apps:api·apps:batch(테스트)·apps:web 5개 모듈에 걸치고, 공개 API
  (`/api/v1/trackings/**` 전체, 거래 준비 응답 `previousTracking` 필드)를 삭제하는 하위 호환 파괴 변경이다.

## 정해진 것 (이슈 본문, 사용자 결정)

- `position` 테이블은 남긴다. Flyway migration 을 만들지 않는다. V12 의 `position` 행 수 검사도 그대로 둔다.
- 거래 준비의 Tracking 의존(활성 tracking 거부 `ACTIVE_TRACKING_EXISTS`, 응답 `previousTracking`, tracking 사건 무효화)을 걷어낸다.
- `TradePreparationInvalidationReason.TRACKING_EVENT` 는 `@Enumerated(STRING)` 저장값이라 남기고 사용 중단 KDoc 을 단다.
- 건드리지 않을 파일: `components/ui/tabs.tsx`, `Header.tsx` 의 `/trackings` 외 줄, `CommonJdbcConfiguration` 블록,
  account-pnl·premium·box 파일, 공용 문서의 tracking 외 줄.
- `/trackings` → `/stats` 리다이렉트는 #202(wave 3) 몫이다. 이 작업은 화면과 메뉴 항목만 지운다.

## 결정

| # | 결정 | 근거 |
|---|---|---|
| D1 | 이슈의 삭제·수정 목록을 그대로 따르고, 조사로 더 찾은 참조(KDoc·주석, `TradePreparationCriteria`·`Evaluation`·`ReconcileService`·`Member*` KDoc, batch 통합 테스트 주석)는 문장만 고친다 | 이슈 "착수 시 다시 확인" |
| D2 | `TradePreparationFacade.registerTarget` 의 member 행 잠금(`findByIdForUpdate`, D18)은 **유지**하고 KDoc 근거만 바꾼다 | 잠금은 tracking write-skew 방어 외에 같은 owner 의 동시 `registerTarget` 을 직렬화한다(기존 `WATCHING` 교체가 결정적으로 일어나고 `uk_trade_preparation_owner_active` 409 로 떨어지지 않는다). 제거는 동시성 동작 변경이라 이 이슈 범위 밖이다 |
| D3 | Domain `TradePreparation.invalidateOnTrackingEvent` 와 `TradePreparationService.invalidateActiveOnTrackingEvent` 를 지운다. enum 값 `TRACKING_EVENT` 는 남기고 "더 이상 생성되지 않음, 저장된 행 로딩용" KDoc. Kotlin `@Deprecated` 애너테이션은 달지 않는다 | 호출자는 `TrackingFacade` 하나다. `@Deprecated` 는 enum 을 순회·참조하는 코드에 경고를 퍼뜨리고 이슈는 KDoc 을 정했다 |
| D4 | 오류 코드 `INVALID_TRACKING`·`TRACKING_NOT_FOUND`·`TRACKING_CLOSE_SNAPSHOT_UNAVAILABLE`·`ACTIVE_TRACKING_EXISTS` 를 `ApplicationError`·`GlobalExceptionHandler`(+테스트)에서 지운다 | web 이 이 코드를 쓰지 않는다(`apps/web/src` grep 0건) |
| D5 | "ARMED 전이가 추적 기록(`position` 행)을 만들지 않는다"만 단언하는 테스트 2개(api `TradePreparationArmingContractTest`, batch `TradePreparationEvaluationJobIntegrationTest`)를 지운다 | `position` 에 쓰는 코드가 사라져 단언이 공허해진다. batch 통합 테스트는 `create-drop` 이라 entity 가 없으면 `position` 테이블 자체가 생기지 않아 쿼리가 실패한다. 같은 테스트의 ARMED 상태 단언은 다른 테스트가 이미 한다 |
| D6 | `TradePreparationActiveTrackingContractTest`(AC16, 교차 순서 포함)는 지우고 대체 런타임 테스트를 두지 않는다. 의존 제거는 Facade·Service 생성자와 호출에서 tracking 타입이 사라지는 것(컴파일)과 AC4 grep 으로 확인한다 | 공용 base(`TradePreparationContractTestBase`)는 `test` profile `create-drop` 이라 entity 가 사라지면 `position` 테이블이 생기지 않는다(codex 스펙 리뷰 ISSUE-1). "`position` 행이 있어도 거절하지 않는다"를 보이려면 Flyway+`validate` 전용 MySQL container 를 하나 더 띄워야 하는데, 어떤 코드도 `position` 을 읽지 않으므로 그 비용으로 얻는 것이 없다 |
| D7 | `http/api/auth.http` 의 인증 예시를 `/api/v1/trackings` 대신 이미 있는 `GET /api/v1/members/me` 예시 하나로 합친다(중복 블록 삭제) | 바로 위에 같은 예시가 있다 |
| D8 | `grep -ri tracking` 허용 잔여: `TRACKING_EVENT`(enum·그 회귀 테스트), `docs/work/**`·`docs/harness-changelog.md` 과거 기록, `apps/api/docs/instructions.md`(Phase 0 초기 지침 원문, 과거 기록), `docs/superpowers/plans/*` 5개(영어 "checkbox syntax for tracking" — 기능과 무관), `Header.tsx` 의 Tailwind `tracking-tight`(자간 CSS) | 기능 참조가 아닌 것과 과거 기록만 남긴다 |
| D9 | web: `app/trackings/**`, `TrackingList`·`RecordTrackingForm`·`TrackingNotices`(+test), `useTrackings`(+test) 삭제, `Header.tsx` NAV 한 줄 삭제, `Header.test.tsx` 에 "로그인해도 `/trackings` 링크가 없다" 단정 추가 | 이슈 범위 |
| D10 | 문서: README(포지션 기록 절·API 표), `.ai/PROJECT_STATUS.md`·`ARCHITECTURE_DESIGN.md`·`project-overview.md` 의 tracking 서술, `docs/runbooks/deployment.md`, `http/README.md`, `.claude/skills/swagger-interface-pattern/SKILL.md:21`. 하네스 파일을 고치므로 `docs/harness-changelog.md` 에 한 행, `harnessCheck` 실행 | CLAUDE.md 하네스 규칙 |

## 영향 경계

- DB: 스키마 변화 없음. `position` 테이블과 데이터는 그대로이며 어떤 코드도 읽거나 쓰지 않는다. local profile `ddl-auto: validate` 는
  매핑된 entity 만 검사하므로 entity 삭제가 기동을 막지 않는다.
- 외부 계약: `/api/v1/trackings/**` 매핑 삭제(인증 요청은 Spring 미매핑 기본 응답, 미인증은 401), prepare 응답에서 `previousTracking` 키 삭제, 오류 코드 4개 삭제. 소비자는 web 뿐이고
  web 은 `previousTracking`·오류 코드를 쓰지 않으며 trackings 화면은 같은 PR 에서 지운다.
- architecture test `VerifiedBalanceNoCacheArchitectureTest` 가 `TradePreparationFacade.kt` 등 경로를 고정하므로 파일 이름을 바꾸지 않는다.

## codex 스펙 리뷰

| 이슈 | 판정 | 처리 |
|---|---|---|
| ISSUE-1 (high) AC2 가 `create-drop` base 에서 `position` 없이 실행 불가 | ACCEPT | D6 수정, AC2 삭제 |
| ISSUE-2 (medium) 삭제 경로 404 런타임 단언 부재 | REBUT → codex MAINTAINED → **Claude 결정: 추가하지 않는다** | 없는 기능의 부재를 영구 테스트로 남기면 저장소에 잡음이 된다. 404 는 우리 코드가 아닌 Spring 미매핑 동작이고, 매핑 잔존은 컴파일·AC3 grep 이 잡는다. 이슈 완료 기준도 grep 이다. 계약 승인 때 보고한다 |
