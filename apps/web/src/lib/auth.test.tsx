import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { act, renderHook, waitFor } from '@testing-library/react';
import type { ReactNode } from 'react';

type ApiModule = typeof import('./api');
type AuthModule = typeof import('./auth');

const TOKEN_KEY = 'premium-spread.access-token';
const USER = { id: 1, email: 'a@x.y', nickname: 'a' };

function json(status: number, body?: unknown): Response {
  return new Response(body === undefined ? null : JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

const unauthorized = () => json(401, { code: 'UNAUTHORIZED', message: '로그인이 필요합니다.' });
const serverError = () => json(500, { code: 'INTERNAL', message: 'x' });

function deferred<T>() {
  let resolve!: (v: T) => void;
  const promise = new Promise<T>((res) => {
    resolve = res;
  });
  return { promise, resolve };
}

type Call = { path: string; method: string; auth: string | null };

function stubFetch(handler: (call: Call) => Response | Promise<Response>) {
  const calls: Call[] = [];
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const call = {
        path: String(input).replace('/api/v1', ''),
        method: init?.method ?? 'GET',
        auth: new Headers(init?.headers).get('Authorization'),
      };
      calls.push(call);
      return handler(call);
    }),
  );
  return calls;
}

const count = (calls: Call[], path: string) => calls.filter((c) => c.path === path).length;

let api: ApiModule;
let auth: AuthModule;

function renderAuth() {
  const wrapper = ({ children }: { children: ReactNode }) => <auth.AuthProvider>{children}</auth.AuthProvider>;
  return renderHook(() => auth.useAuth(), { wrapper });
}

/** 가짜 setTimeout 을 쓰는 동안 fetch·Response 의 비동기 단계를 흘려보낸다. */
async function flush() {
  await act(async () => {
    for (let i = 0; i < 10; i += 1) await Promise.resolve();
    await new Promise((r) => queueMicrotask(() => r(undefined)));
  });
}

beforeEach(async () => {
  window.sessionStorage.clear();
  vi.resetModules();
  api = await import('./api');
  auth = await import('./auth');
});

afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

