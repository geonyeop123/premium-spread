# Commit image host-local 배포·복구 런북

## 소유권

- Flyway 파일/adapter owner: `infrastructure:common`
- runtime migration owner: API 하나(`spring.flyway.enabled=true`)
- Batch: migration 금지(`spring.flyway.enabled=false`)
- 배포/rollback owner: validation/PRIVATE_LIVE host의 operator

V12는 destructive immutable 예외, V13은 premium MarketPair backfill/index, V14는 notification pair/revision과
durable delivery queue다. 배포 전에 `:infrastructure:common:verifyMigrations`와 V12 preflight를 실행한다.
migration 파일을 수정하거나 `flyway_schema_history`를 수동 repair해 배포를 통과시키지 않는다.

## 불변 배포 단위

운영 배포 단위는 Git branch나 서버 source tree가 아니라 green `Quality Gate artifact`가 가리키는 정확한 40자리
`github.sha`다. Quality Gate는 아래 세 이미지를 같은 commit tag로 build하되 registry로 push하지 않고
`docker-images-${{ github.sha }}` archive로 보존한다. 각 image의 `OCI revision` label도 같은 `github.sha`여야 한다.
세 이미지는 `7a. Docker image (<component>)` job이 병렬로 build하고 `7. Docker image build` job이 만료되지 않은
part 3개를 확인한 뒤 `docker-images-${{ github.sha }}` 하나로 조립한다. `docker-image-part-*`는 조립용 임시
artifact(1일 보존, 조립 직후 삭제)이며 배포 후보·검증 대상이 아니다.

```text
ghcr.io/<owner>/<repository>/api:<commit-sha>
ghcr.io/<owner>/<repository>/batch:<commit-sha>
ghcr.io/<owner>/<repository>/web:<commit-sha>
```

`7. Docker image build` job summary(같은 값이 그 job의 `Record Docker artifact provenance` step 로그에도 있다)의
run ID, commit과 `artifact ID`를 함께 확인해 artifact 이름, image tag와 OCI revision이 같은
commit을 가리키는지 대조한다. operator는 검증된 archive를 확보해 load하고 host에서만 사용할 수 있는 registry
credential로 선택한 registry에 같은 SHA tag를 publish한다. 같은 commit의 compose와 `docker/deploy.sh`로 구성한
operator-owned 배포 bundle을 host에 배치한다. 서버에서 `git pull`, Gradle/npm build, mutable `latest` tag 사용을 금지한다.

실제 ReleaseCandidate는 green Quality Gate 중 정확히 `event=push`, `branch=dev`인 merged `dev` push run만 허용한다.
pull_request artifact는 배포 후보가 아니다. PR artifact는 변경 검토를 위한 review evidence로만 사용한다.

### Quality Gate Docker 재실행과 cache 복구

**rerun 창.** `docker-image-part-*`는 1일 보존이다. 원 run 뒤 1일이 지나 실패한 job만 다시 돌리면
`7. Docker image build`의 part 검사가 실패하므로 "Re-run all jobs"로 part부터 다시 만든다. 조립 job이 merge에 성공해
part가 `delete-merged`로 지워진 뒤 실패했다면 1일 안이어도 "Re-run all jobs"가 필요하다.

merge step은 `overwrite`를 쓰지 않는다. 그래서 앞선 attempt가 이미 `docker-images-<sha>`를 만든 run에서 "Re-run all
jobs"를 하면 `7. Docker image build`의 merge가 같은 이름의 artifact가 있다는 이유로 실패할 수 있다. 이때는 같은 run을
다시 돌리지 말고 새 commit(변경이 없으면 `git commit --allow-empty`)을 push해 새 run을 만든다.

**BlobNotFound 수동 복구.** 증상은 `7a. Docker image (<component>)` leg가 gha cache import 중 `BlobNotFound`/404로
실패하는 것이다. 원인은 GitHub의 7일 미사용 만료나 한도 초과 LRU 축출이 blob을 지우고 index는 남긴 것이며, 같은 job을
다시 돌려도 회복되지 않는다. 절차는 다음과 같다.

1. 실패한 leg의 scope(`api`·`batch`·`web`)를 확인한다.
2. dev ref의 `index-*` entry 중 key에 실패한 scope 이름(`api`·`batch`·`web`)이 들어 있는 것만 삭제한다. scope를
   특정할 수 없으면 dev `index-*` 전부를 삭제한다.

   ```bash
   gh cache list --ref refs/heads/dev --key index- --limit 100 --json id,key
   gh cache delete <id>
   ```

