import { recordServerDate } from './serverClock';

const API_BASE = process.env.NEXT_PUBLIC_API_URL || '/api/v1';
const ACCESS_TOKEN_STORAGE_KEY = 'premium-spread.access-token';

let accessToken: string | null = null;
let accessTokenHydrated = false;

/** 재시도를 걸지 않는 인증 입구 경로(design D2). 공개 GET 은 만료 토큰에도 401 을 내지 않아 넣지 않는다. */
const NO_RETRY_PATHS = new Set(['/auth/refresh', '/members/login', '/auth/logout', '/members/register']);
const SESSION_LOCK_NAME = 'premium-spread.auth-refresh';

type RefreshOutcome = 'refreshed' | 'rejected' | 'stale' | 'switched';

let sessionEpoch = 0;
let refreshInFlight: Promise<RefreshOutcome> | null = null;
let sessionQueue: Promise<unknown> = Promise.resolve();
const sessionExpiredListeners = new Set<() => void>();
const sessionChangedListeners = new Set<() => void>();

function storage(): Storage | null {
  return typeof window === 'undefined' ? null : window.sessionStorage;
}

export function getAccessToken(): string | null {
  if (!accessTokenHydrated) {
    try {
      accessToken = storage()?.getItem(ACCESS_TOKEN_STORAGE_KEY) ?? null;
    } catch {
      accessToken = null;
    }
    accessTokenHydrated = true;
  }
  return accessToken;
}

export function setAccessToken(token: string | null): void {
  // 로그인·로그아웃처럼 바깥에서 세션을 바꾸면 epoch 를 올린다. 그 전에 시작한 refresh 결과는 버린다(design D8).
  sessionEpoch += 1;
  storeAccessToken(token);
}

function storeAccessToken(token: string | null): void {
  accessToken = token;
  accessTokenHydrated = true;

  try {
    const tokenStorage = storage();
    if (token) {
      tokenStorage?.setItem(ACCESS_TOKEN_STORAGE_KEY, token);
    } else {
      tokenStorage?.removeItem(ACCESS_TOKEN_STORAGE_KEY);
    }
  } catch {
    // 메모리 토큰은 유지하여 storage 접근이 제한된 환경에서도 현재 탭 인증을 보존한다.
  }
}

/** refresh 가 거절돼 세션이 끝났을 때 부른다(design D6). 반환값으로 구독을 해제한다. */
export function onSessionExpired(listener: () => void): () => void {
  sessionExpiredListeners.add(listener);
  return () => {
    sessionExpiredListeners.delete(listener);
  };
}

/** 다른 탭의 로그인으로 refresh cookie 가 다른 회원 것이 됐을 때 부른다(design D12). 반환값으로 구독을 해제한다. */
export function onSessionChanged(listener: () => void): () => void {
  sessionChangedListeners.add(listener);
  return () => {
    sessionChangedListeners.delete(listener);
  };
}

/**
 * refresh·로그인·로그아웃처럼 refresh cookie 를 바꾸는 요청을 한 줄로 세운다. 탭 안에서는 순서 큐로, 탭 사이에서는
 * Web Locks 로 — 늦게 도착한 응답의 Set-Cookie 가 다른 응답의 cookie 를 덮지 않게(design D10·D11). Web Locks 가 없으면
 * 탭 안 순서만 지킨다. 락은 재진입되지 않으므로 task 안에서는 재시도 제외 경로(D2)만 보낸다.
 */
export function withSessionLock<T>(task: () => Promise<T>): Promise<T> {
  const run = () => {
    const locks = typeof navigator === 'undefined' ? undefined : navigator.locks;
    return locks ? (locks.request(SESSION_LOCK_NAME, task) as Promise<T>) : task();
  };
  const result = sessionQueue.then(run);
  sessionQueue = result.catch(() => undefined);
  return result;
}

export async function apiClient<T>(
  path: string,
  options?: RequestInit,
): Promise<T> {
  const callerSetAuthorization = new Headers(options?.headers).has('Authorization');
  const sentToken = getAccessToken();
  try {
    return await send<T>(path, options, sentToken);
  } catch (error) {
    if (
      !(error instanceof ApiError) ||
      error.status !== 401 ||
      callerSetAuthorization ||
      NO_RETRY_PATHS.has(path.split('?')[0])
    ) {
      throw error;
    }

    // 이 요청이 나간 뒤 다른 요청의 refresh 가 이미 토큰을 바꿨으면 또 refresh 하지 않는다(design D4).
    if (getAccessToken() === sentToken) {
      const outcome = await refreshAccessToken();
      if (outcome !== 'refreshed') throw error;
    } else if (isOtherMember(sentToken, getAccessToken())) {
      // 그 사이 다른 회원 토큰으로 바뀌었으면 이 요청을 그 회원으로 대신 보내지 않는다(design D12).
      throw error;
    }
    return send<T>(path, options, getAccessToken());
  }
}