describe('AuthProvider 세션', () => {
  it('복원 중 401 이면 refresh 로 세션을 되살린다', async () => {
    const calls = stubFetch((c) => {
      if (c.path === '/auth/refresh') return json(200, { accessToken: 'new' });
      return c.auth === 'Bearer new' ? json(200, USER) : unauthorized();
    });

    const { result } = renderAuth();

    await waitFor(() => expect(result.current.loading).toBe(false));
    expect(result.current.user).toEqual(USER);
    expect(window.sessionStorage.getItem(TOKEN_KEY)).toBe('new');
    expect(count(calls, '/auth/refresh')).toBe(1);
  });

  it('로그인 상태에서 refresh 가 401 이면 로그아웃 상태가 된다', async () => {
    api.setAccessToken('old');
    stubFetch((c) => {
      if (c.path === '/members/me') return json(200, USER);
      if (c.path === '/auth/refresh') return json(401, { code: 'INVALID_REFRESH_TOKEN', message: 'x' });
      return unauthorized();
    });
    const { result } = renderAuth();
    await waitFor(() => expect(result.current.user).toEqual(USER));

    await act(async () => {
      await api.apiClient('/account-pnl/live').catch(() => undefined);
    });

    expect(result.current.user).toBeNull();
    expect(window.sessionStorage.getItem(TOKEN_KEY)).toBeNull();
  });

  it('복원 중 500 이 나도 토큰을 지우지 않고 다시 복원한다', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
    api.setAccessToken('tok');
    let meCalls = 0;
    const calls = stubFetch((c) => {
      if (c.path === '/members/me') {
        meCalls += 1;
        return meCalls === 1 ? serverError() : json(200, USER);
      }
      return unauthorized();
    });

    const { result } = renderAuth();
    await flush();

    expect(count(calls, '/members/me')).toBe(1);
    expect(result.current.loading).toBe(true);
    expect(result.current.user).toBeNull();
    expect(window.sessionStorage.getItem(TOKEN_KEY)).toBe('tok');
    expect(count(calls, '/auth/refresh')).toBe(0);

    await act(async () => {
      await vi.advanceTimersByTimeAsync(2000);
    });
    await flush();

    expect(count(calls, '/members/me')).toBe(2);
    expect(result.current.user).toEqual(USER);
    expect(result.current.loading).toBe(false);
  });

  it('로그인은 진행 중인 refresh 가 끝난 뒤 보낸다', async () => {
    const refresh = deferred<Response>();
    const calls = stubFetch((c) => {
      if (c.path === '/auth/refresh') return refresh.promise;
      if (c.path === '/members/login') return json(200, { ...USER, accessToken: 'login-token' });
      return unauthorized();
    });
    const { result } = renderAuth();
    await waitFor(() => expect(count(calls, '/auth/refresh')).toBe(1));

    let login!: Promise<void>;
    act(() => {
      login = result.current.login('a@x.y', 'password1');
    });
    await flush();
    expect(count(calls, '/members/login')).toBe(0);

    refresh.resolve(json(401, { code: 'INVALID_REFRESH_TOKEN', message: 'x' }));
    await act(async () => {
      await login;
    });

    const order = calls.map((c) => c.path);
    expect(order.indexOf('/members/login')).toBeGreaterThan(order.indexOf('/auth/refresh'));
    expect(result.current.user).toEqual(USER);
    expect(window.sessionStorage.getItem(TOKEN_KEY)).toBe('login-token');
  });

  it.each(['언마운트', '로그인', '로그아웃'] as const)('복원 재시도 타이머는 %s 때 정리된다', async (action) => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
    api.setAccessToken('tok');
    const calls = stubFetch((c) => {
      if (c.path === '/members/me') return serverError();
      if (c.path === '/members/login') return json(200, { ...USER, accessToken: 'login-token' });
      if (c.path === '/auth/logout') return json(204);
      return unauthorized();
    });
    const { result, unmount } = renderAuth();
    await flush();
    expect(count(calls, '/members/me')).toBe(1);
    expect(vi.getTimerCount()).toBe(1);

    if (action === '언마운트') {
      unmount();
    } else if (action === '로그인') {
      await act(async () => {
        await result.current.login('a@x.y', 'password1');
      });
    } else {
      await act(async () => {
        await result.current.logout();
      });
    }

    expect(vi.getTimerCount()).toBe(0);
    await act(async () => {
      await vi.advanceTimersByTimeAsync(60_000);
    });
    await flush();
    expect(count(calls, '/members/me')).toBe(1);
    if (action !== '언마운트') expect(result.current.loading).toBe(false);
  });

  // ── 리뷰 반영 회귀 테스트 ──

  it('로그아웃은 진행 중인 refresh 가 끝난 뒤 보낸다', async () => {
    api.setAccessToken('old');
    const refresh = deferred<Response>();
    let meOk = true;
    const calls = stubFetch((c) => {
      if (c.path === '/members/me' && meOk) return json(200, USER);
      if (c.path === '/auth/refresh') return refresh.promise;
      if (c.path === '/auth/logout') return json(204);
      return unauthorized();
    });
    const { result } = renderAuth();
    await waitFor(() => expect(result.current.user).toEqual(USER));
    meOk = false;
    const pending = api.apiClient('/account-pnl/live').catch(() => undefined);
    await waitFor(() => expect(count(calls, '/auth/refresh')).toBe(1));

    let logout!: Promise<void>;
    act(() => {
      logout = result.current.logout();
    });
    await flush();
    expect(count(calls, '/auth/logout')).toBe(0);

    refresh.resolve(json(200, { accessToken: 'late' }));
    await act(async () => {
      await logout;
      await pending;
    });

    const order = calls.map((c) => c.path);
    expect(order.indexOf('/auth/logout')).toBeGreaterThan(order.indexOf('/auth/refresh'));
    expect(result.current.user).toBeNull();
    expect(window.sessionStorage.getItem(TOKEN_KEY)).toBeNull();
  });

  it('복원 백오프 중 로그인이 실패하면 복원을 다시 시도한다', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
    api.setAccessToken('tok');
    let meCalls = 0;
    const calls = stubFetch((c) => {
      if (c.path === '/members/me') {
        meCalls += 1;
        return meCalls === 1 ? serverError() : json(200, USER);
      }
      if (c.path === '/members/login') return json(401, { code: 'INVALID_CREDENTIALS', message: 'x' });
      return unauthorized();
    });
    const { result } = renderAuth();
    await flush();
    expect(vi.getTimerCount()).toBe(1);

    await act(async () => {
      await result.current.login('a@x.y', 'wrong').catch(() => undefined);
    });
    await flush();

    expect(window.sessionStorage.getItem(TOKEN_KEY)).toBe('tok');
    expect(count(calls, '/members/me')).toBe(2);
    expect(result.current.user).toEqual(USER);
    expect(result.current.loading).toBe(false);
  });

  it('다른 탭에서 계정이 바뀌면 사용자 정보를 다시 불러온다', async () => {
    const jwt = (memberId: number) => `h.${btoa(JSON.stringify({ memberId })).replace(/=+$/, '')}.s`;
    const OTHER = { id: 2, email: 'b@x.y', nickname: 'b' };
    api.setAccessToken(jwt(1));
    stubFetch((c) => {
      if (c.path === '/members/me') return json(200, c.auth === `Bearer ${jwt(2)}` ? OTHER : USER);
      if (c.path === '/auth/refresh') return json(200, { accessToken: jwt(2) });
      return unauthorized();
    });
    const { result } = renderAuth();
    await waitFor(() => expect(result.current.user).toEqual(USER));

    await act(async () => {
      await api.apiClient('/account-pnl/live').catch(() => undefined);
    });

    await waitFor(() => expect(result.current.user).toEqual(OTHER));
  });

  it('계정 변경을 확인하는 동안 이전 사용자를 보이지 않고, 확인이 500 이면 다시 시도한다', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
    const jwt = (memberId: number) => `h.${btoa(JSON.stringify({ memberId })).replace(/=+$/, '')}.s`;
    const OTHER = { id: 2, email: 'b@x.y', nickname: 'b' };
    api.setAccessToken(jwt(1));
    let otherMeCalls = 0;
    stubFetch((c) => {
      if (c.path === '/members/me') {
        if (c.auth !== `Bearer ${jwt(2)}`) return json(200, USER);
        otherMeCalls += 1;
        return otherMeCalls === 1 ? serverError() : json(200, OTHER);
      }
      if (c.path === '/auth/refresh') return json(200, { accessToken: jwt(2) });
      return unauthorized();
    });
    const { result } = renderAuth();
    await flush();
    expect(result.current.user).toEqual(USER);

    await act(async () => {
      await api.apiClient('/account-pnl/live').catch(() => undefined);
    });
    await flush();

    expect(result.current.user).toBeNull();
    expect(result.current.loading).toBe(true);
    expect(window.sessionStorage.getItem(TOKEN_KEY)).toBe(jwt(2));

    await act(async () => {
      await vi.advanceTimersByTimeAsync(2000);
    });
    await flush();

    expect(result.current.user).toEqual(OTHER);
    expect(result.current.loading).toBe(false);
  });

  it('복원 중 계정이 바뀌면 로그아웃하지 않고 새 회원으로 복원한다', async () => {
    const jwt = (memberId: number) => `h.${btoa(JSON.stringify({ memberId })).replace(/=+$/, '')}.s`;
    const OTHER = { id: 2, email: 'b@x.y', nickname: 'b' };
    api.setAccessToken(jwt(1));
    stubFetch((c) => {
      if (c.path === '/members/me') return c.auth === `Bearer ${jwt(2)}` ? json(200, OTHER) : unauthorized();
      if (c.path === '/auth/refresh') return json(200, { accessToken: jwt(2) });
      return unauthorized();
    });

    const { result } = renderAuth();

    await waitFor(() => expect(result.current.user).toEqual(OTHER));
    expect(result.current.loading).toBe(false);
    expect(window.sessionStorage.getItem(TOKEN_KEY)).toBe(jwt(2));
  });
});
