'use client';

import { useEffect, useRef, useState } from 'react';

interface PollState<T> {
  key: string;
  data: T | null;
  error: boolean;
  settled: boolean;
}

/**
 * 즉시 1회 + `intervalMs` 주기로 조회한다(design I14). 실패하면 `error: true` 로 두고 이전 데이터를 유지한 채
 * 다음 주기에 다시 부른다. `key` 가 바뀌면 데이터를 비우고 즉시 다시 시작하며, 이전 key·언마운트 뒤의
 * 늦은 응답은 버린다.
 */
export function usePolling<T>(
  fetcher: () => Promise<T>,
  intervalMs: number,
  key: string,
): { data: T | null; error: boolean; loading: boolean } {
  const [state, setState] = useState<PollState<T>>({ key, data: null, error: false, settled: false });
  const fetcherRef = useRef(fetcher);
  useEffect(() => {
    fetcherRef.current = fetcher;
  });

  useEffect(() => {
    let cancelled = false;
    // 조회가 끝나기 전 주기는 건너뛴다 — 느린 응답이 겹쳐 새 데이터를 덮어쓰지 못하게 한다.
    let inFlight = false;
    const tick = () => {
      if (inFlight) return;
      inFlight = true;
      fetcherRef.current().then(
        (data) => {
          inFlight = false;
          if (!cancelled) setState({ key, data, error: false, settled: true });
        },
        () => {
          inFlight = false;
          if (cancelled) return;
          setState((prev) => ({ key, data: prev.key === key ? prev.data : null, error: true, settled: true }));
        },
      );
    };
    tick();
    const id = setInterval(tick, intervalMs);
    return () => {
      cancelled = true;
      clearInterval(id);
    };
  }, [key, intervalMs]);

  // key 가 바뀐 직후 렌더에서도 이전 key 의 값이 새어 나가지 않게 파생한다.
  if (state.key !== key) return { data: null, error: false, loading: true };
  return { data: state.data, error: state.error, loading: !state.settled };
}