/** refresh 를 한 번만 진행한다. 겹친 호출은 같은 결과를 기다린다(design D3). */
function refreshAccessToken(): Promise<RefreshOutcome> {
  if (refreshInFlight) return refreshInFlight;

  const refresh = runRefresh();
  refreshInFlight = refresh;
  const clear = () => {
    if (refreshInFlight === refresh) refreshInFlight = null;
  };
  refresh.then(clear, clear);
  return refresh;
}

async function runRefresh(): Promise<RefreshOutcome> {
  const startedEpoch = sessionEpoch;
  const previousToken = getAccessToken();
  let refreshed: { accessToken: string };
  try {
    refreshed = await withSessionLock(() =>
      send<{ accessToken: string }>('/auth/refresh', { method: 'POST' }, getAccessToken()),
    );
  } catch (error) {
    if (sessionEpoch !== startedEpoch) return 'stale';
    // 4xx 는 같은 refresh token 으로 회복되지 않는다 — 세션을 끝낸다. 네트워크 오류·5xx 는 토큰을 남긴다(design D5).
    if (error instanceof ApiError && error.status >= 400 && error.status < 500) {
      storeAccessToken(null);
      sessionExpiredListeners.forEach((listener) => listener());
      return 'rejected';
    }
    throw error;
  }
  if (sessionEpoch !== startedEpoch) return 'stale';
  storeAccessToken(refreshed.accessToken);
  // 다른 회원 토큰이면 원 요청을 그 회원으로 다시 보내지 않는다. 화면이 사용자 정보를 다시 맞추게 알린다(design D12).
  if (isOtherMember(previousToken, refreshed.accessToken)) {
    sessionChangedListeners.forEach((listener) => listener());
    return 'switched';
  }
  return 'refreshed';
}

/**
 * 두 토큰의 memberId 를 모두 읽을 수 있고 서로 다를 때만 true. 한쪽이라도 읽지 못하면 false(재요청을 막지 않는다).
 * 화면이 다른 회원으로 요청하지 않게 하는 비교에만 쓴다. 서명을 검증하지 않으므로 인증·권한 판단에 쓰지 않는다.
 */
function isOtherMember(a: string | null, b: string | null): boolean {
  const left = memberIdOf(a);
  const right = memberIdOf(b);
  return left !== null && right !== null && left !== right;
}

/** access token(JWT) payload 의 memberId. JWT 가 아니거나 읽지 못하면 null — 비교하지 않는다. */
function memberIdOf(token: string | null): string | null {
  const payload = token?.split('.')[1];
  if (!payload) return null;
  try {
    const claims = JSON.parse(atob(payload.replace(/-/g, '+').replace(/_/g, '/')));
    return claims?.memberId == null ? null : String(claims.memberId);
  } catch {
    return null;
  }
}

async function send<T>(path: string, options: RequestInit | undefined, token: string | null): Promise<T> {
  const headers = new Headers(options?.headers);
  if (!headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json');
  }

  if (token && !headers.has('Authorization')) {
    headers.set('Authorization', `Bearer ${token}`);
  }

  const res = await fetch(`${API_BASE}${path}`, {
    ...options,
    credentials: 'include',
    headers,
  });
  recordServerDate(res);

  const responseText = res.status === 204 ? '' : await res.text();
  if (!res.ok) {
    const error = parseJson(responseText);
    throw new ApiError(
      res.status,
      typeof error?.code === 'string' ? error.code : 'HTTP_ERROR',
      typeof error?.message === 'string' ? error.message : res.statusText,
    );
  }

  if (!responseText.trim()) {
    return undefined as T;
  }
  return JSON.parse(responseText) as T;
}

function parseJson(text: string): Record<string, unknown> | null {
  if (!text.trim()) return null;

  try {
    const parsed: unknown = JSON.parse(text);
    return typeof parsed === 'object' && parsed !== null
      ? (parsed as Record<string, unknown>)
      : null;
  } catch {
    return null;
  }
}

export class ApiError extends Error {
  constructor(
    public status: number,
    public code: string,
    message: string,
  ) {
    super(message);
  }
}
