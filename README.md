# Premium Spread

한국과 해외 거래소 간 암호화폐 가격 차이(프리미엄)를 실시간 모니터링하고 헤지 기반 트레이딩을 지원하는 시스템입니다.

## 개요

암호화폐는 동일한 자산임에도 한국 거래소와 해외 거래소 간 가격 차이가 발생합니다. 이 가격 차이(프리미엄)를 활용하여 차익을 추구하는 헤지 기반 트레이딩 모델을 제공합니다.

- **한국 거래소**: BTC 현물 매수 (Long)
- **해외 거래소**: BTC 선물 매도 (Short)
- **결과**: 가격 방향성 중립(Delta Neutral) + 프리미엄 변화에 따른 수익 실현

## 기술 스택

| 영역 | 기술 |
|------|------|
| Backend | Kotlin 2.0, Java 21, Spring Boot 3.5.16 |
| Frontend | Next.js 16, React 19, shadcn/ui, TradingView Lightweight Charts |
| Database | MySQL 8 |
| Cache | Redis 7 + Redisson (Master-Replica) |
| Infra | Docker Compose, Nginx (리버스 프록시 + SSL) |
| Build | Gradle 멀티모듈 |
| Testing | JUnit 5, AssertJ, MockK, Testcontainers |
| CI/CD | GitHub Actions |

## 프로젝트 구조

```text
premium-spread/
├── apps/
│   ├── api/          # REST API 서버 (Port 8080)
│   ├── batch/        # 배치 스케줄러 (Port 8081)
│   └── web/          # Next.js 프론트엔드 (Port 3000)
├── modules/
│   ├── jpa/          # JPA 공통 설정, BaseEntity
│   └── redis/        # Redis, Redisson 분산 락
├── supports/
│   ├── logging/      # 구조화 로깅, 민감정보 마스킹
│   ├── monitoring/   # Micrometer 메트릭, 헬스체크
│   └── email/        # JavaMail 기반 이메일 발송 (Gmail SMTP)
└── docker/
    ├── infra-compose.yml   # MySQL, Redis (인프라)
    ├── app-compose.yml     # API + Batch + Web + Nginx (전체)
    ├── api-compose.yml     # API 단독 배포
    ├── batch-compose.yml   # Batch 단독 배포
    └── web-compose.yml     # Web + Nginx 단독 배포
```

### API 서버 레이어 아키텍처

```text
interfaces/api/   → Controller, Request/Response DTO
application/      → Facade, Criteria/Result DTO
domain/           → Service, Command, Entity, Repository(interface)
infrastructure/   → RepositoryImpl (Cache→DB fallback)
```

## 핵심 기능

### 1. 프리미엄 계산

```
premium = ((koreaPrice - foreignPrice × fxRate) / (foreignPrice × fxRate)) × 100
```

| 항목 | 설명 |
|------|------|
| `koreaPrice` | 한국 거래소 현물 가격 (KRW) — 빗썸 |
| `foreignPrice` | 해외 거래소 선물 가격 (USD/USDT) — 바이낸스 |
| `fxRate` | 원/달러 환율 (USD/KRW) |

### 2. 실시간 데이터 수집 및 집계 (Batch)

| 데이터 | 주기 | 소스/처리 |
|--------|------|-----------|
| 한국 시세 | 1초 | 빗썸 API → Redis |
| 해외 시세 | 1초 | 바이낸스 API → Redis |
| 환율 | 5분 | Twelve Data → Redis + DB |
| 프리미엄 | 1초 | 계산 → Redis |
| 프리미엄/티커 집계 | 1분/1시간/1일 | Redis ZSet 집계 → DB |

### 3. 포지션 기록 (수동 추적)

- **진입 (Open)**: 프리미엄 매수 상태 기록
- **청산 (Close)**: 손익 확정
- **PnL 계산**: 진입 프리미엄과 현재 프리미엄 차이로 손익 산출

### 4. 대시보드 (Web)

- 실시간 프리미엄 현황
- 프리미엄 차트 (1분/1시간/1일 인터벌)
- 포지션 기록 (기록/종료/이력) — **실제 주문을 생성하지 않는다.** 다른 곳에서 체결한 포지션을
  손으로 적어 두고 gross 손익을 보는 추적 record 다
- 회원 인증 (세션 기반)

## 시작하기

### 사전 요구사항

- JDK 21
- Node.js 24 (apps/web, ^24.15.0)
- Docker & Docker Compose

### 로컬 개발 환경

```bash
# 1. 인프라 실행
docker compose -f docker/infra-compose.yml up -d

# 2. 백엔드 실행 — Flyway 는 api 만 실행하므로 api 가 ready 가 된 뒤 batch 를 띄운다
SPRING_PROFILES_ACTIVE=local ./gradlew :apps:api:bootRun &
until curl -sf localhost:9080/actuator/health/readiness > /dev/null; do sleep 2; done
SPRING_PROFILES_ACTIVE=local ./gradlew :apps:batch:bootRun &

# 3. 프론트엔드 실행
cd apps/web && npm install && npm run dev
```

