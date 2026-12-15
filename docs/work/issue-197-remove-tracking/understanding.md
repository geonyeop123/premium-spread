# 개발자 이해문서 — refactor: 포지션 기록(Tracking) 기능 완전 삭제 — 거래 준비 의존 포함

- PR: (생성 전 — PR 본문이 이 문서를 링크한다)
- 브랜치: `refactor/issue-197-remove-tracking` ← `dev`
- 작성: 2026-12-15 · 문맥: warm
- 이슈: #197 (상위 #196 화면 재구성 wave 1)

## 1. TL;DR

- 손으로 입력하던 포지션 기록(Tracking) 기능을 web·api·domain·JPA 어댑터·테스트·http 샘플·문서에서 모두 지웠다. 실제 기록이 0건이고 새 "거래통계" 화면(#201)이 대신한다.
- 거래 준비(TradePreparation)가 Tracking 에 걸던 세 의존 — 보유 중 기록이 있으면 거절, prepare 응답의 `previousTracking`, 기록 사건으로 계획 무효화 — 을 걷어냈다.
- `position` 테이블과 enum 값 `TradePreparationInvalidationReason.TRACKING_EVENT` 는 일부러 남겼다. 스키마 변경과 Flyway migration 은 없다.

## 2. 왜

- 배경: #196 화면 재구성에서 `/trackings` 화면을 없애고 실계정 기반 거래통계로 바꾸기로 했다(결정 요약: `feat/web-screen-restructure` 브랜치 `docs/work/web-screen-restructure/README.md`). 직접 입력 기능은 쓰인 적이 없다(로컬 데이터 0건).
- 문제: 기능을 지우지 않고 화면만 숨기면 api·domain 에 아무도 쓰지 않는 코드와 테스트(통합 테스트 7개 클래스 포함)가 남는다. 거래 준비는 그 코드에 기대고 있어(생성 거절·응답 필드·무효화) 같이 정리해야 한다.
- 제약(사용자 결정, 이슈 "정해진 것")
  - `position` 테이블을 DROP 하지 않는다. `verifyMigrations`·`MigrationResourcePolicyTest` 가 `DROP TABLE` 을 막고(V12 예외만), V12 안전 검사도 이 테이블 행 수를 본다.
  - `TRACKING_EVENT` 는 `@Enumerated(STRING)` 저장값이라 지우면 그 값이 저장된 `trade_preparation` 행을 읽지 못한다.
  - 병렬 이슈(#198·#199·#200)와 겹치는 파일(`components/ui/tabs.tsx`, `CommonJdbcConfiguration` 블록, account-pnl·premium·box)은 건드리지 않는다.

## 3. 무엇을 바꿨나

| 영역 | 변경 |
|---|---|
| domain | `domain/tracking/**`(엔티티·서비스·포트·커맨드)와 테스트 삭제. `TradePreparation.invalidateOnTrackingEvent`, `TradePreparationService.invalidateActiveOnTrackingEvent` 삭제. `TRACKING_EVENT` 에 사용 중단 KDoc, 값 보존 테스트 추가 |
| infrastructure:common | `persistence/jpa/tracking/**` 삭제, `CommonJpaConfiguration` 의 `@Import` 한 줄 삭제 |
| apps:api | `application/tracking/**`·`interfaces/api/tracking/**` 와 unit·integration 테스트 삭제. `TradePreparationFacade` 에서 `TrackingService` 의존·거절·`previousTracking` 계산 삭제, `Result`·`Response` 의 `PreviousTracking` 삭제. 오류 코드 `INVALID_TRACKING`·`TRACKING_NOT_FOUND`·`TRACKING_CLOSE_SNAPSHOT_UNAVAILABLE`·`ACTIVE_TRACKING_EXISTS` 삭제 |
| apps:batch (테스트만) | `BatchTestConfig.BATCH_TABLES` 에서 `position` 삭제, `position` 행 수를 세던 테스트 1개 삭제, 컴포넌트 스캔 경계 테스트에서 `TrackingService` 삭제 |
| apps:web | `app/trackings/**`, `TrackingList`·`RecordTrackingForm`·`TrackingNotices`, `useTrackings` 와 테스트 삭제. `Header.tsx` 내비 한 줄 삭제, `Header.test.tsx` 에 부재 단정 추가 |
| 문서·샘플 | `http/api/trackings.http` 삭제, `auth.http`·`trade-preparations.http`·`http/README.md`, README, `.ai/*`, `deployment.md` runbook, swagger skill(+ harness changelog 한 행) |

외부 계약 변화: `/api/v1/trackings/**` 엔드포인트 전부 사라짐, `POST /api/v1/trade-preparations` 응답에서 `previousTracking` 키 삭제, 위 오류 코드 4개 삭제. 소비자는 web 뿐이고 web 은 `previousTracking`·오류 코드를 쓰지 않았다.

## 4. 설계

거래 준비 유스케이스에서 빠진 단계다. 실선만 남고 점선이 사라졌다.

```mermaid
flowchart TD
  P[prepare] --> O1[허가된 owner 확인 D10]
  O1 -.삭제.-> T1[보유 중 기록 있으면 409 ACTIVE_TRACKING_EXISTS]
  O1 --> S[잔고·사이징·캡 → DRAFT]
  S -.삭제.-> PT[직전 종료 기록으로 previousTracking 계산]
  R[registerTarget] --> L[member 행 잠금 D18 — 유지]
  L -.삭제.-> T2[보유 중 기록 재검사]
  L --> PL[계획 조회 → 기존 WATCHING 교체 → 승격]
  TF[기록 생성·종료 TrackingFacade] -.삭제.-> INV[활성 계획 TRACKING_EVENT 무효화]
```

## 5. 주요 결정과 버린 대안

- **registerTarget 의 member 행 잠금(D18)은 남겼다.** 원래 목적은 "기록 생성과 계획 활성화가 서로를 못 보고 둘 다 커밋되는 write-skew"를 막는 것이었는데, 같은 owner 의 동시 `registerTarget` 도 이 잠금으로 직렬화된다. 지우면 두 요청이 같은 기존 `WATCHING` 을 동시에 교체하다 `uk_trade_preparation_owner_active` 위반(409)으로 떨어질 수 있다. 잠금 제거는 동시성 동작 변경이라 범위 밖으로 두고 KDoc 근거만 바꿨다.
- **enum 값 보존은 KDoc 으로만 표시했다.** Kotlin `@Deprecated` 는 enum 을 순회·참조하는 코드에 경고를 퍼뜨린다. 이슈가 KDoc 으로 정했다.
- **"position 에 ACTIVE 행이 있어도 거절하지 않는다" 계약 테스트는 만들지 않았다(codex 스펙 리뷰 ISSUE-1).** 거래 준비 계약 테스트 base 는 `test` profile `create-drop` 이라 엔티티가 사라지면 `position` 테이블 자체가 생기지 않는다. 증명하려면 Flyway+`validate` 전용 MySQL container 가 하나 더 필요한데, 어떤 코드도 `position` 을 읽지 않으므로 얻는 것이 없다.
- **삭제된 경로가 404 인지 보는 영구 통합 테스트는 넣지 않았다(codex ISSUE-2, MAINTAINED → 사용자 승인으로 보류).** 없는 기능의 부재를 영구 테스트로 두면 저장소에 잡음이 남는다. 404 는 Spring 미매핑 동작이고 매핑 잔존은 컴파일과 grep 으로 잡힌다.
- **`position` 행 수를 세던 테스트 2개는 지웠다.** "ARMED 전이가 기록을 만들지 않는다"는 단언인데, 이제 `position` 에 쓰는 코드가 없어 공허하고 batch 쪽은 테이블이 없어 실패한다. ARMED 상태 단언은 다른 테스트가 이미 한다.
- **grep 잔여 허용 목록**(dod AC3): `TRACKING_EVENT`(enum·보존 테스트), `docs/work/**` 과거 기록, `apps/api/docs/instructions.md`(Phase 0 초기 지침 원문), `docs/superpowers/plans/*` 5개(영어 "checkbox syntax for tracking"), `Header.tsx` 의 Tailwind `tracking-tight`, 그리고 CR1 로 더한 `Header.test.tsx`(AC2 부재 단정)·`.ai/PROJECT_STATUS.md:159`(#96 과거 설계 링크).

## 6. 동작 확인 방법

- AC1 prepare 응답 키 집합: `./gradlew :apps:api:integrationTest --tests io.premiumspread.interfaces.api.tradeprep.TradePreparationContractTest --offline` — 구현 전 3건이 키 집합 불일치(`previousTracking` 초과)로 실패, 구현 뒤 통과.
- AC2 메뉴: `apps/web` 에서 Node 24 로 `npx vitest run src/components/Header.test.tsx` — 구현 전 `/trackings` 링크 1개로 실패, 구현 뒤 통과.
- AC3 잔여: `git grep -il tracking -- ':!docs/work'` 출력이 dod `## 허용 잔여` 목록과 같다.
- 회귀: `./gradlew test architectureTest :infrastructure:common:verifyMigrations :infrastructure:common:integrationTest :apps:api:integrationTest :apps:batch:integrationTest --parallel --continue --offline --no-daemon`, web `npm run lint`·`npm test`·`npm run build`(Node 24), `./gradlew harnessCheck harnessCheckTest`, `bash docs/check-documentation.sh`. 실측 결과는 dod 증거 로그와 PR 본문에 있다.

## 7. 후속·리스크·함정

- **함정 — `create-drop` 테스트 스키마:** api·batch 통합 테스트 대부분은 Hibernate 가 엔티티로 스키마를 만든다. 엔티티를 지우면 그 테이블이 테스트 DB 에서 사라진다. 이번에 batch 정리 목록(`BATCH_TABLES`)의 `position` 이 `TRUNCATE` 실패로 batch 통합 테스트 대부분을 깨뜨릴 뻔했다(Claude 리뷰가 잡음). 엔티티를 지울 때는 테이블 이름 문자열 참조를 같이 찾는다.
- **함정 — CRLF 파일:** 이 저장소에는 CRLF 파일이 섞여 있다(`docs/harness-changelog.md` 등). 스크립트로 편집할 때 줄바꿈이 LF 로 바뀌면 파일 전체가 diff 가 되어 병렬 브랜치와 충돌한다.
- `position` 테이블과 그 데이터는 그대로 남는다. 나중에 지우려면 V12 예외처럼 `verifyMigrations` 정책을 바꾸는 별도 결정이 필요하다.
- `/trackings` → `/stats` 리다이렉트와 메뉴 재구성은 #202(wave 3) 몫이다. 그 전까지 옛 주소는 web 404 다.
- `components/ui/tabs.tsx` 는 지금 쓰는 곳이 없지만 거래통계 탭(#201)이 쓴다.
- ktlint·detekt 는 로컬 도구 bootstrap 이 CI 전용이라 CI 5번 잡에서 확인된다.
