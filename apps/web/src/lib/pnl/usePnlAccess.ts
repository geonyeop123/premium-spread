'use client';

import { useEffect, useSyncExternalStore } from 'react';
import { ApiError } from '@/lib/api';
import { useAuth } from '@/lib/auth';
import { fetchPnlSummary } from './pnlApi';

/**
 * 손익 장부 접근 판별(design D8). owner 여부를 응답 필드로 내보내지 않으므로(존재 비노출) 로그인 뒤 summary 를
 * 한 번 조회해 200 이면 owner, 404 면 denied 로 본다. 그 밖의 실패(네트워크·401·5xx)는 unknown — 캐시하지 않고
 * `PNL_ACCESS_RETRY_MS` 뒤 다시 판별한다(#223 D5: 일시 실패 한 번으로 손익 메뉴가 계속 숨지 않게).
 * 결과는 모듈 캐시에 두어 헤더와 화면이 공유한다. 사용자가 바뀌면(로그아웃 포함) 비운다.
 */
export type PnlAccess = 'owner' | 'denied' | 'unknown';

/** 일시 실패 뒤 다시 판별할 때까지 기다리는 시간 */
export const PNL_ACCESS_RETRY_MS = 30_000;

let cachedUserId: number | null = null;
let cachedAccess: PnlAccess = 'unknown';
let inFlightUserId: number | null = null;
/** 재판별 세대. 대기가 끝나면 올라가고, 훅 effect 가 이 값에 의존해 다시 판별한다 */
let retryGeneration = 0;
let retryTimer: ReturnType<typeof setTimeout> | null = null;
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

function cancelRetry(): void {
  if (retryTimer !== null) clearTimeout(retryTimer);
  retryTimer = null;
}

function scheduleRetry(): void {
  cancelRetry();
  retryTimer = setTimeout(() => {
    retryTimer = null;
    retryGeneration += 1;
    emit();
  }, PNL_ACCESS_RETRY_MS);
}

/** 화면이 summary 를 직접 읽은 결과를 같은 캐시에 알린다. */
export function reportPnlAccess(userId: number, access: PnlAccess): void {
  if (access !== 'unknown') cancelRetry();
  if (cachedUserId === userId && cachedAccess === access) return;
  cachedUserId = userId;
  cachedAccess = access;
  emit();
}

export function resetPnlAccess(): void {
  cancelRetry();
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
  const generation = useSyncExternalStore(
    subscribe,
    () => retryGeneration,
    () => 0,
  );

  useEffect(() => {
    if (userId === null) {
      if (cachedUserId !== null || inFlightUserId !== null) resetPnlAccess();
      else cancelRetry();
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
        else scheduleRetry();
      },
    );
  }, [userId, generation]);

  return snapshot;
}
