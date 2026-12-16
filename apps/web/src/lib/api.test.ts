import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';

type ApiModule = typeof import('./api');

const TOKEN_KEY = 'premium-spread.access-token';

function json(status: number, body?: unknown): Response {
  return new Response(body === undefined ? null : JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

const unauthorized = () => json(401, { code: 'UNAUTHORIZED', message: '로그인이 필요합니다.' });

function deferred<T>() {
  let resolve!: (v: T) => void;
  let reject!: (e: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

type Call = { url: string; method: string; auth: string | null };

/** 요청을 기록하고, handler 가 경로·메서드·토큰으로 응답을 정한다. */
function stubFetch(handler: (call: Call) => Response | Promise<Response>) {
  const calls: Call[] = [];
  const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const headers = new Headers(init?.headers);
    const call = { url: String(input), method: init?.method ?? 'GET', auth: headers.get('Authorization') };
    calls.push(call);
    return handler(call);
  });
  vi.stubGlobal('fetch', fetchMock);
  return calls;
}

const isRefresh = (c: Call) => c.url.endsWith('/auth/refresh');
const refreshCount = (calls: Call[]) => calls.filter(isRefresh).length;

let api: ApiModule;

beforeEach(async () => {
  window.sessionStorage.clear();
  vi.resetModules();
  api = await import('./api');
});

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('apiClient 401 재시도', () => {
  it('401 을 받으면 refresh 뒤 새 토큰으로 원 요청을 한 번 다시 보낸다', async () => {
    api.setAccessToken('old');
    const calls = stubFetch((c) => {
      if (isRefresh(c)) return json(200, { accessToken: 'new' });
      return c.auth === 'Bearer new' ? json(200, { value: 1 }) : unauthorized();
    });

    await expect(api.apiClient('/account-pnl/live')).resolves.toEqual({ value: 1 });

    expect(calls.map((c) => [c.method, c.url, c.auth])).toEqual([
      ['GET', '/api/v1/account-pnl/live', 'Bearer old'],
      ['POST', '/api/v1/auth/refresh', 'Bearer old'],
      ['GET', '/api/v1/account-pnl/live', 'Bearer new'],
    ]);
    expect(api.getAccessToken()).toBe('new');
    expect(window.sessionStorage.getItem(TOKEN_KEY)).toBe('new');
  });

  it('동시에 401 이 3건 나도 refresh 는 1회만 한다', async () => {
    api.setAccessToken('old');
    const refresh = deferred<Response>();
    const calls = stubFetch((c) => {
      if (isRefresh(c)) return refresh.promise;
      return c.auth === 'Bearer new' ? json(200, { path: c.url }) : unauthorized();
    });

    const results = Promise.all([
      api.apiClient('/account-pnl/live'),
      api.apiClient('/account-pnl/summary'),
      api.apiClient('/account-pnl/live/series'),
    ]);
    await vi.waitFor(() => expect(refreshCount(calls)).toBe(1));
    refresh.resolve(json(200, { accessToken: 'new' }));

    await expect(results).resolves.toEqual([
      { path: '/api/v1/account-pnl/live' },
      { path: '/api/v1/account-pnl/summary' },
      { path: '/api/v1/account-pnl/live/series' },
    ]);
    expect(refreshCount(calls)).toBe(1);
  });

  it('refresh 가 401 이면 토큰을 지우고 세션 만료를 알린다', async () => {
    api.setAccessToken('old');
    const expired = vi.fn();
    api.onSessionExpired(expired);
    stubFetch((c) => (isRefresh(c) ? json(401, { code: 'INVALID_REFRESH_TOKEN', message: 'x' }) : unauthorized()));

    const error = await api.apiClient('/account-pnl/live').catch((e: unknown) => e);

    expect(error).toBeInstanceOf(api.ApiError);
    expect((error as InstanceType<ApiModule['ApiError']>).status).toBe(401);
    expect(api.getAccessToken()).toBeNull();
    expect(window.sessionStorage.getItem(TOKEN_KEY)).toBeNull();
    expect(expired).toHaveBeenCalledTimes(1);
  });

  it.each(['/auth/refresh', '/members/login', '/auth/logout', '/members/register'])(
    '%s 요청의 401 은 재시도하지 않는다',
    async (path) => {
      api.setAccessToken('old');
      const calls = stubFetch(() => unauthorized());

      await expect(api.apiClient(path, { method: 'POST' })).rejects.toMatchObject({ status: 401 });
      expect(calls).toHaveLength(1);
    },
  );

  it('재요청도 401 이면 다시 refresh 하지 않는다', async () => {
    api.setAccessToken('old');
    const calls = stubFetch((c) => (isRefresh(c) ? json(200, { accessToken: 'new' }) : unauthorized()));

    await expect(api.apiClient('/account-pnl/live')).rejects.toMatchObject({ status: 401 });
    expect(refreshCount(calls)).toBe(1);
    expect(calls).toHaveLength(3);
  });

  it.each([
    ['500', () => json(500, { code: 'INTERNAL', message: 'x' }), { status: 500 }],
    ['네트워크 오류', () => Promise.reject(new TypeError('Failed to fetch')), { message: 'Failed to fetch' }],
  ] as const)('refresh 가 일시 장애면 토큰을 유지한다 (%s)', async (_, refreshResponse, expected) => {
    api.setAccessToken('old');
    const expired = vi.fn();
    api.onSessionExpired(expired);
    stubFetch((c) => (isRefresh(c) ? refreshResponse() : unauthorized()));

    await expect(api.apiClient('/account-pnl/live')).rejects.toMatchObject(expected);
    expect(api.getAccessToken()).toBe('old');
    expect(window.sessionStorage.getItem(TOKEN_KEY)).toBe('old');
    expect(expired).not.toHaveBeenCalled();
  });

  it('이미 갱신된 토큰이 있으면 refresh 없이 재요청한다', async () => {
    api.setAccessToken('old');
    const first = deferred<Response>();
    const calls = stubFetch((c) => {
      if (c.auth === 'Bearer old') return first.promise;
      return c.auth === 'Bearer other' ? json(200, { ok: true }) : unauthorized();
    });

    const result = api.apiClient('/account-pnl/live');
    await vi.waitFor(() => expect(calls).toHaveLength(1));
    // 이 요청이 401 을 받기 전에 다른 흐름이 토큰을 바꿨다(예: 다른 요청의 refresh 완료).
    api.setAccessToken('other');
    first.resolve(unauthorized());

    await expect(result).resolves.toEqual({ ok: true });
    expect(refreshCount(calls)).toBe(0);
    expect(calls.map((c) => c.auth)).toEqual(['Bearer old', 'Bearer other']);
  });

  it('refresh 중 로그아웃되면 refresh 결과를 버린다', async () => {
    api.setAccessToken('old');
    const refresh = deferred<Response>();
    const calls = stubFetch((c) => (isRefresh(c) ? refresh.promise : unauthorized()));

    const result = api.apiClient('/account-pnl/live').catch((e: unknown) => e);
    await vi.waitFor(() => expect(refreshCount(calls)).toBe(1));
    api.setAccessToken(null);
    refresh.resolve(json(200, { accessToken: 'new' }));

    await expect(result).resolves.toMatchObject({ status: 401 });
    expect(api.getAccessToken()).toBeNull();
    expect(window.sessionStorage.getItem(TOKEN_KEY)).toBeNull();
    expect(calls).toHaveLength(2);
  });

  it('Web Locks 가 있으면 탭 간 락 안에서 refresh 한다', async () => {
    api.setAccessToken('old');
    const lockGranted = deferred<void>();
    const lockNames: string[] = [];
    vi.stubGlobal('navigator', {
      ...navigator,
      locks: {
        request: async (name: string, callback: () => Promise<unknown>) => {
          lockNames.push(name);
          await lockGranted.promise;
          return callback();
        },
      },
    });
    const calls = stubFetch((c) => {
      if (isRefresh(c)) return json(200, { accessToken: 'new' });
      return c.auth === 'Bearer new' ? json(200, { ok: true }) : unauthorized();
    });

    const result = api.apiClient('/account-pnl/live');
    await vi.waitFor(() => expect(lockNames).toEqual(['premium-spread.auth-refresh']));
    expect(refreshCount(calls)).toBe(0);
    lockGranted.resolve();

    await expect(result).resolves.toEqual({ ok: true });
    expect(refreshCount(calls)).toBe(1);
  });

  // ── 리뷰 반영 회귀 테스트 ──

  it('refresh 중 로그인되면 refresh 거절을 버린다', async () => {
    api.setAccessToken('old');
    const expired = vi.fn();
    api.onSessionExpired(expired);
    const refresh = deferred<Response>();
    const calls = stubFetch((c) => (isRefresh(c) ? refresh.promise : unauthorized()));

    const result = api.apiClient('/account-pnl/live').catch((e: unknown) => e);
    await vi.waitFor(() => expect(refreshCount(calls)).toBe(1));
    api.setAccessToken('login-token');
    refresh.resolve(json(401, { code: 'INVALID_REFRESH_TOKEN', message: 'x' }));

    await expect(result).resolves.toMatchObject({ status: 401 });
    expect(api.getAccessToken()).toBe('login-token');
    expect(expired).not.toHaveBeenCalled();
  });

  it('호출부가 Authorization 을 넣은 요청은 재시도하지 않는다', async () => {
    api.setAccessToken('old');
    const calls = stubFetch(() => unauthorized());

    await expect(
      api.apiClient('/account-pnl/live', { headers: { Authorization: 'Bearer caller' } }),
    ).rejects.toMatchObject({ status: 401 });
    expect(calls.map((c) => c.auth)).toEqual(['Bearer caller']);
  });

  it('쿼리가 붙은 제외 경로도 재시도하지 않는다', async () => {
    const calls = stubFetch(() => unauthorized());

    await expect(api.apiClient('/auth/refresh?from=x', { method: 'POST' })).rejects.toMatchObject({ status: 401 });
    expect(calls).toHaveLength(1);
  });

  it('refresh 가 403 이어도 세션 만료로 처리한다', async () => {
    api.setAccessToken('old');
    const expired = vi.fn();
    api.onSessionExpired(expired);
    stubFetch((c) => (isRefresh(c) ? json(403, { code: 'INVALID_ORIGIN', message: 'x' }) : unauthorized()));

    await expect(api.apiClient('/account-pnl/live')).rejects.toMatchObject({ status: 401 });
    expect(api.getAccessToken()).toBeNull();
    expect(expired).toHaveBeenCalledTimes(1);
  });

  it('refresh 로 다른 회원 토큰을 받으면 재요청 없이 세션 변경을 알린다', async () => {
    const jwt = (memberId: number) => `h.${btoa(JSON.stringify({ memberId })).replace(/=+$/, '')}.s`;
    api.setAccessToken(jwt(1));
    const changed = vi.fn();
    api.onSessionChanged(changed);
    const calls = stubFetch((c) => (isRefresh(c) ? json(200, { accessToken: jwt(2) }) : unauthorized()));

    await expect(api.apiClient('/account-pnl/live')).rejects.toMatchObject({ status: 401 });
    expect(calls.map((c) => c.url)).toEqual(['/api/v1/account-pnl/live', '/api/v1/auth/refresh']);
    expect(api.getAccessToken()).toBe(jwt(2));
    expect(changed).toHaveBeenCalledTimes(1);
  });

  it('계정이 바뀐 뒤 늦게 온 이전 회원 요청의 401 은 새 회원 토큰으로 재요청하지 않는다', async () => {
    const jwt = (memberId: number) => `h.${btoa(JSON.stringify({ memberId })).replace(/=+$/, '')}.s`;
    api.setAccessToken(jwt(1));
    const late = deferred<Response>();
    const calls = stubFetch((c) => {
      if (isRefresh(c)) return json(200, { accessToken: jwt(2) });
      if (c.url.endsWith('/positions')) return late.promise;
      return unauthorized();
    });
    const slow = api.apiClient('/positions');
    await vi.waitFor(() => expect(calls.length).toBe(1));

    await expect(api.apiClient('/account-pnl/live')).rejects.toMatchObject({ status: 401 });
    expect(api.getAccessToken()).toBe(jwt(2));

    late.resolve(unauthorized());
    await expect(slow).rejects.toMatchObject({ status: 401 });
    expect(calls.filter((c) => c.url.endsWith('/positions'))).toHaveLength(1);
  });

  it('refresh 로 받은 토큰의 회원을 읽지 못하면 회원 비교 없이 재요청한다', async () => {
    const jwt = (memberId: number) => `h.${btoa(JSON.stringify({ memberId })).replace(/=+$/, '')}.s`;
    api.setAccessToken(jwt(1));
    const changed = vi.fn();
    api.onSessionChanged(changed);
    const calls = stubFetch((c) => {
      if (isRefresh(c)) return json(200, { accessToken: 'opaque' });
      return c.auth === 'Bearer opaque' ? json(200, { ok: true }) : unauthorized();
    });

    await expect(api.apiClient('/account-pnl/live')).resolves.toEqual({ ok: true });
    expect(calls.map((c) => c.auth)).toEqual([`Bearer ${jwt(1)}`, `Bearer ${jwt(1)}`, 'Bearer opaque']);
    expect(changed).not.toHaveBeenCalled();
  });

  it('보낸 토큰의 회원을 읽지 못하면 이미 바뀐 토큰으로 회원 비교 없이 재요청한다', async () => {
    const jwt = (memberId: number) => `h.${btoa(JSON.stringify({ memberId })).replace(/=+$/, '')}.s`;
    api.setAccessToken('opaque');
    const first = deferred<Response>();
    const calls = stubFetch((c) => {
      if (c.auth === 'Bearer opaque') return first.promise;
      return c.auth === `Bearer ${jwt(2)}` ? json(200, { ok: true }) : unauthorized();
    });

    const result = api.apiClient('/account-pnl/live');
    await vi.waitFor(() => expect(calls).toHaveLength(1));
    api.setAccessToken(jwt(2));
    first.resolve(unauthorized());

    await expect(result).resolves.toEqual({ ok: true });
    expect(refreshCount(calls)).toBe(0);
  });

  it('세션 작업은 진행 중인 refresh 가 끝난 뒤 같은 락 안에서 실행한다', async () => {
    api.setAccessToken('old');
    const lockNames: string[] = [];
    vi.stubGlobal('navigator', {
      ...navigator,
      locks: {
        request: async (name: string, callback: () => Promise<unknown>) => {
          lockNames.push(name);
          return callback();
        },
      },
    });
    const refresh = deferred<Response>();
    const calls = stubFetch((c) => (isRefresh(c) ? refresh.promise : unauthorized()));
    const pending = api.apiClient('/account-pnl/live').catch(() => undefined);
    await vi.waitFor(() => expect(refreshCount(calls)).toBe(1));

    const task = vi.fn(async () => 'done');
    const result = api.withSessionLock(task);
    await new Promise((r) => setTimeout(r, 0));
    expect(task).not.toHaveBeenCalled();

    refresh.resolve(json(401, { code: 'INVALID_REFRESH_TOKEN', message: 'x' }));
    await expect(result).resolves.toBe('done');
    await pending;
    expect(lockNames).toEqual(['premium-spread.auth-refresh', 'premium-spread.auth-refresh']);
  });
});

describe('서버 시각 기록', () => {
  it.each([
    ['성공', 200],
    ['실패', 500],
  ])('응답 Date 헤더로 서버 시각을 기록한다 (%s 응답)', async (_label, status) => {
    vi.useFakeTimers({ toFake: ['Date'], now: Date.parse('2026-12-16T05:00:00.000Z') });
    try {
      const clock = await import('./serverClock');
      vi.stubGlobal(
        'fetch',
        vi.fn(async () =>
          new Response(JSON.stringify({ ok: true }), {
            status,
            headers: { 'Content-Type': 'application/json', Date: 'Wed, 16 Dec 2026 05:00:30 GMT' },
          }),
        ),
      );

      await api.apiClient('/premiums/current/BTC').catch(() => undefined);

      expect(clock.serverNow()).toBe(Date.parse('2026-12-16T05:00:30.000Z'));
    } finally {
      vi.useRealTimers();
    }
  });
});