3. 실패한 job을 다시 실행한다(cache 없이 build한다).
4. 다음 dev push의 cache export가 index와 blob을 다시 쓴다.

일정 cleanup `Actions cache stale cleanup`(`.github/workflows/actions-cache-stale-cleanup.yml`)은 dev `gradle-*`만
지우고 buildkit cache는 지우지 않는다. PR 종료 cleanup `Actions cache PR cleanup`
(`.github/workflows/actions-cache-pr-cleanup.yml`)은 닫힌 PR merge ref의 cache만 지운다.

### apps/web 의존성 갱신 (Dependabot)

Quality Gate 6번 잡의 `npm audit`은 실시간 advisory DB를 조회하므로 lockfile이 그대로여도 새 advisory로 실패한다.
이를 줄이려고 `.github/dependabot.yml`이 `apps/web`(npm) 갱신 PR을 `dev` 대상으로 만든다(#98).

- **선택 근거.** Dependabot은 GitHub 내장이라 앱 설치나 외부 권한이 필요 없고, 보안 업데이트와 같은 설정을 쓴다.
  Renovate는 그룹·스케줄 표현력이 더 크지만 GitHub App 설치와 별도 설정 정본이 필요하고, web 한 패키지에는 과하다.
- **주기와 묶음.** 매주 월요일 09:00 KST, 열린 PR은 최대 5개다. `next`·`eslint-config-next`는 `next` 그룹으로 함께
  올라간다(major 포함). 나머지 minor·patch는 `web-minor-patch` 한 PR로, major는 패키지별 PR로 온다. `@types/node`
  major는 Node 런타임(24)을 올릴 때 함께 올리므로 제외했다(아래 "Node 런타임 major 갱신").
- **보안 업데이트.** 저장소 설정의 Dependabot alerts와 security updates가 켜져 있어야 한다. 보안 PR은 `web-security`
  그룹으로 묶이며 version update 주기와 무관하게 바로 열린다.
- **누가·언제 머지하나.** owner가 주 1회(월요일 PR 생성 뒤) 검토한다. 보안 PR은 받은 날 처리한다. Quality Gate 전체
  통과가 머지 조건이며, 실패한 갱신 PR은 고치거나 닫는다. major PR은 release note를 확인한 뒤 머지한다.
- **next 버전 불일치.** `ci/quality-gate-contract-test.sh`가 `next`와 `eslint-config-next`의 버전이 다르면 1번 잡을
  실패시킨다. 보안 PR이 `next`만 올린 경우 같은 PR 브랜치에서 `npm --prefix apps/web install eslint-config-next@<같은 버전>
  --save-exact`로 맞춘다.
- **Node 런타임 major 갱신.** `apps/web`의 Node major는 다음 다섯 곳이 같아야 하며 한 PR에서 함께 바꾼다. CI 6번 잡
  `actions/setup-node`의 `node-version`, `apps/web/Dockerfile` builder·runtime 두 stage의 `node:<major>-alpine@sha256:<digest>`,
  `apps/web/package.json`의 `engines.node`와 `@types/node`, 루트 `README.md`의 사전 요구사항이다. 앞의 네 곳은
  `ci/quality-gate-contract-test.sh`가 major 일치와 digest 고정을 검사해 1번 잡을 실패시킨다(#118). digest는
  `docker buildx imagetools inspect node:<major>-alpine`의 `Digest`로 정하고, 그 이미지 안에서 `npm ci --include=optional`·lint·
  test·build를 다시 돌린다. `engines`는 `engine-strict`가 꺼져 있어 맞지 않는 Node에서 경고만 낸다. 현재는 Node 24
  (`^24.15.0`, 2028-04 EOL)다. Node 20에서 jsdom 30이 `undici` 오류로 실패한 #114가 전환 계기였다.
- **overrides 정책.** `apps/web/package.json`에는 `overrides`를 두지 않는다. #97에서 14개를 모두 제거했고, 항목별 판정은
  [#97 설계](../work/issue-97-web-npm-overrides/design.md) §3에 있다. override는 소비자가 선언한 범위와 상관없이 버전을
  강제하고 Dependabot이 갱신하지 않는다. 그래서 upstream이 고친 뒤에도 남고 major 상향을 막는다.
  - audit high 이상이 생기면 보안 PR이나 `npm --prefix apps/web audit fix`(force 없이)를 먼저 쓴다. 2026-11-07 lockfile
    기준 npm 10.8.2에서 크래시 없이 동작했다(#97). #82에서는 같은 버전으로 `edgesOut` 크래시가 났으므로, 크래시가 다시
    나면 아래 override 분기로 간다.
  - 둘 다로 해소되지 않을 때만 override를 넣는다. override 범위는 그 패키지를 쓰는 모든 소비자의 선언 범위 안이어야
    한다. 범위 밖이면 소비자 패키지 상향을 먼저 검토한다.
  - override를 넣는 PR은 아래 표에 행을 추가하고, 빼는 PR은 행을 지운다. 표가 비어 있으면 `overrides`도 없어야 한다.
  - high 미만 advisory는 override로 강제하지 않고 상위 갱신을 기다린다. Dependabot alert는 dismiss하지 않는다.

  | 패키지 | override 범위 | 근거 advisory (GHSA) | 소비자와 선언 범위 | 제거 조건 | 도입 PR |
  |---|---|---|---|---|---|

  현재 등록된 override는 없다.
- **범위 밖.** Gradle 의존성은 dependency verification 계약 때문에 자동 갱신하지 않는다. 갱신 PR이 남긴 Actions cache는
  PR이 닫힐 때 `Actions cache PR cleanup`이 지운다.

## Host secret source

runtime 값은 operator가 관리하는 `host secret source`에서 배포 직전에 환경변수로 주입한다. 저장소, Quality Gate
artifact, image 또는 배포 bundle에는 값을 기록하지 않는다. 구체적인 host 보관 수단은 환경 owner가 선택하며 Phase -1은
새 secret manager를 요구하거나 구성하지 않는다.

- registry: host-local `REGISTRY_USERNAME`, `REGISTRY_TOKEN`
- DB/Redis: `MYSQL_ROOT_PASSWORD`, `MYSQL_USER`, `MYSQL_PWD`, `REDIS_PASSWORD`
- 인증: `JWT_SECRET_KEY`, `JWT_ISSUER`, `JWT_AUDIENCE`, token expiry/clock skew,
  `AUTH_REFRESH_HMAC_KEY`, `AUTH_CORS_ALLOWED_ORIGINS`
- 외부 연동: `EXCHANGE_RATE_API_KEY`(Twelve Data API key), 필요 시 exchange/SMTP/Slack credential

기능 flag인 `NOTIFICATION_EMAIL_ENABLED`, 일회성 승인인 `MIGRATION_V12_ALLOW_EMPTY`도 같은 host source에서
주입한다. V12 승인은 해당 배포가 끝나면 즉시 `false`로 되돌린다.
GitHub Actions에는 production 또는 exchange credential을 제공하지 않는다. host SSH와 runtime secret 전달은
Actions의 책임이 아니다.

### 거래 준비 owner 허가 목록

`TRADE_PREPARATION_OWNER_EMAILS`는 거래 준비 계획을 만들 수 있는 회원의 이메일 허가 목록이며 쉼표로
구분한다. 값은 `member.email`에 **저장된 표기와 정확히 일치**해야 한다.

`member` 테이블은 `utf8mb4_unicode_ci` collation이라 `uk_member_email`도 case-insensitive다. 따라서
대소문자만 다른 두 회원은 **존재할 수 없다** — 두 번째 가입을 unique index가 거절한다. 그러나 MySQL은
입력 표기를 그대로 저장하고 허가 목록 비교는 정확 일치다. 그래서 `Owner@example.com`으로 가입한 회원은
**로그인은 되지만**(조회가 case-insensitive) 허가 목록에 `owner@example.com`이 들어 있으면 영구히
거절당한다. 가입 시 저장된 표기 그대로 넣어라.

```bash
TRADE_PREPARATION_OWNER_EMAILS=owner@example.com
```

**비어 있으면 아무도 계획을 만들 수 없다.** 이는 의도된 fail-closed 기본값이다. 회원 가입이 공개
endpoint이므로 "설정하지 않았으니 전원 허용"으로 두면 가입한 누구나 자동매매 준비 계획을 만들 수 있다.
V1은 단일 owner 시스템이며 근거는 [design.md D10](../work/private-live-autotrader-trade-preparation/design.md)과
[dod.md AC12](../work/private-live-autotrader-trade-preparation/dod.md)다.

증상과 대응:

| 증상 | 확인 |
|---|---|
| 로그인은 되는데 `POST /api/v1/trade-preparations`가 계속 404 | 이 변수가 주입됐는지부터 확인한다 |
| 변수는 주입됐는데 여전히 404 | `SELECT email FROM member`의 저장된 표기와 환경변수의 대소문자를 대조한다 |
| `POST /api/v1/trade-preparations/{id}/target`도 404 | 같은 원인이다. 두 endpoint가 같은 검사를 쓴다 |

설정 누락과 "그 회원이 owner가 아님"은 **응답이 같다.** 404 + `TRADE_PREPARATION_NOT_FOUND`이며 이는
계획의 존재를 노출하지 않기 위한 설계다(D10). 그래서 응답만으로는 둘을 구분할 수 없고 주입된 환경변수를
직접 확인해야 한다. 조회·무효화·refresh는 이 검사를 받지 않으므로 그쪽이 200이라고 해서 허가 목록이
올바른 것은 아니다.

#### 확정 손익 장부 허가 목록

`GET /api/v1/account-pnl/*`(owner 전용 확정 손익 장부, #183)도 같은 fail-closed 규칙이다. 허가 목록은
`ACCOUNT_PNL_OWNER_EMAILS`이고 **지정하지 않으면 `TRADE_PREPARATION_OWNER_EMAILS`를 그대로 쓴다.** 저장된 표기와 정확히
일치해야 한다. `ACCOUNT_PNL_OWNER_EMAILS=` 처럼 빈 값으로 정의하면 `${A:${B:}}` 가 폴백하지 않아 전원 404 이므로 쓰지 않을 때는 줄을 지운다. 그리고 허가 밖·비어 있음은 404 `ACCOUNT_PNL_NOT_FOUND`, 토큰 없음은 401이다.

`ACCOUNT_PNL_SEED_KRW`는 수익률 계산용 시드(원)다. 비우면 수익률을 내지 않고, 0 이하이거나 숫자가 아니면 api 가
기동하지 않는다. 절차와 합계 정의는 [account-pnl-alert 런북](account-pnl-alert.md)의 "확정 손익 장부"를 따른다.

### 환율 제공자 (Twelve Data)

환율은 Twelve Data `/exchange_rate` 로 수집한다. env 이름은 기존 `EXCHANGE_RATE_*` 그대로이고 값만 바뀐다.

- 발급: twelvedata.com 에서 Basic(무료: 분당 8, 하루 800 크레딧) key 를 받아 `EXCHANGE_RATE_API_KEY` 로 주입한다.
- 인증은 `Authorization: apikey` 헤더라 key 가 URL·로그에 남지 않는다.
- 기본값: 수집 주기 5분(`EXCHANGE_RATE_FIXED_RATE`), `EXCHANGE_RATE_MAX_RETRIES` 1. 재시도는 5xx·연결 오류·timeout 만이고
  **429 는 재시도하지 않는다**(분당 한도는 같은 분 안 재시도가 또 429 이고, 일일 한도는 UTC 자정까지 회복되지 않는다. 다음 회차가 재시도다).
- 허용 공백은 30분(Domain 정책), Redis TTL 은 40분이다. 수집이 30분 넘게 성공하지 못하면 `STALE_FX` 로 드러난다.

크레딧 예산 (실패 요청도 크레딧을 쓴다고 가정):

- 최악 하루 호출 = `(86400 / fixedRate초 + 2) × (max-retries + 1)`. 기본값(300초, 1)은 `(288 + 2) × 2 = 580` 으로 800 이내다.
- `max-retries` 1 기준 **`EXCHANGE_RATE_FIXED_RATE` 를 4분 미만으로 줄이지 않는다**(800 초과).
- **key 하나에 batch 프로세스 하나**만 쓴다. 로컬 운영 batch 와 다른 배포가 같은 key 를 쓰면 예산이 두 배가 된다.
- 재기동마다 최대 4회 호출이 더해진다(기동 실행 1 + 주기 첫 tick 1, 각 재시도 포함).

기존 제공자에서 전환할 때 host env 또는 `~/.config/premium-spread/account-pnl.env` 에서 아래 override 가 남아 있으면 지운다.

- `EXCHANGE_RATE_ENDPOINT`(구 제공자 주소가 남아 있으면 Twelve Data 로 가지 않는다)
- `EXCHANGE_RATE_FIXED_RATE`, `EXCHANGE_RATE_MAX_RETRIES`
- `EXCHANGE_RATE_FIXED_RATE` 가 15분을 넘으면(`fixedRate × 2 ≤ 30분` 위반) batch 가 기동에 실패한다.

timeout 확인: `EXCHANGE_RATE_CONNECT_TIMEOUT`·`EXCHANGE_RATE_READ_TIMEOUT`·`EXCHANGE_RATE_MAX_RETRIES`·`EXCHANGE_RATE_MAX_BACKOFF` 를 바꾸면

```text
overallDeadline = (connect + read) × (max-retries + 1) + max-backoff × max-retries + 5s
overallDeadline < FX_JOB_TIMEOUT(기본 30s, batch.jobs.fx-ingestion) < FX_JOB_LEASE(기본 35s)
```

기본값은 17s < 30s < 35s 다. `FX_JOB_LEASE` 는 `FX_JOB_TIMEOUT` 보다 커야 한다.

주말(forex 휴장): Twelve Data 가 금요일 마감 값과 그 timestamp 를 계속 돌려준다고 가정한다.

| 소비자 | 주말 동작 |
|---|---|
| FX 수집 Job | 매 회차 성공. DB 는 같은 `observed_at` 행으로 수렴, 캐시는 5분마다 TTL 갱신 |
| Account PnL 모니터 | 수집 성공 시각 기준이라 신선하게 계산. 메일의 환율 관측 시각은 금요일 |
| Premium 실시간 계산 | 금요일 마감 환율로 계산 |
| api Tracking 확정 | 환율 관측이 35분을 넘어 확정 불가(`STALE_PREMIUM_SNAPSHOT`). 후속 과제 |

## 배포 순서

`docker/deploy.sh`는 다음 순서를 강제한다.

1. MySQL/Redis health 확인과 정확한 SHA image pull
2. 기존 Batch 중지
3. V12 destructive migration preflight
4. API 단독 교체·기동: API가 Flyway migration을 수행
5. API readiness 성공 확인
6. Batch 교체·기동 및 Batch readiness 확인
7. Web/Nginx 교체
8. loopback API/Batch readiness와 public Nginx/Web ingress smoke
9. 성공 SHA를 권한 0600의 `.deploy/last-successful.env`에 원자 기록

API migration 또는 readiness가 실패하면 Batch target image는 시작하지 않는다. 어느 smoke라도
실패하면 이전 성공 SHA의 API, Batch, Web image를 순서대로 재기동하고 readiness를 다시 확인한다.
롤백도 실패하면 자동 재시도를 반복하지 말고 container log와 DB migration 상태를 보존한 채
incident로 전환한다.

## Rollback 제약

자동 rollback은 application image rollback이며 DB down migration을 수행하지 않는다. 모든 forward
migration은 최소 한 배포 동안 이전 application image와 호환되어야 한다. 호환되지 않는 migration은
별도 expand/contract 배포로 나눈다. 첫 배포처럼 이전 성공 SHA가 없는 경우 자동 rollback이 불가능하므로
사전에 한 개 이상의 검증 image를 pull하고 state를 확립해야 한다.

V12 cutover/backfill 도중 검증이 실패한 경우 application image rollback으로 해결하지 않는다. traffic을 닫은
상태를 유지하고 검증된 전체 DB backup으로 복원한 뒤 Flyway history와 row/hash/합계를 다시 대조한다. V13/V14
적용 뒤 image rollback은 이전 image가 추가 column/table을 무시하는 호환 범위에서만 허용한다.

상태 확인:

```bash
cat /home/ec2-user/premium-spread/.deploy/last-successful.env
docker inspect --format '{{.Config.Image}} {{.State.Health.Status}}' \
  premium-spread-api premium-spread-batch
curl --fail http://127.0.0.1:9080/actuator/health/readiness
curl --fail http://127.0.0.1:9081/actuator/health/readiness
```

## Local monitoring

`docker/monitoring-compose.yml`의 Grafana `admin/admin` fallback은 `local` profile이며
`127.0.0.1:3000`에만 bind된다.

```bash
docker compose -f docker/monitoring-compose.yml --profile local up -d
```

운영 Grafana는 이 profile을 사용하지 않는다. 별도 운영 monitoring stack에서 admin credential을
secret manager로 주입하고 public ingress 인증·TLS를 구성한다.