- schema 정본은 Flyway migration이다. local 프로필도 Hibernate `ddl-auto: validate`라서 기동이 테이블을 만들거나 지우지 않는다.
- batch는 Flyway를 실행하지 않는다. 빈 DB나 새 migration이 대기 중인 DB에서 batch를 api보다 먼저 띄우면 schema 검증에서 실패한다.
- 빈 DB에서 처음 기동할 때만 V12 안전장치가 막는다. 그 한 번은 `MIGRATION_V12_ALLOW_EMPTY=true`를 붙여 api를 띄운다([v12-migration](docs/runbooks/v12-migration.md)).
- 이전에는 local 프로필이 `create-drop`이었다. 그 설정으로 띄운 적이 있는 로컬 DB는 entity 테이블이 Hibernate DDL로 다시 만들어져 Flyway 제약·index가 빠져 있을 수 있다. 이런 DB는 MySQL volume을 지우고 다시 만든다(`docker compose -f docker/infra-compose.yml down -v`, Redis 데이터도 함께 지워진다).

### Docker 배포

```bash
# 인프라 실행
docker compose -f docker/infra-compose.yml up -d

# 전체 배포
docker compose -f docker/app-compose.yml up -d --build

# 서비스별 개별 배포
docker compose -f docker/api-compose.yml up -d --build
docker compose -f docker/batch-compose.yml up -d --build
docker compose -f docker/web-compose.yml up -d --build
```

### 테스트

```bash
./gradlew test                           # 단위 테스트
./gradlew :apps:api:integrationTest      # 통합 테스트 (Docker 필요)
```

## API 엔드포인트

### 프리미엄

| Method | Path | 설명 |
|--------|------|------|
| POST | `/api/v1/premiums/calculate/{symbol}` | 프리미엄 계산 |
| GET | `/api/v1/premiums/current/{symbol}` | 현재 프리미엄 조회 |
| GET | `/api/v1/premiums/history/{symbol}` | 기간별 프리미엄 조회 |
| GET | `/api/v1/premiums/aggregation/{symbol}` | 프리미엄 집계 조회 (1m/1h/1d) |

### 포지션 기록 (추적)

실제 주문을 내지 않는다. 손익은 수수료·펀딩비·슬리피지·환전 스프레드가 빠진 gross 다.


| Method | Path | 설명 |
|--------|------|------|
| POST | `/api/v1/trackings` | 입력값으로 기록 |
| POST | `/api/v1/trackings/from-market` | 현재 시세로 기록 |
| GET | `/api/v1/trackings` | 추적 중 목록 |
| GET | `/api/v1/trackings/summary` | 개수 요약 |
| GET | `/api/v1/trackings/archived` | 종료된 기록 |
| GET | `/api/v1/trackings/{id}` | 단건 조회 |
| GET | `/api/v1/trackings/{id}/gross-pnl` | gross 손익 |
| POST | `/api/v1/trackings/{id}/archive` | 추적 종료 + 청산 스냅샷 확정 |

### 회원 / 인증

| Method | Path | 설명 |
|--------|------|------|
| POST | `/api/v1/members/register` | 회원 가입 |
| POST | `/api/v1/members/login` | 로그인 (세션) |
| POST | `/api/v1/members/logout` | 로그아웃 |
| GET | `/api/v1/members/me` | 내 정보 조회 |

### 티커

| Method | Path | 설명 |
|--------|------|------|
| POST | `/api/v1/tickers` | 티커 등록 |

### 알림 구독

회원이 (심볼, 방향, 임계값) 조합으로 프리미엄 알림을 구독한다. 배치(`PremiumRealtimeJob`)가 프리미엄 갱신 후 이벤트를 발행하면 비동기 리스너가 활성 구독을 매칭해 회원 이메일로 발송한다. 동일 구독은 60분 Redis cooldown.

| Method | Path | 설명 |
|--------|------|------|
| POST | `/api/v1/notifications/subscriptions` | 구독 생성 (symbol, ABOVE/BELOW, threshold) |
| GET | `/api/v1/notifications/subscriptions` | 내 구독 목록 |
| GET | `/api/v1/notifications/subscriptions/{id}` | 구독 상세 |
| PATCH | `/api/v1/notifications/subscriptions/{id}` | status/direction/threshold 수정 |
| DELETE | `/api/v1/notifications/subscriptions/{id}` | 구독 삭제 (soft delete) |

### 확정 손익 장부 (owner 전용)

허가 목록(`ACCOUNT_PNL_OWNER_EMAILS`)에 든 회원만 조회한다. 비로그인 401, 그 밖은 404이고 목록이 비면 아무도 허가하지 않는다.

| Method | Path | 설명 |
|--------|------|------|
| GET | `/api/v1/account-pnl/episodes` | 확정 손익 건 목록 (`[from,to)`, keyset 커서) |
| GET | `/api/v1/account-pnl/summary` | 누적·월별(KST)·곡선·시드 대비 수익률 요약 |

## 손익 구조

- **프리미엄 하락** → 이익
- **프리미엄 상승** → 손실

> 가격 자체의 상승/하락은 현물(Long) ↔ 선물(Short) 구조로 상쇄됨

## 문서

| 문서 | 설명 |
|------|------|
| [Architecture Design](.ai/architecture/ARCHITECTURE_DESIGN.md) | 시스템 아키텍처, 데이터 흐름, Redis 설계 |
| [Development Guide](.ai/instructions.md) | 개발 지침, 코딩 컨벤션 |
| [Project Status](.ai/PROJECT_STATUS.md) | 현재 진행 상황, TODO |

## 라이선스

Private Project
