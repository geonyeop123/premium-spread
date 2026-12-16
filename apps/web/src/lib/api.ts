const API_BASE = process.env.NEXT_PUBLIC_API_URL || '/api/v1';
const ACCESS_TOKEN_STORAGE_KEY = 'premium-spread.access-token';

let accessToken: string | null = null;
let accessTokenHydrated = false;

/** 재시도를 걸지 않는 인증 입구 경로(design D2). 공개 GET 은 만료 토큰에도 401 을 내지 않아 넣지 않는다. */
const NO_RETRY_PATHS = new Set(['/auth/refresh', '/members/login', '/auth/logout', '/members/register']);
const REFRESH_LOCK_NAME = 'premium-spread.auth-refresh';

type RefreshOutcome = 'refreshed' | 'rejected' | 'stale';

let sessionEpoch = 0;
let refreshInFlight: Promise<RefreshOutcome> | null = null;
const sessionExpiredListeners = new Set<() => void>();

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

/**
 * 진행 중인 refresh 가 있으면 끝날 때까지 기다린다(결과 무관). 로그인 전에 부른다 — 늦게 도착한 refresh 응답의
 * Set-Cookie 가 새 로그인 cookie 를 이전 family 로 덮지 않게(design D10).
 */
export async function awaitPendingRefresh(): Promise<void> {
  if (!refreshInFlight) return;
  try {
    await refreshInFlight;
  } catch {
    // 결과는 원 요청 쪽이 처리한다. 여기서는 끝나기만 기다린다.
  }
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
  let refreshed: { accessToken: string };
  try {
    refreshed = await withRefreshLock(() =>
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
  return 'refreshed';
}

/**
 * refresh cookie 는 탭끼리 공유한다. Web Locks 로 탭 간 refresh 를 줄 세워, 뒤 탭이 앞 탭 응답이 갱신한 cookie 로
 * 회전하게 한다(design D11). 지원하지 않는 환경은 탭 안 single-flight 만 한다.
 */
function withRefreshLock<T>(task: () => Promise<T>): Promise<T> {
  const locks = typeof navigator === 'undefined' ? undefined : navigator.locks;
  if (!locks) return task();
  return locks.request(REFRESH_LOCK_NAME, task) as Promise<T>;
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
