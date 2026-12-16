/**
 * 서버 시각 추정(#223 design D1). 응답 `Date` 헤더로 `서버 시각 − PC 시각` 을 기록해 두고, 신선도처럼 PC 시계가 어긋나면
 * 틀리는 판정에 `serverNow()` 를 쓴다. `Date` 는 초 단위로 잘려 최대 1초 낮게 잡힌다(D2).
 * `Date` 는 CORS 노출 헤더가 아니라 같은 출처(`/api` rewrite) 응답에서만 읽힌다. `NEXT_PUBLIC_API_URL` 을 다른 출처로
 * 두면 서버가 `Access-Control-Expose-Headers: Date` 를 내야 하고, 없으면 브라우저 시계로 돌아간다.
 */
let offsetMs = 0;

/**
 * 응답 하나로 차이를 갱신한다. `Date` 가 없거나 읽히지 않으면 브라우저 시계(차이 0)로 돌아간다.
 * 304 와 캐시가 낸 응답(`Age` 헤더)은 `Date` 가 지금이 아니라 원 응답 시각이라 차이를 그대로 둔다.
 */
export function recordServerDate(res: Pick<Response, 'status' | 'headers'>, receivedAt = Date.now()): void {
  if (res.status === 304 || res.headers.has('Age')) return;
  const serverTime = Date.parse(res.headers.get('Date') ?? '');
  offsetMs = Number.isNaN(serverTime) ? 0 : serverTime - receivedAt;
}

/** 서버 기준 현재 시각(epoch ms). 아직 응답이 없으면 브라우저 시계다. */
export function serverNow(): number {
  return Date.now() + offsetMs;
}

/** 테스트용 — 기록을 지운다. */
export function resetServerClock(): void {
  offsetMs = 0;
}
