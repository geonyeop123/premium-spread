import { afterEach, describe, it, expect, vi, beforeEach } from 'vitest';
import { act, renderHook, waitFor } from '@testing-library/react';
import { ApiError } from '@/lib/api';
import { PNL_ACCESS_RETRY_MS, resetPnlAccess, usePnlAccess } from './usePnlAccess';

type User = { id: number; email: string; nickname: string };
const auth = vi.hoisted(() => ({ user: null as User | null }));
const api = vi.hoisted(() => ({ apiClient: vi.fn() }));

vi.mock('@/lib/auth', () => ({ useAuth: () => ({ user: auth.user, loading: false }) }));
vi.mock('@/lib/api', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/lib/api')>()),
  apiClient: api.apiClient,
}));

const A: User = { id: 1, email: 'a@x.y', nickname: 'a' };
const B: User = { id: 2, email: 'b@x.y', nickname: 'b' };

function deferred<T>() {
  let resolve!: (v: T) => void;
  let reject!: (e: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

describe('usePnlAccess', () => {
  beforeEach(() => {
    auth.user = null;
    api.apiClient.mockReset();
    resetPnlAccess();
  });

  it('비로그인이면 요청하지 않고 owner 가 아니다', async () => {
    const { result } = renderHook(() => usePnlAccess());
    await Promise.resolve();
    expect(result.current).toBe('unknown');
    expect(api.apiClient).not.toHaveBeenCalled();
  });

  it('200 이면 owner, 같은 사용자는 다시 조회하지 않는다', async () => {
    auth.user = A;
    api.apiClient.mockResolvedValue({});
    const { result, rerender } = renderHook(() => usePnlAccess());
    await waitFor(() => expect(result.current).toBe('owner'));
    rerender();
    expect(api.apiClient).toHaveBeenCalledTimes(1);
  });

  it('404 면 denied', async () => {
    auth.user = A;
    api.apiClient.mockRejectedValue(new ApiError(404, 'NOT_FOUND', 'x'));
    const { result } = renderHook(() => usePnlAccess());
    await waitFor(() => expect(result.current).toBe('denied'));
  });

  it.each([
    ['401', new ApiError(401, 'UNAUTHORIZED', 'x')],
    ['네트워크 오류', new TypeError('fetch failed')],
  ])('%s 이면 owner 도 denied 도 아니고 캐시하지 않아 다음 마운트에서 다시 조회한다', async (_name, error) => {
    auth.user = A;
    api.apiClient.mockRejectedValueOnce(error);
    const first = renderHook(() => usePnlAccess());
    await waitFor(() => expect(api.apiClient).toHaveBeenCalledTimes(1));
    await act(async () => {});
    expect(first.result.current).toBe('unknown');
    first.unmount();

    api.apiClient.mockResolvedValueOnce({});
    const second = renderHook(() => usePnlAccess());
    await waitFor(() => expect(second.result.current).toBe('owner'));
    expect(api.apiClient).toHaveBeenCalledTimes(2);
  });

  it('사용자가 A(owner)→B 로 바뀌면 B 에게 stale owner 를 주지 않고 다시 판별한다', async () => {
    auth.user = A;
    api.apiClient.mockResolvedValueOnce({});
    const { result, rerender } = renderHook(() => usePnlAccess());
    await waitFor(() => expect(result.current).toBe('owner'));

    const pending = deferred<unknown>();
    api.apiClient.mockReturnValueOnce(pending.promise);
    auth.user = B;
    rerender();
    expect(result.current).toBe('unknown');
    await waitFor(() => expect(api.apiClient).toHaveBeenCalledTimes(2));

    pending.reject(new ApiError(404, 'NOT_FOUND', 'x'));
    await waitFor(() => expect(result.current).toBe('denied'));
  });

  it('A 의 늦은 응답은 B 로 바뀐 뒤에는 버려진다', async () => {
    const slowA = deferred<unknown>();
    const slowB = deferred<unknown>();
    auth.user = A;
    api.apiClient.mockReturnValueOnce(slowA.promise).mockReturnValueOnce(slowB.promise);
    const { result, rerender } = renderHook(() => usePnlAccess());
    await waitFor(() => expect(api.apiClient).toHaveBeenCalledTimes(1));

    auth.user = B;
    rerender();
    await waitFor(() => expect(api.apiClient).toHaveBeenCalledTimes(2));

    await act(async () => slowA.resolve({}));
    expect(result.current).toBe('unknown');

    await act(async () => slowB.reject(new ApiError(404, 'NOT_FOUND', 'x')));
    expect(result.current).toBe('denied');
  });

  it('로그아웃 뒤 다시 로그인하면 초기화돼 다시 조회한다', async () => {
    auth.user = A;
    api.apiClient.mockResolvedValueOnce({});
    const { result, rerender } = renderHook(() => usePnlAccess());
    await waitFor(() => expect(result.current).toBe('owner'));

    auth.user = null;
    rerender();
    expect(result.current).toBe('unknown');

    api.apiClient.mockRejectedValueOnce(new ApiError(404, 'NOT_FOUND', 'x'));
    auth.user = A;
    rerender();
    expect(result.current).toBe('unknown');
    await waitFor(() => expect(result.current).toBe('denied'));
    expect(api.apiClient).toHaveBeenCalledTimes(2);
  });

  it('조회 중 로그아웃하면 그 응답은 버려지고 재로그인 때 다시 조회한다', async () => {
    const slow = deferred<unknown>();
    auth.user = A;
    api.apiClient.mockReturnValueOnce(slow.promise);
    const { result, rerender } = renderHook(() => usePnlAccess());
    await waitFor(() => expect(api.apiClient).toHaveBeenCalledTimes(1));

    auth.user = null;
    rerender();
    await act(async () => slow.resolve({}));

    api.apiClient.mockRejectedValueOnce(new ApiError(404, 'NOT_FOUND', 'x'));
    auth.user = A;
    rerender();
    await waitFor(() => expect(result.current).toBe('denied'));
    expect(api.apiClient).toHaveBeenCalledTimes(2);
  });

  describe('일시 실패 재판별', () => {
    beforeEach(() => {
      vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
    });
    afterEach(() => {
      vi.useRealTimers();
    });

    it('판별이 일시 실패하면 30초 뒤 다시 조회한다', async () => {
      expect(PNL_ACCESS_RETRY_MS).toBe(30_000);
      auth.user = A;
      api.apiClient.mockRejectedValueOnce(new ApiError(503, 'UNAVAILABLE', 'x')).mockResolvedValueOnce({});
      const { result } = renderHook(() => usePnlAccess());
      await act(async () => {});
      expect(api.apiClient).toHaveBeenCalledTimes(1);
      expect(result.current).toBe('unknown');

      await act(() => vi.advanceTimersByTimeAsync(PNL_ACCESS_RETRY_MS - 1));
      expect(api.apiClient).toHaveBeenCalledTimes(1);

      await act(() => vi.advanceTimersByTimeAsync(1));
      expect(api.apiClient).toHaveBeenCalledTimes(2);
      expect(result.current).toBe('owner');
    });

    it('재시도 대기 중 로그아웃하면 다시 조회하지 않는다', async () => {
      auth.user = A;
      api.apiClient.mockRejectedValueOnce(new TypeError('fetch failed'));
      const { result, rerender } = renderHook(() => usePnlAccess());
      await act(async () => {});
      expect(api.apiClient).toHaveBeenCalledTimes(1);

      auth.user = null;
      rerender();
      await act(() => vi.advanceTimersByTimeAsync(PNL_ACCESS_RETRY_MS * 2));
      expect(api.apiClient).toHaveBeenCalledTimes(1);
      expect(result.current).toBe('unknown');
    });
  });
});
