# 개발자 이해문서 — feat: 내 포지션 카드와 거래통계 화면(현재·기록 탭)

- PR/MR: https://github.com/geonyeop123/premium-spread/pull/208 — 이슈 [#201](https://github.com/geonyeop123/premium-spread/issues/201), 상위 #196 wave 2
- 브랜치: feat/issue-201-position-stats ← dev
- 작성: 2026-12-15 · 문맥: warm

## 1. TL;DR
- 실계정 포지션을 보는 web 화면 두 가지를 **새 파일로만** 추가했다. 첫째는 대시보드에 붙일 **내 포지션 카드** 컴포넌트, 둘째는 **거래통계** `/stats`(현재)·`/stats/history`(기록) 화면이다.
- 데이터는 #198이 연 `GET /account-pnl/live`·`/live/series`를 60초마다 읽는다. 카드의 빗썸·바이낸스·비용 막대는 서버 값을 그대로 보이므로 셋의 합이 순손익과 같다.
- 카드는 아직 어느 페이지에도 붙이지 않았다. 대시보드 조립, 헤더 메뉴, 옛 `/pnl` 정리는 #202에서 한다. API·DB·Redis 변경은 없다.

## 2. 왜
- 실계정 손익을 실시간으로 볼 화면이 없었다. 지금까지는 Discord 알림과 `/pnl` 확정 장부뿐이었다. #196 화면 개편에서 사용자가 시안(`docs/work/web-screen-restructure/mockups/dashboard.html` A안, `stats.html`)으로 구성을 정했다.
  - 대시보드는 카드 2개와 차트로 구성한다.
  - 거래통계는 현재·기록 두 탭이다.
- 이슈의 "정해진 것"은 사용자 결정이고, 이 PR은 그것을 코드로 옮긴다.
  - 카드에는 제목이 없고 텍스트를 늘리지 않는다.
  - 3줄 막대는 길이가 금액 크기, 색이 부호다.
  - 호가창 정리 기준 김프는 거래통계 › 현재에서만 보인다.
  - owner가 아니면 404 화면이다.
- 제약: 같은 wave의 다른 작업과 파일이 겹치지 않도록 **새 파일만** 만든다. 건드리지 않는 파일은 `Header.tsx`, `app/page.tsx`, `app/pnl/**`, `components/pnl/*`(import만 함), `lib/format.ts`, `StatTile.tsx`, `globals.css`다.

## 3. 무엇을 바꿨나

