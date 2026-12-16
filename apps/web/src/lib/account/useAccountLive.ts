'use client';

import { useCallback, useEffect, useRef } from 'react';
import { ApiError } from '@/lib/api';
import { reportPnlAccess } from '@/lib/pnl/usePnlAccess';
import { usePolling } from '@/lib/usePolling';
import { fetchAccountLive } from './accountLiveApi';

/** 60초 갱신(design D1, 사용자 승인 Q1) — batch 관측 주기와 같다 */
export const POSITION_POLL_MS = 60_000;
/** 화면 문구용 갱신 주기(예: "60초") — 주기를 바꾸면 문구도 따라 바뀐다 */
export const POSITION_POLL_TEXT = `${POSITION_POLL_MS / 1000}초`;

/**
 * `/account-pnl/live` 60초 폴링 + owner 판정(design D2). 200 이면 공용 캐시에 owner, 404 면 denied 를 알리고 `onDenied` 를 부른다.
 * 부르는 쪽은 `onDenied` 에서 이 훅을 가진 컴포넌트를 언마운트해 폴링을 멈춘다(비 owner 가 404 를 매분 보내지 않게).
 * 언마운트 뒤 도착한 늦은 응답은 판정을 보고하지 않는다 — 사용자가 바뀐 뒤 이전 사용자 응답이 캐시를 덮지 않게(`PnlScreen` 의 cancelled 와 같은 이유).
 */
export function useAccountLive(userId: number, onDenied: () => void) {
  const alive = useRef(true);
  const onDeniedRef = useRef(onDenied);
  useEffect(() => {
    onDeniedRef.current = onDenied;
  });
  useEffect(() => {
    alive.current = true;
    return () => {
      alive.current = false;
    };
  }, []);

  const fetcher = useCallback(async () => {
    try {
      const live = await fetchAccountLive();
      if (alive.current) reportPnlAccess(userId, 'owner');
      return live;
    } catch (error) {
      if (alive.current && error instanceof ApiError && error.status === 404) {
        reportPnlAccess(userId, 'denied');
        onDeniedRef.current();
      }
      throw error;
    }
  }, [userId]);

  return usePolling(fetcher, POSITION_POLL_MS, `account-live:${userId}`);
}
