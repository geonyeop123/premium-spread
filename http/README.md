# HTTP 샘플 작성 가이드

## 파일 위치

```text
http/
├── http-client.env.json   # 환경 변수 정의
└── api/
    ├── account-pnl.http          # 확정 손익 장부 API (owner 전용)
    ├── auth.http                 # 인증(refresh/logout) API
    ├── members.http              # 회원 API
    ├── notification.http         # 알림 구독 API
    ├── premiums.http             # Premium API
    ├── tickers.http              # Ticker API
    └── trade-preparations.http   # 거래 준비 API (주문 제출 아님)
```

## API 추가 시 필수 작업

새로운 Controller 생성 시:

1. `http/api/{도메인}.http` 파일 생성
2. 모든 endpoint에 대한 요청 샘플 작성

기존 Controller에 endpoint 추가 시:

1. 해당 `http/api/{도메인}.http` 파일에 요청 추가

## HTTP 파일 작성 형식

```http
### {API 설명}
{METHOD} {{commerce-api}}/api/v1/{path}
Content-Type: application/json  # POST/PUT 요청 시 필수

{
  "field": "value"  # RequestBody 있을 경우
}
```

## 예시

```http
### 알림 구독 생성
POST {{premium-api}}/api/v1/notifications/subscriptions
Content-Type: application/json
Authorization: Bearer {{accessToken}}

{
  "symbol": "BTC",
  "direction": "ABOVE",
  "threshold": 5.00
}

### 회원 정보 조회
GET {{premium-api}}/api/v1/members/me
Authorization: Bearer {{accessToken}}
```