| 파일 | 역할 |
|---|---|
| `apps/web/src/lib/account/accountLiveApi.ts` | `/live`·`/live/series` 응답 타입(#198 D7 그대로)과 fetch 함수 |
| `apps/web/src/lib/account/useAccountLive.ts` | `/live` 60초 폴링과 owner 판정(200 → owner, 404 → denied + `onDenied`) |
| `apps/web/src/lib/account/positionView.ts` | 순수 함수: 막대 배치 `legBars`, 상태 `liveStatus`, 보유 기간, KST 시각, 수수료·펀딩·진행률·USDT 표기, 추이 점 |
| `apps/web/src/lib/account/liveFixtures.ts` | 테스트·화면 확인용 응답 예시(시안 숫자). 앱 코드는 import하지 않는다 |
| `apps/web/src/components/position/PositionCard.tsx` | `PositionCardView`(props만으로 그림)와 `PositionCard`(로그인·owner 판정·폴링) |
| `apps/web/src/components/position/LegBars.tsx`, `LiveStatusMark.tsx` | 3줄 막대와 상태 점 |
| `apps/web/src/components/stats/StatsCurrent.tsx` | 거래통계 › 현재. 보유 중 패널 다섯 개 + 보유 없음 + 접근·실패 안내 |
| `apps/web/src/components/stats/NetPnlChart.tsx` | 순손익 추이 선(lightweight-charts, 0원 점선) |
| `apps/web/src/components/stats/StatsTabs.tsx`, `app/stats/layout.tsx`·`page.tsx`·`history/page.tsx` | owner 전용 탭과 경로. 기록 탭은 `PnlScreen`을 그대로 렌더한다 |
| 테스트 4개 | `positionView.test.ts`, `PositionCard.test.tsx`, `StatsCurrent.test.tsx`, `StatsTabs.test.tsx` |
| 문서 | `docs/work/issue-201-position-stats/*`, `.ai/PROJECT_STATUS.md`(#201 줄만) |

## 4. 설계

```mermaid
flowchart TD
  subgraph Card[PositionCard]
    C0{로그인?} -->|아니오| CNull["렌더 없음 · API 호출 없음"]
    C0 -->|예| CL[useAccountLive 60초]
    CL -->|404| CDen["denied → 폴링 컴포넌트 언마운트 · 렌더 없음"]
    CL -->|데이터 없음 + 실패| CF{"usePnlAccess = owner?"}
    CF -->|예| CFail[불러오지 못함 카드]
    CF -->|아니오| CNull
    CL -->|HOLDING| CH["순손익 · 보유 기간 · 강제청산 · 헤지 · 3줄 막대"]
    CL -->|FLAT| CS["/summary 60초 → 누적 확정 · 시드 대비 · 마지막 정리 막대"]
  end
  subgraph Stats["/stats 현재 탭"]
    S0{로그인?} -->|아니오| SLogin[로그인 안내]
    S0 -->|예| SL[useAccountLive 60초]
    SL -->|404| SDen["볼 수 없는 화면입니다 · 폴링 중단"]
    SL -->|HOLDING| SS["/live/series 60초 · key=episodeId"] --> SV["추이 · 양쪽 포지션 · 비용 · 위험 · 이력·잔고"]
    SL -->|FLAT| SF["보유 없음 · 마지막 정리 · 재진입 김프 차이 · 잔고"]
  end
  CL -. reportPnlAccess .-> Cache[("usePnlAccess 공용 캐시 · 헤더와 공유")]
  SL -. reportPnlAccess .-> Cache
  Cache --> Tabs["StatsTabs: owner일 때만"]
```

상태 판정(`liveStatus`)은 네 가지다.
- 데이터가 있고 마지막 조회가 성공했으면, 서버 `stale`에 따라 실시간(점) 또는 지연(점 + "지연")이다.
- 데이터가 있는데 마지막 조회가 실패했으면 "갱신 실패"이고, 마지막 값을 그대로 보인다.
- 데이터 없이 실패했으면 불러오기 실패다.

지연 기준(180초)은 서버가 정하므로 화면은 시계를 보지 않는다.

## 5. 주요 결정과 버린 대안
- **카드도 60초마다 갱신한다(사용자 승인 Q1).**
  - 이슈의 "60초 갱신은 이 탭에서만"은 "기록 탭은 열 때 한 번만 읽는다"는 뜻으로 확인했다.
  - 버린 안은 "카드는 열 때 한 번만 읽기"다.
  - 백그라운드 탭에서 갱신을 멈추는 처리는 기존 관례(`usePolling`)에 없어서 넣지 않았다.
- **막대 값은 화면에서 다시 계산하지 않는다.**
  - 서버가 `costKrw = net − 빗썸 − 바이낸스`(잔차)로 맞춰 주므로, 받은 세 값을 그대로 보이면 합이 순손익과 같다.
  - 화면에서 수수료와 펀딩을 더해 비용을 만들면, 반올림 때문에 합이 몇 원 어긋날 수 있다(#198 D4).
- **owner 판정은 404로 한다(`/pnl` 관례).**
  - 응답에 owner 필드가 없으므로 존재를 노출하지 않는다.
  - 카드는 첫 응답 전과 404일 때 아무것도 그리지 않는다. 비 owner 화면에 빈 카드가 잠깐 보이지 않게 하려는 것이다.
  - 데이터 없이 실패했을 때는 owner로 알려진 경우(헤더와 공유하는 캐시)에만 실패 카드를 보인다.
- **404가 확정되면 폴링 컴포넌트를 언마운트한다(리뷰 반영).**
  - 화면만 숨기면 #202 이후 대시보드를 여는 모든 비 owner가 404를 매분 보낸다.
  - `usePolling`에 enabled 플래그를 더하는 대신 마운트로 멈춘다. 그러면 기존 훅을 고치지 않아도 된다.
- **강제청산 진행률은 0 아래를 0.0%로 보인다(리뷰 반영).**
  - 서버 값은 (마크 − 진입) / (청산가 − 진입)이어서, 숏이 이익이면 음수다.
  - 시안 "0.0%"와 같고, 진입가보다 청산에서 멀다는 뜻이라 정보 손실이 없다.
- **`/live`와 `/live/series`는 따로 폴링한다.** 시계열은 최대 1440점이라 카드가 매분 받을 이유가 없다(#198 D1).
  - 두 폴링 사이에 포지션이 바뀔 수 있다. 그래서 series의 `episodeId`가 표시 중인 건과 다르면 로딩으로 본다.
- **탭은 링크다.** Radix `Tabs`의 선택값을 경로에서 읽고(`usePathname`), 트리거는 `asChild` + `next/link`로 만든다. 탭 상태를 쿼리 문자열로 두는 안은 버렸다. 시안과 README가 두 탭을 경로(`/stats`, `/stats/history`)로 정했기 때문이다.

## 6. 동작 확인 방법

Node 24가 필요하다(`engines ^24.15.0`). vitest 5는 Node 20에서 worker를 띄우지 못한다.

```bash
npm --prefix apps/web ci
npm --prefix apps/web run lint
npm --prefix apps/web run test     # 46 files / 383 tests (이 PR 신규 4 files / 57 tests)
npm --prefix apps/web run build    # /stats · /stats/history 라우트 생성
```

- 상태별 단위 테스트:
  - 카드: `PositionCard.test.tsx`의 describe "보유 중"·"보유 없음"·"카드 상태"(비로그인·404·지연·불러오기 실패·갱신 실패·summary 호출 조건).
  - 현재 탭: `StatsCurrent.test.tsx`.
- 카드 숫자 합: `PositionCard.test.tsx` › "카드 숫자 합: 빗썸+바이낸스+비용 = 순손익". 렌더된 막대 금액 텍스트를 숫자로 읽어 더한 값이 렌더된 순손익과 같은지 본다.
- 화면 확인(T3): fixture 임시 페이지를 3213 포트 dev 서버에 띄우고 headless Chromium으로 1280·768·420 폭을 캡처했다. 경로와 관찰 내용은 `dod.md` 증거 로그에 있다.
- owner 실계정 화면은 머지·재배포 뒤 owner 계정으로 `/stats`·`/stats/history`에 들어가 확인한다.

## 7. 후속·리스크·함정
- **#202에서 할 일**
  - 대시보드에 `<PositionCard />`를 붙이고, 비 owner이면 김프 카드를 전체 폭으로 둔다.
  - 헤더 메뉴에 `/stats`를 넣는다.
  - `/pnl`을 `/stats/history`로 리다이렉트하고 `PnlScreen` 파일을 옮긴다.
  - `docs/runbooks/account-pnl-alert.md`의 `/pnl` 안내 두 곳을 고친다.
- **카드 폭이 좁다.** md 폭(768px)에서 김프 카드 옆 1/3 칸은 약 240px다.
  - 숫자와 문구 묶음에 `whitespace-nowrap`을 걸어, 묶음 단위로만 줄을 바꾼다.
  - 지연·갱신 실패일 때는 오른쪽 상태 묶음이 다음 줄로 내려간다.
- **dev 서버의 타입 캐시가 build를 막을 수 있다.** `next dev`로 임시 페이지를 띄웠다 지우면 `.next/dev/types`가 그 페이지를 참조한 채 남아, `next build` 타입 검사가 TS2307로 실패한다. `.next/dev`를 지우면 된다(gitignore 대상).
- **V34 이전 관측이 남아 있을 수 있다.** `breakdown: null`이면 카드는 "거래소별 손익 없음"을 보이고, 현재 탭은 양쪽 포지션·비용 반영 대신 안내를 보인다. 헤지 전(`observation: null`)도 따로 처리한다.
- `liveFixtures.ts`는 `src/lib` 아래에 있지만 앱 번들에는 들어가지 않는다(import하는 앱 코드가 없음). 테스트와 화면 확인이 같은 숫자를 쓰게 하려고 이 위치에 두었다.
