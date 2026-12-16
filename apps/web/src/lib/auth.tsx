'use client';
import { createContext, useContext, useState, useEffect, useRef, ReactNode } from 'react';
import { apiClient, ApiError, awaitPendingRefresh, onSessionExpired, setAccessToken } from './api';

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

  // 진행 중인 복원(백오프 대기 포함)을 멈춘다. 로그인·로그아웃이 부른다.
  const stopRestore = useRef<() => void>(() => {});

  useEffect(() => {
    let stopped = false;
    let retryTimer: ReturnType<typeof setTimeout> | undefined;
    let attempt = 0;

    const stop = () => {
      stopped = true;
      if (retryTimer !== undefined) clearTimeout(retryTimer);
      retryTimer = undefined;
    };
    stopRestore.current = stop;

    const restore = () => {
      restoreAuthenticatedUser().then(
        (me) => {
          if (stopped) return;
          setUser(me);
          setLoading(false);
        },
        (error) => {
          if (stopped) return;
          if (error instanceof ApiError && error.status === 401) {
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
            restore();
          }, delay);
        },
      );
    };

    restore();
    const unsubscribe = onSessionExpired(() => setUser(null));
    return () => {
      stop();
      unsubscribe();
    };
  }, []);

  const login = async (email: string, password: string) => {
    stopRestore.current();
    try {
      // 늦게 도착한 refresh 응답의 cookie 가 새 로그인 cookie 를 덮지 않게 refresh 가 끝난 뒤 보낸다(design D10).
      await awaitPendingRefresh();
      const result = await apiClient<LoginResponse>('/members/login', {
        method: 'POST',
        body: JSON.stringify({ email, password }),
      });
      setAccessToken(result.accessToken);
      setUser({ id: result.id, email: result.email, nickname: result.nickname });
    } finally {
      setLoading(false);
    }
  };

  const logout = async () => {
    stopRestore.current();
    try {
      await apiClient<void>('/auth/logout', { method: 'POST' });
    } finally {
      setAccessToken(null);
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
