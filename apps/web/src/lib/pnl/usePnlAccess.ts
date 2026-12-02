'use client';

import { useEffect, useSyncExternalStore } from 'react';
import { ApiError } from '@/lib/api';
import { useAuth } from '@/lib/auth';
import { fetchPnlSummary } from './pnlApi';

/**
 * 손익 장부 접근 판별(design D8). owner 여부를 응답 필드로 내보내지 않으므로(존재 비노출) 로그인 뒤 summary 를
 * 한 번 조회해 200 이면 owner, 404 면 denied 로 본다. 그 밖의 실패(네트워크·401·5xx)는 unknown — 캐시하지 않는다.
 * 결과는 모듈 캐시에 두어 헤더와 화면이 공유한다. 사용자가 바뀌면(로그아웃 포함) 비운다.
 */
export type PnlAccess = 'owner' | 'denied' | 'unknown';

let cachedUserId: number | null = null;
let cachedAccess: PnlAccess = 'unknown';
let inFlightUserId: number | null = null;
const listeners = new Set<() => void>();

function emit() {
  listeners.forEach((l) => l());
}

function subscribe(listener: () => void): () => void {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}

/** 화면이 summary 를 직접 읽은 결과를 같은 캐시에 알린다. */
export function reportPnlAccess(userId: number, access: PnlAccess): void {
  if (cachedUserId === userId && cachedAccess === access) return;
  cachedUserId = userId;
  cachedAccess = access;
  emit();
}

export function resetPnlAccess(): void {
  cachedUserId = null;
  cachedAccess = 'unknown';
  inFlightUserId = null;
  emit();
}

export function usePnlAccess(): PnlAccess {
  const { user } = useAuth();
  const userId = user?.id ?? null;
  const snapshot = useSyncExternalStore(
    subscribe,
    () => (userId !== null && cachedUserId === userId ? cachedAccess : 'unknown'),
    () => 'unknown' as PnlAccess,
  );

  useEffect(() => {
    if (userId === null) {
      if (cachedUserId !== null || inFlightUserId !== null) resetPnlAccess();
      return;
    }
    if (cachedUserId !== null && cachedUserId !== userId) resetPnlAccess();
    if (inFlightUserId !== null && inFlightUserId !== userId) inFlightUserId = null;
    if (cachedUserId === userId || inFlightUserId === userId) return;

    inFlightUserId = userId;
    fetchPnlSummary().then(
      () => {
        if (inFlightUserId === userId) {
          inFlightUserId = null;
          reportPnlAccess(userId, 'owner');
        }
      },
      (error: unknown) => {
        if (inFlightUserId !== userId) return;
        inFlightUserId = null;
        if (error instanceof ApiError && error.status === 404) reportPnlAccess(userId, 'denied');
      },
    );
  }, [userId]);

  return snapshot;
}
