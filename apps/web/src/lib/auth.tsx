'use client';
import { createContext, useContext, useState, useEffect, useRef, ReactNode } from 'react';
import { apiClient, ApiError, onSessionChanged, onSessionExpired, setAccessToken, withSessionLock } from './api';

interface User {
  id: number;
  email: string;
  nickname: string;
}

interface LoginResponse extends User {
  accessToken: string;
}

/** 복원이 401 이외로 실패했을 때 다시 시도하는 간격. 마지막 값을 계속 쓴다(design D7). */
const RESTORE_BACKOFF_MS = [2000, 4000, 8000, 16000, 30000];

let sessionRestoreInFlight: Promise<User> | null = null;

function restoreAuthenticatedUser(): Promise<User> {
  if (sessionRestoreInFlight) return sessionRestoreInFlight;

  // 401 이면 apiClient 가 refresh 뒤 한 번 다시 보낸다(design D1). 여기서 따로 refresh 하지 않는다.
  const restore = apiClient<User>('/members/me');

  sessionRestoreInFlight = restore;
  void restore.then(
    () => {
      if (sessionRestoreInFlight === restore) sessionRestoreInFlight = null;
    },
    () => {
      if (sessionRestoreInFlight === restore) sessionRestoreInFlight = null;
    },
  );
  return restore;
}

interface AuthContextType {
  user: User | null;
  loading: boolean;
  login: (email: string, password: string) => Promise<void>;
  logout: () => Promise<void>;
  register: (email: string, password: string) => Promise<void>;
}

const AuthContext = createContext<AuthContextType | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<User | null>(null);
  const [loading, setLoading] = useState(true);

  // 복원(백오프 대기 포함)을 멈추거나 다시 시작한다. stop 은 진행 중이던 복원이 있었는지 돌려준다.
  const restoreControl = useRef<{ stop: () => boolean; start: () => void }>({ stop: () => false, start: () => {} });

  useEffect(() => {
    let stopRun: (() => void) | null = null;

    const start = () => {
      let stopped = false;
      let retryTimer: ReturnType<typeof setTimeout> | undefined;
      let attempt = 0;
      stopRun = () => {
        stopped = true;
        if (retryTimer !== undefined) clearTimeout(retryTimer);
        retryTimer = undefined;
      };

      const attemptRestore = () => {
        restoreAuthenticatedUser().then(
          (me) => {
            if (stopped) return;
            stopRun = null;
            setUser(me);
            setLoading(false);
          },
          (error) => {
            if (stopped) return;
            if (error instanceof ApiError && error.status === 401) {
              stopRun = null;
              setAccessToken(null);
              setUser(null);
              setLoading(false);
              return;
            }
            // 서버 장애·네트워크 오류는 세션이 끝났다는 뜻이 아니다. 토큰을 남기고 로딩 상태로 다시 시도한다(design D7).
            const delay = RESTORE_BACKOFF_MS[Math.min(attempt, RESTORE_BACKOFF_MS.length - 1)];
            attempt += 1;
            retryTimer = setTimeout(() => {
              retryTimer = undefined;
              attemptRestore();
            }, delay);
          },
        );
      };
      attemptRestore();
    };

    const stop = () => {
      if (!stopRun) return false;
      stopRun();
      stopRun = null;
      return true;
    };

    restoreControl.current = { stop, start };
    start();
    const offExpired = onSessionExpired(() => {
      stop();
      setUser(null);
      setLoading(false);
    });
    const offChanged = onSessionChanged(() => {
      // 다른 회원 토큰으로 바뀌었다. 확인 전에는 이전 사용자를 보이지 않고 복원과 같은 규칙으로 다시 맞춘다(design D12).
      // 진행 중인 복원 요청은 이전 회원의 결과(401)라 물려받지 않는다.
      stop();
      sessionRestoreInFlight = null;
      setUser(null);
      setLoading(true);
      start();
    });
    return () => {
      stop();
      offExpired();
      offChanged();
    };
  }, []);

  const login = async (email: string, password: string) => {
    const wasRestoring = restoreControl.current.stop();
    try {
      // refresh·로그아웃과 같은 락 안에서 보내고 토큰까지 저장한다 — 늦게 도착한 refresh 응답의 cookie 가 새 로그인
      // cookie 를 덮지 않게(design D10).
      const result = await withSessionLock(async () => {
        const response = await apiClient<LoginResponse>('/members/login', {
          method: 'POST',
          body: JSON.stringify({ email, password }),
        });
        setAccessToken(response.accessToken);
        return response;
      });
      setUser({ id: result.id, email: result.email, nickname: result.nickname });
      setLoading(false);
    } catch (error) {
      // 로그인이 실패하면 멈췄던 복원을 이어 간다. 토큰이 남아 있는데 비로그인 화면에 머물지 않게.
      if (wasRestoring) restoreControl.current.start();
      else setLoading(false);
      throw error;
    }
  };

  const logout = async () => {
    restoreControl.current.stop();
    try {
      await withSessionLock(async () => {
        try {
          await apiClient<void>('/auth/logout', { method: 'POST' });
        } finally {
          setAccessToken(null);
        }
      });
    } finally {
      setUser(null);
      setLoading(false);
    }
  };

  const register = async (email: string, password: string) => {
    await apiClient('/members/register', {
      method: 'POST',
      body: JSON.stringify({ email, password }),
    });
  };

  return (
    <AuthContext.Provider value={{ user, loading, login, logout, register }}>
      {children}
    </AuthContext.Provider>
  );
}

export function useAuth() {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error('useAuth must be inside AuthProvider');
  return ctx;
}
